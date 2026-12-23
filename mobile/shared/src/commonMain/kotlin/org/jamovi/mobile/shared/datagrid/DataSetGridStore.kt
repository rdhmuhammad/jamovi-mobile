package org.jamovi.mobile.shared.datagrid

import jamovi.coms.ColumnType
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.GetSet
import jamovi.coms.InfoResponse
import jamovi.coms.SpecialValues
import jamovi.coms.VariableLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.coms.JamoviComsClient
import kotlin.coroutines.CoroutineContext
import kotlin.math.max
import kotlin.math.min

private class GridTile(
    val rowStart: Int,
    val colStart: Int,
    val rowCount: Int,
    val colCount: Int,
    private val cells: Array<GridCell> = Array(rowCount * colCount) { GridCell() },
) {
    fun get(localRow: Int, localCol: Int): GridCell {
        if (localRow !in 0 until rowCount || localCol !in 0 until colCount) return GridCell()
        return cells[localRow * colCount + localCol]
    }

    fun set(localRow: Int, localCol: Int, cell: GridCell) {
        if (localRow !in 0 until rowCount || localCol !in 0 until colCount) return
        cells[localRow * colCount + localCol] = cell
    }

    fun cloneTile(): GridTile = GridTile(rowStart, colStart, rowCount, colCount, cells.copyOf())
}

/**
 * Windowed 2D spreadsheet data store synced over `DataSetRR` (`JM-301`).
 *
 * Uses bounded LRU `(tileRows x tileCols)` tiling so large datasets (e.g. 10,000 x 100) stay
 * responsive and constant-memory while accurately supporting `rowIndices`, `rowNums`,
 * `filterData`, and `rowCountExFiltered`.
 */
class DataSetGridStore(
    private val comsClient: JamoviComsClient,
    val tileRows: Int = DEFAULT_TILE_ROWS,
    val tileCols: Int = DEFAULT_TILE_COLS,
    val maxCachedTiles: Int = DEFAULT_MAX_CACHED_TILES,
    val prefetchTiles: Int = 1,
    parentContext: CoroutineContext = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(parentContext + SupervisorJob())
    private val lock = Mutex()

    private var allColumns: MutableList<GridColumnMeta> = mutableListOf()
    private var visibleColumns: List<GridColumnMeta> = emptyList()
    private val tileCache = LinkedHashMap<GridTileKey, GridTile>()
    private val rowMetaTileCache = LinkedHashMap<Int, Array<GridRowMeta?>>()
    private val datasetRowToDisplayRow = HashMap<Int, Int>()
    private val inFlightTiles = HashSet<GridTileKey>()

    @kotlin.concurrent.Volatile
    private var publishedTiles: Map<GridTileKey, GridTile> = emptyMap()

    @kotlin.concurrent.Volatile
    private var publishedRowMeta: Map<Int, Array<GridRowMeta?>> = emptyMap()

    @kotlin.concurrent.Volatile
    private var publishedTotalRows: Int = 0

    @kotlin.concurrent.Volatile
    private var publishedTotalCols: Int = 0

    private var currentInstanceId: String = ""
    private var currentTitle: String = ""
    private var rawRowCount: Int = 0
    private var virtualRowCount: Int = 0
    private var rowCountExFiltered: Int = 0
    private var filtersVisible: Boolean = true
    private var isExFiltered: Boolean = false
    private var totalDisplayRows: Int = 0
    private var currentChangesCount: Int = 0
    private var currentChangesPosition: Int = -1
    private var currentSelection: GridSelectionRange? = null
    private var lastViewport: GridViewport? = null
    private var revision: Long = 0L
    private var fetchedBlockCount: Int = 0
    private var schemaEpoch: Long = 0L

    private val _state = MutableStateFlow(DataGridSnapshotState())
    val state: StateFlow<DataGridSnapshotState> = _state.asStateFlow()

    private val broadcastListenerJob: Job = scope.launch {
        comsClient.broadcasts.collect { msg ->
            if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR &&
                msg.payload.size > 0 &&
                (currentInstanceId.isNotBlank() && (msg.instanceId.isBlank() || msg.instanceId == currentInstanceId))
            ) {
                try {
                    val rr = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                    lock.withLock {
                        applyIncomingDataSetRR(rr, clearBeforeApply = false)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lock.withLock {
                        emitStateLocked(lastError = "Broadcast DataSetRR failed: ${t.message}")
                    }
                }
            }
        }
    }

    suspend fun loadInitial(
        instanceId: String,
        title: String = "",
        info: InfoResponse? = null,
        initialViewport: GridViewport = GridViewport(0, tileRows - 1, 0, min(tileCols - 1, 15)),
    ) {
        val infoSchema = info?.schema
        lock.withLock {
            currentInstanceId = instanceId
            currentTitle = info?.title?.takeIf { it.isNotBlank() } ?: title
            allColumns.clear()
            visibleColumns = emptyList()
            tileCache.clear()
            rowMetaTileCache.clear()
            datasetRowToDisplayRow.clear()
            inFlightTiles.clear()
            fetchedBlockCount = 0
            currentChangesCount = 0
            currentChangesPosition = -1
            currentSelection = null
            lastViewport = initialViewport
            schemaEpoch++

            if (infoSchema != null) {
                applyFullSchemaLocked(infoSchema)
                currentChangesCount = info.changesCount
                currentChangesPosition = if (info.changesCount == 0) -1 else info.changesPosition
                if (totalDisplayRows > 0 && visibleColumns.isNotEmpty()) {
                    currentSelection = GridSelectionRange(0, 0)
                }
                emitStateLocked(lastError = null)
            }
        }

        if (infoSchema == null || visibleColumns.isNotEmpty()) {
            if (infoSchema == null) {
                val resp = comsClient.sendDataSetRR(
                    instanceId = instanceId,
                    request = DataSetRR(
                        op = GetSet.GET,
                        incData = false,
                        incSchema = true,
                    ),
                )
                lock.withLock {
                    if (currentInstanceId == instanceId) {
                        applyIncomingDataSetRR(resp, clearBeforeApply = true)
                        if (currentSelection == null && totalDisplayRows > 0 && visibleColumns.isNotEmpty()) {
                            currentSelection = GridSelectionRange(0, 0)
                            emitStateLocked(lastError = null)
                        }
                    }
                }
            }
            onViewportChanged(initialViewport)
        }
    }

    suspend fun reloadSchemaAndResetTiles() {
        val inst = lock.withLock { currentInstanceId }
        if (inst.isBlank()) return
        val resp = comsClient.sendDataSetRR(
            instanceId = inst,
            request = DataSetRR(op = GetSet.GET, incData = false, incSchema = true),
        )
        lock.withLock {
            if (currentInstanceId == inst) {
                applyIncomingDataSetRR(resp, clearBeforeApply = true)
            }
        }
        val vp = lock.withLock { lastViewport }
        if (vp != null) {
            onViewportChanged(vp)
        }
    }

    suspend fun onViewportChanged(viewport: GridViewport) {
        fetchTilesForRegion(viewport, recordAsLastViewport = true)
    }

    private suspend fun fetchTilesForRegion(
        viewport: GridViewport,
        recordAsLastViewport: Boolean,
    ) {
        val (instId, epochAtStart, blocksToFetch, tileKeysMarked) = lock.withLock {
            if (currentInstanceId.isBlank() || totalDisplayRows <= 0 || visibleColumns.isEmpty()) {
                return
            }

            if (recordAsLastViewport) {
                lastViewport = viewport
            }

            val maxRow = totalDisplayRows - 1
            val maxCol = visibleColumns.size - 1
            val clampedFirstRow = viewport.firstRow.coerceIn(0, maxRow)
            val clampedLastRow = viewport.lastRow.coerceIn(clampedFirstRow, maxRow)
            val clampedFirstCol = viewport.firstCol.coerceIn(0, maxCol)
            val clampedLastCol = viewport.lastCol.coerceIn(clampedFirstCol, maxCol)

            val totalRowTiles = (totalDisplayRows + tileRows - 1) / tileRows
            val totalColTiles = (visibleColumns.size + tileCols - 1) / tileCols

            val minTileRow = ((clampedFirstRow / tileRows) - prefetchTiles).coerceIn(0, totalRowTiles - 1)
            val maxTileRow = ((clampedLastRow / tileRows) + prefetchTiles).coerceIn(minTileRow, totalRowTiles - 1)
            val minTileCol = (clampedFirstCol / tileCols).coerceIn(0, totalColTiles - 1)
            val maxTileCol = ((clampedLastCol / tileCols) + prefetchTiles).coerceIn(minTileCol, totalColTiles - 1)

            val missingKeys = mutableListOf<GridTileKey>()
            for (tr in minTileRow..maxTileRow) {
                for (tc in minTileCol..maxTileCol) {
                    val key = GridTileKey(tr, tc)
                    val existing = tileCache.remove(key)
                    if (existing != null) {
                        // Re-insert at tail to mark most recently used
                        tileCache[key] = existing
                    } else if (key !in inFlightTiles) {
                        inFlightTiles += key
                        missingKeys += key
                    }
                }
            }

            if (missingKeys.isEmpty()) {
                emitStateLocked()
                return
            }

            val blocks = missingKeys.map { key ->
                val rStart = key.tileRow * tileRows
                val cStart = key.tileCol * tileCols
                val rCount = min(tileRows, totalDisplayRows - rStart)
                val cCount = min(tileCols, visibleColumns.size - cStart)
                DataSetRR.DataBlock(
                    rowStart = rStart,
                    rowCount = rCount,
                    columnStart = cStart,
                    columnCount = cCount,
                )
            }
            emitStateLocked(isSyncing = true, lastError = null)
            FetchPlan(currentInstanceId, schemaEpoch, blocks, missingKeys)
        }

        try {
            val response = comsClient.sendDataSetRR(
                instanceId = instId,
                request = DataSetRR(
                    op = GetSet.GET,
                    incData = true,
                    incSchema = false,
                    data_ = blocksToFetch,
                ),
            )
            lock.withLock {
                inFlightTiles.removeAll(tileKeysMarked.toSet())
                if (currentInstanceId == instId && schemaEpoch == epochAtStart) {
                    fetchedBlockCount += response.data_.size
                    applyIncomingDataSetRR(response, clearBeforeApply = false)
                } else {
                    emitStateLocked(isSyncing = inFlightTiles.isNotEmpty())
                }
            }
        } catch (ce: CancellationException) {
            lock.withLock {
                inFlightTiles.removeAll(tileKeysMarked.toSet())
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty())
            }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                inFlightTiles.removeAll(tileKeysMarked.toSet())
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Failed loading spreadsheet cells",
                )
            }
        }
    }

    fun selectCell(displayRow: Int, displayCol: Int) {
        scope.launch {
            lock.withLock {
                if (totalDisplayRows <= 0 || visibleColumns.isEmpty()) return@withLock
                val r = displayRow.coerceIn(0, totalDisplayRows - 1)
                val c = displayCol.coerceIn(0, visibleColumns.lastIndex)
                currentSelection = GridSelectionRange(anchorRow = r, anchorCol = c)
                emitStateLocked()
            }
        }
    }

    fun selectCellImmediate(displayRow: Int, displayCol: Int) {
        if (publishedTotalRows <= 0 || publishedTotalCols <= 0) return
        val r = displayRow.coerceIn(0, publishedTotalRows - 1)
        val c = displayCol.coerceIn(0, publishedTotalCols - 1)
        val nextSel = GridSelectionRange(anchorRow = r, anchorCol = c)
        currentSelection = nextSel
        _state.value = _state.value.copy(selection = nextSel)
    }

    fun extendSelectionTo(displayRow: Int, displayCol: Int) {
        if (publishedTotalRows <= 0 || publishedTotalCols <= 0) return
        val r = displayRow.coerceIn(0, publishedTotalRows - 1)
        val c = displayCol.coerceIn(0, publishedTotalCols - 1)
        val anchor = currentSelection ?: GridSelectionRange(r, c)
        val nextSel = anchor.expandTo(r, c)
        currentSelection = nextSel
        _state.value = _state.value.copy(selection = nextSel)
    }

    fun selectColumn(displayCol: Int) {
        if (publishedTotalRows <= 0 || publishedTotalCols <= 0) return
        val c = displayCol.coerceIn(0, publishedTotalCols - 1)
        val nextSel = GridSelectionRange(0, c, publishedTotalRows - 1, c)
        currentSelection = nextSel
        _state.value = _state.value.copy(selection = nextSel)
    }

    fun selectRow(displayRow: Int) {
        if (publishedTotalRows <= 0 || publishedTotalCols <= 0) return
        val r = displayRow.coerceIn(0, publishedTotalRows - 1)
        val nextSel = GridSelectionRange(r, 0, r, publishedTotalCols - 1)
        currentSelection = nextSel
        _state.value = _state.value.copy(selection = nextSel)
    }

    suspend fun editCell(displayRow: Int, displayCol: Int, rawText: String): Result<Unit> =
        editRange(GridSelectionRange(displayRow, displayCol), rawText)

    suspend fun editRange(selection: GridSelectionRange, rawText: String): Result<Unit> {
        val (instId, block) = try {
            lock.withLock {
                if (currentInstanceId.isBlank() || visibleColumns.isEmpty()) {
                    throw IllegalStateException("No dataset loaded")
                }
                val maxCol = visibleColumns.lastIndex
                val minRow = selection.minRow.coerceAtLeast(0)
                val maxRow = selection.maxRow.coerceAtLeast(minRow)
                val minCol = selection.minCol.coerceIn(0, maxCol)
                val clampedMaxCol = selection.maxCol.coerceIn(minCol, maxCol)

                val rowCount = maxRow - minRow + 1
                val colCount = clampedMaxCol - minCol + 1
                val packed = ArrayList<DataSetRR.DataBlock.CellValue>(rowCount * colCount)

                // Pack column-major matching Jamovi DataBlock contract
                for (c in minCol..clampedMaxCol) {
                    val colMeta = visibleColumns[c]
                    val encoded = parseCellValueForColumn(rawText, colMeta)
                    repeat(rowCount) {
                        packed += encoded
                    }
                }
                currentSelection = GridSelectionRange(minRow, minCol, maxRow, clampedMaxCol)
                emitStateLocked(isSyncing = true, lastError = null)
                currentInstanceId to DataSetRR.DataBlock(
                    rowStart = minRow,
                    rowCount = rowCount,
                    columnStart = minCol,
                    columnCount = colCount,
                    values = packed,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Invalid cell input",
                )
            }
            return Result.failure(t)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(block),
            ),
        )
    }

    suspend fun clearRange(selection: GridSelectionRange): Result<Unit> {
        val (instId, block) = try {
            lock.withLock {
                if (currentInstanceId.isBlank() || visibleColumns.isEmpty()) {
                    throw IllegalStateException("No dataset loaded")
                }
                val maxCol = visibleColumns.lastIndex
                val minRow = selection.minRow.coerceAtLeast(0)
                val maxRow = selection.maxRow.coerceAtLeast(minRow)
                val minCol = selection.minCol.coerceIn(0, maxCol)
                val clampedMaxCol = selection.maxCol.coerceIn(minCol, maxCol)
                for (c in minCol..clampedMaxCol) {
                    if (visibleColumns[c].isComputedOrFilter) {
                        throw IllegalArgumentException("Cannot clear derived/filter column '${visibleColumns[c].name}'")
                    }
                }
                currentSelection = GridSelectionRange(minRow, minCol, maxRow, clampedMaxCol)
                emitStateLocked(isSyncing = true, lastError = null)
                currentInstanceId to DataSetRR.DataBlock(
                    rowStart = minRow,
                    rowCount = maxRow - minRow + 1,
                    columnStart = minCol,
                    columnCount = clampedMaxCol - minCol + 1,
                    clear = true,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Failed clearing cells",
                )
            }
            return Result.failure(t)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(block),
            ),
        )
    }

    suspend fun copySelectionAsTsv(selection: GridSelectionRange): String {
        val (bounds, instId, needsDirectGet) = lock.withLock {
            if (currentInstanceId.isBlank() || totalDisplayRows <= 0 || visibleColumns.isEmpty()) {
                return ""
            }
            val minR = selection.minRow.coerceIn(0, totalDisplayRows - 1)
            val maxR = selection.maxRow.coerceIn(minR, totalDisplayRows - 1)
            val minC = selection.minCol.coerceIn(0, visibleColumns.lastIndex)
            val maxC = selection.maxCol.coerceIn(minC, visibleColumns.lastIndex)
            val rTiles = ((maxR / tileRows) - (minR / tileRows)) + 1
            val cTiles = ((maxC / tileCols) - (minC / tileCols)) + 1
            Triple(GridViewport(minR, maxR, minC, maxC), currentInstanceId, rTiles * cTiles > maxCachedTiles)
        }

        if (needsDirectGet) {
            // Large range (e.g. entire 10k-row column): fetch directly without thrashing LRU cache
            val rCount = bounds.lastRow - bounds.firstRow + 1
            val cCount = bounds.lastCol - bounds.firstCol + 1
            val colsMeta = lock.withLock { visibleColumns }
            val resp = comsClient.sendDataSetRR(
                instanceId = instId,
                request = DataSetRR(
                    op = GetSet.GET,
                    incData = true,
                    incSchema = false,
                    data_ = listOf(
                        DataSetRR.DataBlock(
                            rowStart = bounds.firstRow,
                            rowCount = rCount,
                            columnStart = bounds.firstCol,
                            columnCount = cCount,
                        ),
                    ),
                ),
            )
            val block = resp.data_.firstOrNull() ?: return ""
            return buildString {
                for (r in 0 until block.rowCount) {
                    if (r > 0) append('\n')
                    for (c in 0 until block.columnCount) {
                        if (c > 0) append('\t')
                        val colMeta = colsMeta.getOrNull(bounds.firstCol + c)
                        val decoded = if (colMeta != null) {
                            decodeCell(block.values.getOrNull(c * block.rowCount + r), colMeta)
                        } else {
                            GridCell()
                        }
                        append(decoded.value.formatForDisplay())
                    }
                }
            }
        }

        fetchTilesForRegion(bounds, recordAsLastViewport = false)
        return buildString {
            for (r in bounds.firstRow..bounds.lastRow) {
                if (r > bounds.firstRow) append('\n')
                for (c in bounds.firstCol..bounds.lastCol) {
                    if (c > bounds.firstCol) append('\t')
                    append(cellAt(r, c).value.formatForDisplay())
                }
            }
        }
    }

    suspend fun pasteClipboardText(
        selection: GridSelectionRange,
        clipboardText: String,
    ): Result<Unit> {
        val normalized = normalizeClipboardTsv(clipboardText)
        if (normalized.isEmpty()) {
            return Result.success(Unit)
        }
        val (instId, block) = try {
            lock.withLock {
                if (currentInstanceId.isBlank() || visibleColumns.isEmpty()) {
                    throw IllegalStateException("No dataset loaded")
                }
                if (normalized.length > 8 * 1024 * 1024) {
                    throw IllegalArgumentException("Pasted clipboard data exceeds 8 MB limit; import as a file instead")
                }
                val maxCol = visibleColumns.lastIndex
                val minRow = selection.minRow.coerceAtLeast(0)
                val maxRow = selection.maxRow.coerceAtLeast(minRow)
                val minCol = selection.minCol.coerceIn(0, maxCol)
                val clampedMaxCol = selection.maxCol.coerceIn(minCol, maxCol)
                for (c in minCol..clampedMaxCol) {
                    if (visibleColumns[c].isComputedOrFilter) {
                        throw IllegalArgumentException("Cannot paste into derived/filter column '${visibleColumns[c].name}'")
                    }
                }
                emitStateLocked(isSyncing = true, lastError = null)
                currentInstanceId to DataSetRR.DataBlock(
                    rowStart = minRow,
                    rowCount = maxRow - minRow + 1,
                    columnStart = minCol,
                    columnCount = clampedMaxCol - minCol + 1,
                    incCBData = true,
                    cbText = normalized,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Paste failed",
                )
            }
            return Result.failure(t)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(block),
            ),
        )
    }

    suspend fun undo(): Result<Unit> {
        val instId = lock.withLock {
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No dataset loaded"))
            emitStateLocked(isSyncing = true, lastError = null)
            currentInstanceId
        }
        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(op = GetSet.UNDO),
        )
    }

    suspend fun redo(): Result<Unit> {
        val instId = lock.withLock {
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No dataset loaded"))
            emitStateLocked(isSyncing = true, lastError = null)
            currentInstanceId
        }
        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(op = GetSet.REDO),
        )
    }

    suspend fun modifyVariable(update: VariableUpdateRequest): Result<Unit> {
        val triple = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) {
                    throw IllegalStateException("No dataset loaded")
                }
                val existing = allColumns.firstOrNull { it.id == update.columnId }
                    ?: throw IllegalArgumentException("Variable id ${update.columnId} not found")
                if (existing.columnType == ColumnType.OUTPUT) {
                    throw IllegalArgumentException("Output columns cannot be modified")
                }
                val validationErr = validateVariableUpdate(update, allColumns)
                if (validationErr != null) {
                    throw IllegalArgumentException(validationErr)
                }

                val isContinuous = update.measureType == DataSetSchema.MeasureType.CONTINUOUS
                val preparedLevels = if (!isContinuous && update.orderedLevels.isNotEmpty()) {
                    update.orderedLevels.mapIndexed { idx, lvl ->
                        VariableLevel(
                            value_ = if (update.dataType == DataSetSchema.ColumnSchema.DataType.TEXT) idx else lvl.value_,
                            label = lvl.label,
                            importValue = lvl.importValue.ifBlank { lvl.label },
                            pinned = lvl.pinned,
                            filtered = lvl.filtered,
                            treatAsMissing = lvl.treatAsMissing,
                        )
                    }
                } else {
                    emptyList()
                }

                val colSchema = DataSetSchema.ColumnSchema(
                    id = existing.id,
                    name = update.name.trim(),
                    index = existing.datasetIndex,
                    action = DataSetSchema.ColumnSchema.Action.MODIFY,
                    columnType = if (existing.columnType == ColumnType.NONE) ColumnType.DATA else existing.columnType,
                    dataType = update.dataType,
                    measureType = update.measureType,
                    autoMeasure = update.autoMeasure,
                    width = existing.widthDp,
                    dps = update.dps.coerceIn(0, 8),
                    hasLevels = !isContinuous && preparedLevels.isNotEmpty(),
                    levels = preparedLevels,
                    importName = existing.importName,
                    formula = existing.formula,
                    description = update.description.trim(),
                    hidden = existing.hidden,
                    active = existing.active,
                    filterNo = existing.filterNo,
                    trimLevels = update.trimLevels,
                    transform = existing.transform,
                    parentId = existing.parentId,
                    missingValues = update.missingValues,
                )

                val typeChanged = existing.dataType != update.dataType || existing.measureType != update.measureType
                val needsFollowUpLevels = typeChanged && !isContinuous && preparedLevels.isNotEmpty()

                emitStateLocked(isSyncing = true, lastError = null)
                Triple(
                    currentInstanceId,
                    DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = filtersVisible,
                            columns = listOf(colSchema),
                        ),
                    ),
                    if (needsFollowUpLevels) {
                        DataSetRR(
                            op = GetSet.SET,
                            incSchema = true,
                            schema = DataSetSchema(
                                filtersVisible = filtersVisible,
                                columns = listOf(colSchema),
                            ),
                        )
                    } else {
                        null
                    },
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Failed updating variable",
                )
            }
            return Result.failure(t)
        }

        val (instId, req, followUpLevelsReq) = triple
        val firstRes = sendMutationRequest(instanceId = instId, request = req)
        if (firstRes.isFailure || followUpLevelsReq == null) return firstRes
        return sendMutationRequest(instanceId = instId, request = followUpLevelsReq)
    }

    suspend fun insertDataVariable(
        afterDisplayCol: Int? = null,
        name: String = "",
        dataType: DataSetSchema.ColumnSchema.DataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
        measureType: DataSetSchema.MeasureType = DataSetSchema.MeasureType.CONTINUOUS,
    ): Result<Unit> {
        val (instId, req) = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                val targetIndex = if (afterDisplayCol != null && afterDisplayCol in visibleColumns.indices) {
                    visibleColumns[afterDisplayCol].datasetIndex + 1
                } else {
                    allColumns.size
                }
                emitStateLocked(isSyncing = true, lastError = null)
                currentInstanceId to DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = filtersVisible,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                index = targetIndex,
                                action = DataSetSchema.ColumnSchema.Action.INSERT,
                                name = name.trim(),
                                columnType = ColumnType.DATA,
                                dataType = dataType,
                                measureType = measureType,
                                autoMeasure = name.isBlank(),
                            ),
                        ),
                    ),
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Insert variable failed")
            }
            return Result.failure(t)
        }
        return sendMutationRequest(instanceId = instId, request = req)
    }

    suspend fun deleteVariable(columnId: Int): Result<Unit> {
        val (instId, req) = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                val existing = allColumns.firstOrNull { it.id == columnId }
                    ?: throw IllegalArgumentException("Variable id $columnId not found")
                if (allColumns.count { !it.hidden } <= 1) {
                    throw IllegalArgumentException("Cannot remove the last visible variable")
                }
                emitStateLocked(isSyncing = true, lastError = null)
                currentInstanceId to DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = filtersVisible,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = existing.id,
                                index = existing.datasetIndex,
                                action = DataSetSchema.ColumnSchema.Action.REMOVE,
                            ),
                        ),
                    ),
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Delete variable failed")
            }
            return Result.failure(t)
        }
        return sendMutationRequest(instanceId = instId, request = req)
    }

    private suspend fun sendMutationRequest(
        instanceId: String,
        request: DataSetRR,
    ): Result<Unit> {
        return try {
            val response = comsClient.sendDataSetRR(instanceId = instanceId, request = request)
            val vpToEnsure = lock.withLock {
                if (currentInstanceId == instanceId) {
                    applyIncomingDataSetRR(response, clearBeforeApply = false)
                } else {
                    emitStateLocked(isSyncing = inFlightTiles.isNotEmpty())
                }
                lastViewport
            }
            if (vpToEnsure != null) {
                fetchTilesForRegion(vpToEnsure, recordAsLastViewport = false)
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSyncing = inFlightTiles.isNotEmpty()) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = t.message ?: "Dataset update failed",
                )
            }
            Result.failure(t)
        }
    }

    /**
     * Lock-free lookup from immutable published tile snapshots for Compose cell rendering.
     */
    fun cellAt(displayRow: Int, displayCol: Int): GridCell {
        if (displayRow < 0 || displayRow >= publishedTotalRows || displayCol < 0 || displayCol >= publishedTotalCols) {
            return GridCell()
        }
        val key = GridTileKey(displayRow / tileRows, displayCol / tileCols)
        val tile = publishedTiles[key] ?: return GridCell()
        return tile.get(displayRow - tile.rowStart, displayCol - tile.colStart)
    }

    fun rowMetaAt(displayRow: Int): GridRowMeta {
        if (displayRow < 0 || displayRow >= publishedTotalRows) {
            return GridRowMeta(displayRow, displayRow)
        }
        val rowTileIdx = displayRow / tileRows
        val arr = publishedRowMeta[rowTileIdx] ?: return GridRowMeta(displayRow, displayRow)
        return arr[displayRow % tileRows] ?: GridRowMeta(displayRow, displayRow)
    }

    fun hasFilterGapBefore(displayRow: Int): Boolean {
        if (displayRow < 0 || displayRow >= publishedTotalRows) return false
        val current = rowMetaAt(displayRow)
        if (!current.isLoaded) return false
        if (displayRow == 0) return current.datasetRowNum > 0
        val prev = rowMetaAt(displayRow - 1)
        if (!prev.isLoaded) return false
        return current.datasetRowNum != prev.datasetRowNum + 1
    }

    override fun close() {
        broadcastListenerJob.cancel()
        scope.cancel()
    }

    private fun applyIncomingDataSetRR(rr: DataSetRR, clearBeforeApply: Boolean) {
        if (rr.changesCount > 0 || rr.changesPosition != 0 || rr.op == GetSet.UNDO || rr.op == GetSet.REDO || clearBeforeApply) {
            currentChangesCount = rr.changesCount
            currentChangesPosition = if (rr.changesCount == 0) -1 else rr.changesPosition
        }
        val prevTotalRows = totalDisplayRows
        val prevTotalCols = visibleColumns.size
        val schema = rr.schema
        if (schema != null && (rr.incSchema || schema.columns.isNotEmpty() || clearBeforeApply)) {
            if (clearBeforeApply) {
                tileCache.clear()
                rowMetaTileCache.clear()
                datasetRowToDisplayRow.clear()
                schemaEpoch++
                applyFullSchemaLocked(schema)
            } else {
                applyIncrementalSchemaLocked(schema)
            }
        }

        if (rr.filtersChanged) {
            tileCache.clear()
            rowMetaTileCache.clear()
            datasetRowToDisplayRow.clear()
            schemaEpoch++
        } else if (prevTotalRows != totalDisplayRows || prevTotalCols != visibleColumns.size) {
            rowMetaTileCache.clear()
            datasetRowToDisplayRow.clear()
            if (prevTotalCols != visibleColumns.size) {
                tileCache.clear()
            } else {
                val thresholdTileRow = max(0, min(prevTotalRows, totalDisplayRows) / tileRows)
                tileCache.keys.removeAll { it.tileRow >= thresholdTileRow }
            }
            schemaEpoch++
        }

        if (rr.rows.isNotEmpty()) {
            for (rowBlock in rr.rows) {
                if (rowBlock.action == DataSetRR.RowData.RowDataAction.MODIFY) {
                    applyRowMetadataBlockLocked(rowBlock)
                }
            }
        }

        if (rr.data_.isNotEmpty()) {
            for (block in rr.data_) {
                applyDataBlockLocked(block)
            }
        }

        currentSelection = clampedSelectionLocked()
        evictOverflowTilesLocked()
        revision++
        emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = null)
    }

    private fun applyFullSchemaLocked(schema: DataSetSchema) {
        allColumns.clear()
        val sorted = schema.columns.sortedBy { it.index }
        sorted.forEachIndexed { idx, colPb ->
            allColumns += toColumnMeta(colPb, fallbackIndex = idx)
        }
        updateVisibleColumnsAndCountsLocked(schema)
    }

    private fun applyIncrementalSchemaLocked(schema: DataSetSchema) {
        if (schema.columns.isNotEmpty()) {
            var anyStructuralOrFormatChange = false
            for (colPb in schema.columns) {
                when (colPb.action) {
                    DataSetSchema.ColumnSchema.Action.REMOVE -> {
                        allColumns.removeAll { it.id == colPb.id }
                        anyStructuralOrFormatChange = true
                    }
                    DataSetSchema.ColumnSchema.Action.INSERT -> {
                        val insertAt = colPb.index.coerceIn(0, allColumns.size)
                        allColumns.add(insertAt, toColumnMeta(colPb, fallbackIndex = insertAt))
                        anyStructuralOrFormatChange = true
                    }
                    DataSetSchema.ColumnSchema.Action.MODIFY -> {
                        val existingIdx = allColumns.indexOfFirst { it.id == colPb.id }
                        if (existingIdx >= 0) {
                            val oldCol = allColumns[existingIdx]
                            val updated = toColumnMeta(colPb, fallbackIndex = existingIdx)
                            allColumns[existingIdx] = updated
                            val formatOrTypeChanged = oldCol.dataType != updated.dataType ||
                                oldCol.measureType != updated.measureType ||
                                oldCol.orderedLevels != updated.orderedLevels ||
                                oldCol.dps != updated.dps ||
                                oldCol.missingValues != updated.missingValues
                            if (colPb.dataChanged || formatOrTypeChanged) {
                                invalidateColumnTilesLocked(oldCol.displayIndex)
                                anyStructuralOrFormatChange = true
                            }
                        } else {
                            allColumns += toColumnMeta(colPb, fallbackIndex = allColumns.size)
                            anyStructuralOrFormatChange = true
                        }
                    }
                }
            }
            if (anyStructuralOrFormatChange) {
                if (schema.columns.any { it.action != DataSetSchema.ColumnSchema.Action.MODIFY }) {
                    tileCache.clear()
                }
                schemaEpoch++
            }
        }
        updateVisibleColumnsAndCountsLocked(schema)
    }

    private fun updateVisibleColumnsAndCountsLocked(schema: DataSetSchema) {
        var displayIdx = 0
        val updatedAll = mutableListOf<GridColumnMeta>()
        val visible = mutableListOf<GridColumnMeta>()
        for ((idx, col) in allColumns.withIndex()) {
            val isHidden = col.hidden || (!schema.filtersVisible && col.columnType == ColumnType.FILTER)
            val dIdx = if (isHidden) -1 else displayIdx++
            val resolved = col.copy(datasetIndex = idx, displayIndex = dIdx)
            updatedAll += resolved
            if (dIdx >= 0) {
                visible += resolved
            }
        }
        allColumns = updatedAll
        visibleColumns = visible

        rawRowCount = schema.rowCount
        virtualRowCount = schema.vRowCount
        rowCountExFiltered = schema.rowCountExFiltered
        filtersVisible = schema.filtersVisible

        val hasActiveFilter = allColumns.any { it.columnType == ColumnType.FILTER && it.active }
        val exFiltered = !filtersVisible && (hasActiveFilter || rowCountExFiltered < rawRowCount)
        isExFiltered = exFiltered
        totalDisplayRows = if (exFiltered) {
            schema.rowCountExFiltered
        } else {
            max(schema.rowCount, schema.vRowCount)
        }
    }

    private fun applyRowMetadataBlockLocked(rowBlock: DataSetRR.RowData) {
        val rowStart = rowBlock.rowStart
        val rowCount = rowBlock.rowCount
        val filterBytes = rowBlock.filterData.toByteArray()
        val hasRowNums = rowBlock.rowNums.isNotEmpty()

        for (i in 0 until rowCount) {
            val displayRow = rowStart + i
            if (displayRow >= totalDisplayRows) continue
            val datasetRowNum = if (hasRowNums && i < rowBlock.rowNums.size) {
                rowBlock.rowNums[i]
            } else {
                displayRow
            }
            val isFiltered = if (i < filterBytes.size) filterBytes[i].toInt() != 0 else false
            val meta = GridRowMeta(
                displayRowIndex = displayRow,
                datasetRowNum = datasetRowNum,
                isFilteredOut = isFiltered,
                isLoaded = true,
            )
            datasetRowToDisplayRow[datasetRowNum] = displayRow

            val rTile = displayRow / tileRows
            val prevBucket = rowMetaTileCache.remove(rTile)
            val bucket = prevBucket?.copyOf() ?: arrayOfNulls(tileRows)
            bucket[displayRow % tileRows] = meta
            rowMetaTileCache[rTile] = bucket
        }
    }

    private fun applyDataBlockLocked(block: DataSetRR.DataBlock) {
        if (block.rowCount <= 0 || block.columnCount <= 0) return

        val hasRowIndices = block.rowIndices.isNotEmpty()
        for (c in 0 until block.columnCount) {
            val displayCol = block.columnStart + c
            val colMeta = visibleColumns.getOrNull(displayCol) ?: continue

            for (r in 0 until block.rowCount) {
                val targetDisplayRow = if (hasRowIndices && r < block.rowIndices.size) {
                    val datasetIdx = block.rowIndices[r]
                    datasetRowToDisplayRow[datasetIdx] ?: if (!isExFiltered) datasetIdx else continue
                } else {
                    block.rowStart + r
                }

                if (targetDisplayRow < 0 || targetDisplayRow >= totalDisplayRows) continue

                val gridCell = if (block.clear) {
                    GridCell(value = GridCellValue.Empty, isTreatAsMissing = false, isLoaded = true)
                } else {
                    // Server packs values column-major: index = c * block.rowCount + r
                    val valueIdx = c * block.rowCount + r
                    val pbCell = block.values.getOrNull(valueIdx)
                    decodeCell(pbCell, colMeta)
                }

                val key = GridTileKey(targetDisplayRow / tileRows, displayCol / tileCols)
                val existing = tileCache.remove(key)
                val tile = existing?.cloneTile() ?: GridTile(
                    rowStart = key.tileRow * tileRows,
                    colStart = key.tileCol * tileCols,
                    rowCount = min(tileRows, totalDisplayRows - key.tileRow * tileRows),
                    colCount = min(tileCols, visibleColumns.size - key.tileCol * tileCols),
                )
                tile.set(
                    localRow = targetDisplayRow - tile.rowStart,
                    localCol = displayCol - tile.colStart,
                    cell = gridCell,
                )
                tileCache[key] = tile
            }
        }
    }

    private fun decodeCell(cellPb: DataSetRR.DataBlock.CellValue?, colMeta: GridColumnMeta): GridCell {
        if (cellPb == null) return GridCell(GridCellValue.Empty, isTreatAsMissing = false, isLoaded = true)
        val cellVal: GridCellValue = when {
            cellPb.o != null -> GridCellValue.Special(cellPb.o)
            cellPb.s != null -> GridCellValue.TextVal(cellPb.s)
            cellPb.d != null -> GridCellValue.DecimalVal(cellPb.d, dps = colMeta.dps)
            cellPb.i != null -> {
                val label = if (colMeta.levelsByValue.isNotEmpty()) {
                    colMeta.levelsByValue[cellPb.i]?.label
                } else {
                    null
                }
                GridCellValue.IntVal(cellPb.i, levelLabel = label)
            }
            else -> GridCellValue.Empty
        }
        return GridCell(
            value = cellVal,
            isTreatAsMissing = cellPb.missing,
            isLoaded = true,
        )
    }

    private fun invalidateColumnTilesLocked(displayCol: Int) {
        if (displayCol < 0) return
        val tc = displayCol / tileCols
        val iter = tileCache.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next().tileCol == tc) {
                iter.remove()
            }
        }
    }

    private fun evictOverflowTilesLocked() {
        while (tileCache.size > maxCachedTiles) {
            val eldestKey = tileCache.keys.firstOrNull() ?: break
            tileCache.remove(eldestKey)
        }
        val maxRowMetaTiles = max(maxCachedTiles * 2, 128)
        while (rowMetaTileCache.size > maxRowMetaTiles) {
            val eldestRowTile = rowMetaTileCache.keys.firstOrNull() ?: break
            rowMetaTileCache.remove(eldestRowTile)
        }
    }

    private fun toColumnMeta(colPb: DataSetSchema.ColumnSchema, fallbackIndex: Int): GridColumnMeta {
        val levelsMap = if (colPb.levels.isNotEmpty()) {
            colPb.levels.associateBy { it.value_ }
        } else {
            emptyMap()
        }
        val resolvedWidth = if (colPb.width > 0) colPb.width.coerceIn(72, 320) else 108
        return GridColumnMeta(
            id = colPb.id,
            datasetIndex = if (colPb.index >= 0) colPb.index else fallbackIndex,
            displayIndex = -1,
            name = colPb.name.ifBlank { "Var ${fallbackIndex + 1}" },
            columnType = colPb.columnType,
            dataType = colPb.dataType,
            measureType = colPb.measureType,
            widthDp = resolvedWidth,
            dps = if (colPb.dps >= 0) colPb.dps else 2,
            hidden = colPb.hidden,
            active = colPb.active,
            autoMeasure = colPb.autoMeasure,
            filterNo = colPb.filterNo,
            description = colPb.description,
            trimLevels = colPb.trimLevels,
            hasLevels = colPb.hasLevels,
            orderedLevels = colPb.levels,
            levelsByValue = levelsMap,
            missingValues = colPb.missingValues,
            formula = colPb.formula,
            importName = colPb.importName,
            transform = colPb.transform,
            parentId = colPb.parentId,
        )
    }

    private fun clampedSelectionLocked(): GridSelectionRange? {
        val sel = currentSelection ?: return null
        if (totalDisplayRows <= 0 || visibleColumns.isEmpty()) return null
        val maxRow = totalDisplayRows - 1
        val maxCol = visibleColumns.lastIndex
        return GridSelectionRange(
            anchorRow = sel.anchorRow.coerceIn(0, maxRow),
            anchorCol = sel.anchorCol.coerceIn(0, maxCol),
            focusRow = sel.focusRow.coerceIn(0, maxRow),
            focusCol = sel.focusCol.coerceIn(0, maxCol),
        )
    }

    private fun emitStateLocked(
        isSyncing: Boolean = inFlightTiles.isNotEmpty(),
        lastError: String? = _state.value.lastError,
    ) {
        publishedTotalRows = totalDisplayRows
        publishedTotalCols = visibleColumns.size
        publishedTiles = HashMap(tileCache)
        publishedRowMeta = HashMap(rowMetaTileCache)
        val clampedSel = clampedSelectionLocked()
        currentSelection = clampedSel
        _state.value = DataGridSnapshotState(
            instanceId = currentInstanceId,
            title = currentTitle,
            totalRows = totalDisplayRows,
            rawRowCount = rawRowCount,
            rowCountExFiltered = rowCountExFiltered,
            filtersVisible = filtersVisible,
            visibleColumns = visibleColumns,
            changesCount = currentChangesCount,
            changesPosition = currentChangesPosition,
            selection = clampedSel,
            revision = revision,
            cachedTileCount = tileCache.size,
            pendingTileFetches = inFlightTiles.size,
            fetchedBlockCount = fetchedBlockCount,
            isSyncing = isSyncing,
            lastError = lastError,
        )
    }

    private data class FetchPlan(
        val instanceId: String,
        val epoch: Long,
        val blocks: List<DataSetRR.DataBlock>,
        val keys: List<GridTileKey>,
    )

    companion object {
        const val DEFAULT_TILE_ROWS = 64
        const val DEFAULT_TILE_COLS = 16
        const val DEFAULT_MAX_CACHED_TILES = 48
    }
}
