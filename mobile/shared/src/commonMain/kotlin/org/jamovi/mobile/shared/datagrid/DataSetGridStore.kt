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
import org.jamovi.mobile.shared.offline.OfflineEditOp
import org.jamovi.mobile.shared.offline.OfflineSyncQueueManager
import org.jamovi.mobile.shared.offline.ParsedOmvArchive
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

    fun isFullyLoaded(): Boolean = cells.all { it.isLoaded }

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
    private var allTransforms: MutableList<GridTransformMeta> = mutableListOf()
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
    private var rawColumnCount: Int = 0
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
    private var offlineMode: Boolean = false
    private var offlineSnapshotKey: String? = null
    private var offlineColumnCells: MutableMap<Int, MutableList<GridCell>> = linkedMapOf()
    private var offlineQueueManager: OfflineSyncQueueManager? = null

    private val _state = MutableStateFlow(DataGridSnapshotState())
    val state: StateFlow<DataGridSnapshotState> = _state.asStateFlow()

    fun setOfflineQueueManager(manager: OfflineSyncQueueManager?) {
        offlineQueueManager = manager
    }

    private val broadcastListenerJob: Job = scope.launch {
        comsClient.broadcasts.collect { msg ->
            if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR &&
                msg.payload.size > 0 &&
                (currentInstanceId.isNotBlank() && (msg.instanceId.isBlank() || msg.instanceId == currentInstanceId))
            ) {
                try {
                    val rr = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                    lock.withLock {
                        if (!offlineMode) {
                            applyIncomingDataSetRR(rr, clearBeforeApply = false)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lock.withLock {
                        if (!offlineMode) {
                            emitStateLocked(lastError = "Broadcast DataSetRR failed: ${t.message}")
                        }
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
            offlineMode = false
            offlineSnapshotKey = null
            offlineColumnCells.clear()
            currentInstanceId = instanceId
            currentTitle = info?.title?.takeIf { it.isNotBlank() } ?: title
            rawColumnCount = 0
            allColumns.clear()
            visibleColumns = emptyList()
            allTransforms.clear()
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

    suspend fun loadOfflineArchive(
        snapshotInstanceId: String,
        archive: ParsedOmvArchive,
        initialViewport: GridViewport = GridViewport(0, tileRows - 1, 0, min(tileCols - 1, 15)),
    ) {
        val queuedOps = offlineQueueManager?.peekAll().orEmpty()
        lock.withLock {
            offlineMode = true
            offlineSnapshotKey = snapshotInstanceId
            offlineColumnCells.clear()
            for ((colIdx, cells) in archive.columnCellsByDatasetCol) {
                offlineColumnCells[colIdx] = cells.toMutableList()
            }
            currentInstanceId = snapshotInstanceId
            currentTitle = archive.title
            rawColumnCount = 0
            allColumns.clear()
            visibleColumns = emptyList()
            allTransforms.clear()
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

            applyFullSchemaLocked(archive.schema)
            for (op in queuedOps) {
                applyOfflineOpLocallyLocked(op)
            }
            if (totalDisplayRows > 0 && visibleColumns.isNotEmpty()) {
                currentSelection = GridSelectionRange(0, 0)
            }
            emitStateLocked(isSyncing = false, lastError = null)
        }
        onViewportChanged(initialViewport)
    }

    suspend fun setOfflineMode(enabled: Boolean, snapshotKey: String? = offlineSnapshotKey) {
        lock.withLock {
            offlineMode = enabled
            offlineSnapshotKey = snapshotKey
            if (!enabled) {
                offlineColumnCells.clear()
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = null)
            }
        }
    }

    suspend fun replayOfflineEdits(
        ops: List<OfflineEditOp>,
        queueManager: OfflineSyncQueueManager? = offlineQueueManager,
    ): Result<Int> {
        if (ops.isEmpty()) return Result.success(0)
        val isOff = lock.withLock { offlineMode || currentInstanceId.isBlank() }
        if (isOff) {
            return Result.failure(IllegalStateException("Reconnect to a live server session before replaying edits"))
        }
        var applied = 0
        for (op in ops) {
            val res = when (op) {
                is OfflineEditOp.SetCells -> editRange(
                    GridSelectionRange(op.minRow, op.minCol, op.maxRow, op.maxCol),
                    op.rawText,
                )
                is OfflineEditOp.ClearRange -> clearRange(
                    GridSelectionRange(op.minRow, op.minCol, op.maxRow, op.maxCol),
                )
                is OfflineEditOp.PasteTsv -> pasteClipboardText(
                    GridSelectionRange(op.minRow, op.minCol, op.maxRow, op.maxCol),
                    op.clipboardText,
                )
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull() ?: IllegalStateException("Failed replaying edit #$applied"))
            }
            applied++
            queueManager?.removeHead(1)
        }
        return Result.success(applied)
    }

    suspend fun reloadSchemaAndResetTiles() {
        val (inst, isOffline) = lock.withLock { currentInstanceId to offlineMode }
        if (inst.isBlank() || isOffline) return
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
        val offlineHandled = lock.withLock {
            if (!offlineMode) {
                false
            } else {
                if (currentInstanceId.isNotBlank() && totalDisplayRows > 0 && visibleColumns.isNotEmpty()) {
                    if (recordAsLastViewport) lastViewport = viewport
                    populateOfflineTilesLocked(viewport)
                }
                emitStateLocked(isSyncing = false)
                true
            }
        }
        if (offlineHandled) return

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
                    if (existing != null && existing.isFullyLoaded()) {
                        // Re-insert at tail to mark most recently used
                        tileCache[key] = existing
                    } else {
                        if (existing != null) {
                            tileCache[key] = existing
                        }
                        if (key !in inFlightTiles) {
                            inFlightTiles += key
                            missingKeys += key
                        }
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
        var offlineQueuedOp: OfflineEditOp.SetCells? = null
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

                if (offlineMode) {
                    val op = OfflineEditOp.SetCells(
                        minRow = minRow,
                        maxRow = maxRow,
                        minCol = minCol,
                        maxCol = clampedMaxCol,
                        rawText = rawText,
                    )
                    applyOfflineOpLocallyLocked(op)
                    currentSelection = GridSelectionRange(minRow, minCol, maxRow, clampedMaxCol)
                    lastViewport?.let { populateOfflineTilesLocked(it) }
                    revision++
                    emitStateLocked(isSyncing = false, lastError = null)
                    offlineQueuedOp = op
                    currentInstanceId to null
                } else {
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

        offlineQueuedOp?.let { op ->
            offlineQueueManager?.enqueue(op)
            return Result.success(Unit)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(requireNotNull(block)),
            ),
        )
    }

    suspend fun clearRange(selection: GridSelectionRange): Result<Unit> {
        var offlineQueuedOp: OfflineEditOp.ClearRange? = null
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
                if (offlineMode) {
                    val op = OfflineEditOp.ClearRange(
                        minRow = minRow,
                        maxRow = maxRow,
                        minCol = minCol,
                        maxCol = clampedMaxCol,
                    )
                    applyOfflineOpLocallyLocked(op)
                    lastViewport?.let { populateOfflineTilesLocked(it) }
                    revision++
                    emitStateLocked(isSyncing = false, lastError = null)
                    offlineQueuedOp = op
                    currentInstanceId to null
                } else {
                    emitStateLocked(isSyncing = true, lastError = null)
                    currentInstanceId to DataSetRR.DataBlock(
                        rowStart = minRow,
                        rowCount = maxRow - minRow + 1,
                        columnStart = minCol,
                        columnCount = clampedMaxCol - minCol + 1,
                        clear = true,
                    )
                }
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

        offlineQueuedOp?.let { op ->
            offlineQueueManager?.enqueue(op)
            return Result.success(Unit)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(requireNotNull(block)),
            ),
        )
    }

    suspend fun copySelectionAsTsv(selection: GridSelectionRange): String {
        val (bounds, instId, needsDirectGet, isOff) = lock.withLock {
            if (currentInstanceId.isBlank() || totalDisplayRows <= 0 || visibleColumns.isEmpty()) {
                return ""
            }
            val minR = selection.minRow.coerceIn(0, totalDisplayRows - 1)
            val maxR = selection.maxRow.coerceIn(minR, totalDisplayRows - 1)
            val minC = selection.minCol.coerceIn(0, visibleColumns.lastIndex)
            val maxC = selection.maxCol.coerceIn(minC, visibleColumns.lastIndex)
            val rTiles = ((maxR / tileRows) - (minR / tileRows)) + 1
            val cTiles = ((maxC / tileCols) - (minC / tileCols)) + 1
            Quadruple(
                GridViewport(minR, maxR, minC, maxC),
                currentInstanceId,
                !offlineMode && (rTiles * cTiles > maxCachedTiles),
                offlineMode,
            )
        }

        if (isOff) {
            return lock.withLock {
                buildString {
                    for (r in bounds.firstRow..bounds.lastRow) {
                        if (r > bounds.firstRow) append('\n')
                        for (c in bounds.firstCol..bounds.lastCol) {
                            if (c > bounds.firstCol) append('\t')
                            val colMeta = visibleColumns[c]
                            val cell = offlineColumnCells[colMeta.datasetIndex]?.getOrNull(r)
                                ?: cellAt(r, c)
                            append(cell.value.formatForDisplay())
                        }
                    }
                }
            }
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
        var offlineQueuedOp: OfflineEditOp.PasteTsv? = null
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
                if (offlineMode) {
                    val op = OfflineEditOp.PasteTsv(
                        minRow = minRow,
                        maxRow = maxRow,
                        minCol = minCol,
                        maxCol = clampedMaxCol,
                        clipboardText = normalized,
                    )
                    applyOfflineOpLocallyLocked(op)
                    lastViewport?.let { populateOfflineTilesLocked(it) }
                    revision++
                    emitStateLocked(isSyncing = false, lastError = null)
                    offlineQueuedOp = op
                    currentInstanceId to null
                } else {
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

        offlineQueuedOp?.let { op ->
            offlineQueueManager?.enqueue(op)
            return Result.success(Unit)
        }

        return sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incData = true,
                incSchema = false,
                data_ = listOf(requireNotNull(block)),
            ),
        )
    }

    suspend fun undo(): Result<Unit> {
        val instId = lock.withLock {
            if (offlineMode) return Result.failure(IllegalStateException("Offline: undo/redo require server connection"))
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
            if (offlineMode) return Result.failure(IllegalStateException("Offline: undo/redo require server connection"))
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
                val targetIndex = resolveColumnInsertIndexLocked(afterDisplayCol = afterDisplayCol)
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
                if (existing.columnType != ColumnType.FILTER &&
                    allColumns.count { !it.hidden && it.columnType != ColumnType.FILTER } <= 1
                ) {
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

    suspend fun upsertComputedVariable(request: ComputedVariableRequest): Result<DerivedVariableOutcome> {
        val cleanName = request.name.trim()
        val normalizedFormula = normalizeJamoviFormula(request.formula)
        val (instId, existingCol, targetIndex, curFiltersVisible) = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                if (cleanName.isEmpty()) throw IllegalArgumentException("Computed variable name cannot be blank")
                if (normalizedFormula.isEmpty()) throw IllegalArgumentException("Enter a formula (e.g. LN(x), LOG(x), or BOXCOX(x))")
                if (allColumns.any { it.id != request.columnId && it.name == cleanName }) {
                    throw IllegalArgumentException("A variable named '$cleanName' already exists")
                }
                val existing = request.columnId?.let { cid ->
                    allColumns.firstOrNull { it.id == cid }
                        ?: throw IllegalArgumentException("Computed variable id $cid not found")
                }
                val idx = existing?.datasetIndex ?: resolveColumnInsertIndexLocked(afterDisplayCol = request.afterDisplayCol)
                emitStateLocked(isSyncing = true, lastError = null)
                Quadruple(currentInstanceId, existing, idx, filtersVisible)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Invalid computed variable")
            }
            return Result.failure(t)
        }

        return try {
            val resolvedColId: Int
            val baseCol: GridColumnMeta?
            if (existingCol == null) {
                val insResp = comsClient.sendDataSetRR(
                    instanceId = instId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = curFiltersVisible,
                            columns = listOf(
                                DataSetSchema.ColumnSchema(
                                    index = targetIndex,
                                    action = DataSetSchema.ColumnSchema.Action.INSERT,
                                    name = cleanName,
                                    columnType = ColumnType.COMPUTED,
                                    dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                                    measureType = if (request.measureType == DataSetSchema.MeasureType.NONE) {
                                        DataSetSchema.MeasureType.CONTINUOUS
                                    } else {
                                        request.measureType
                                    },
                                ),
                            ),
                        ),
                    ),
                )
                val insertedPb = insResp.schema?.columns?.firstOrNull {
                    it.columnType == ColumnType.COMPUTED && it.name == cleanName
                } ?: insResp.schema?.columns?.lastOrNull()
                    ?: throw IllegalStateException("Server did not return inserted computed column")
                lock.withLock {
                    if (currentInstanceId == instId) applyIncomingDataSetRR(insResp, clearBeforeApply = false)
                }
                resolvedColId = insertedPb.id
                baseCol = lock.withLock { allColumns.firstOrNull { it.id == resolvedColId } }
            } else {
                resolvedColId = existingCol.id
                baseCol = existingCol
            }

            val modResp = comsClient.sendDataSetRR(
                instanceId = instId,
                request = DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = lock.withLock { filtersVisible },
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = resolvedColId,
                                index = baseCol?.datasetIndex ?: targetIndex,
                                action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                name = cleanName,
                                description = request.description.trim(),
                                columnType = ColumnType.COMPUTED,
                                dataType = baseCol?.dataType ?: DataSetSchema.ColumnSchema.DataType.DECIMAL,
                                measureType = if (request.measureType != DataSetSchema.MeasureType.NONE) {
                                    request.measureType
                                } else {
                                    baseCol?.measureType ?: DataSetSchema.MeasureType.CONTINUOUS
                                },
                                width = baseCol?.widthDp ?: 108,
                                dps = baseCol?.dps ?: 2,
                                formula = normalizedFormula,
                            ),
                        ),
                    ),
                ),
            )
            finishDerivedMutation(instId, modResp, targetColumnId = resolvedColId, targetTransformId = null)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSyncing = inFlightTiles.isNotEmpty()) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Computed variable failed")
            }
            Result.failure(t)
        }
    }

    suspend fun upsertRecodedVariable(request: RecodedVariableRequest): Result<DerivedVariableOutcome> {
        val cleanVarName = request.name.trim()
        val encodedFormula = encodeTransformFormula(request.rules, request.elseExpr)
        val prep = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                val sourceCol = allColumns.firstOrNull { it.id == request.sourceColumnId && it.columnType != ColumnType.FILTER }
                    ?: throw IllegalArgumentException("Select a valid source variable to recode")
                if (cleanVarName.isNotEmpty() && allColumns.any { it.id != request.columnId && it.name == cleanVarName }) {
                    throw IllegalArgumentException("A variable named '$cleanVarName' already exists")
                }
                val existingCol = request.columnId?.let { cid ->
                    allColumns.firstOrNull { it.id == cid }
                        ?: throw IllegalArgumentException("Recoded variable id $cid not found")
                }
                val targetIndex = existingCol?.datasetIndex ?: resolveColumnInsertIndexLocked(
                    afterDisplayCol = request.afterDisplayCol,
                    fallbackDatasetIndex = sourceCol.datasetIndex + 1,
                )
                val existingTrans = request.transformId?.let { tid -> allTransforms.firstOrNull { it.id == tid } }
                val transName = request.transformName.trim().ifEmpty {
                    existingTrans?.name?.takeIf { it.isNotBlank() } ?: "Transform ${allTransforms.size + 1}"
                }
                emitStateLocked(isSyncing = true, lastError = null)
                RecodePlan(
                    instanceId = currentInstanceId,
                    existingCol = existingCol,
                    targetIndex = targetIndex,
                    existingTransform = existingTrans,
                    transformName = transName,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Invalid recoded variable")
            }
            return Result.failure(t)
        }

        return try {
            val resolvedTransformId: Int
            if (prep.existingTransform == null) {
                val createTransResp = comsClient.sendDataSetRR(
                    instanceId = prep.instanceId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = lock.withLock { filtersVisible },
                            transforms = listOf(
                                DataSetSchema.TransformSchema(
                                    action = DataSetSchema.TransformSchema.Action.CREATE,
                                    name = prep.transformName,
                                    description = request.description.trim(),
                                    suffix = request.transformSuffix.trim(),
                                    measureType = request.measureType,
                                    formula = emptyList(),
                                ),
                            ),
                        ),
                    ),
                )
                val createdTransPb = createTransResp.schema?.transforms?.firstOrNull()
                    ?: throw IllegalStateException("Server did not return created TransformSchema")
                lock.withLock {
                    if (currentInstanceId == prep.instanceId) applyIncomingDataSetRR(createTransResp, clearBeforeApply = false)
                }
                resolvedTransformId = createdTransPb.id
            } else {
                resolvedTransformId = prep.existingTransform.id
            }

            // Always send UPDATE so server DataSetController calls transform.parse_formula()
            val updateTransResp = comsClient.sendDataSetRR(
                instanceId = prep.instanceId,
                request = DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = lock.withLock { filtersVisible },
                        transforms = listOf(
                            DataSetSchema.TransformSchema(
                                id = resolvedTransformId,
                                action = DataSetSchema.TransformSchema.Action.UPDATE,
                                name = prep.transformName,
                                description = request.description.trim(),
                                suffix = request.transformSuffix.trim(),
                                measureType = request.measureType,
                                formula = encodedFormula,
                            ),
                        ),
                    ),
                ),
            )
            lock.withLock {
                if (currentInstanceId == prep.instanceId) applyIncomingDataSetRR(updateTransResp, clearBeforeApply = false)
            }

            val resolvedColId: Int
            val autoAssignedName: String
            val colIndex: Int
            if (prep.existingCol == null) {
                val insColResp = comsClient.sendDataSetRR(
                    instanceId = prep.instanceId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = lock.withLock { filtersVisible },
                            columns = listOf(
                                DataSetSchema.ColumnSchema(
                                    index = prep.targetIndex,
                                    action = DataSetSchema.ColumnSchema.Action.INSERT,
                                    columnType = ColumnType.RECODED,
                                    dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                                    measureType = if (request.measureType == DataSetSchema.MeasureType.NONE) {
                                        DataSetSchema.MeasureType.NOMINAL
                                    } else {
                                        request.measureType
                                    },
                                ),
                            ),
                        ),
                    ),
                )
                val insertedPb = insColResp.schema?.columns?.firstOrNull { it.columnType == ColumnType.RECODED }
                    ?: insColResp.schema?.columns?.lastOrNull()
                    ?: throw IllegalStateException("Server did not return inserted recoded column")
                lock.withLock {
                    if (currentInstanceId == prep.instanceId) applyIncomingDataSetRR(insColResp, clearBeforeApply = false)
                }
                resolvedColId = insertedPb.id
                autoAssignedName = insertedPb.name
                colIndex = insertedPb.index
            } else {
                resolvedColId = prep.existingCol.id
                autoAssignedName = prep.existingCol.name
                colIndex = prep.existingCol.datasetIndex
            }

            val useAutoMeasure = request.measureType == DataSetSchema.MeasureType.NONE
            var modColResp = comsClient.sendDataSetRR(
                instanceId = prep.instanceId,
                request = DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = lock.withLock { filtersVisible },
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = resolvedColId,
                                index = colIndex,
                                action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                name = cleanVarName.ifEmpty { autoAssignedName },
                                description = request.description.trim(),
                                columnType = ColumnType.RECODED,
                                autoMeasure = useAutoMeasure,
                                measureType = if (useAutoMeasure) DataSetSchema.MeasureType.NOMINAL else request.measureType,
                                trimLevels = true,
                                parentId = request.sourceColumnId,
                                transform = resolvedTransformId,
                                width = 116,
                            ),
                        ),
                    ),
                ),
            )

            val serverRecodedCol = modColResp.schema?.columns?.firstOrNull { it.id == resolvedColId }
            if (cleanVarName.isNotEmpty() && serverRecodedCol != null && serverRecodedCol.name != cleanVarName) {
                lock.withLock {
                    if (currentInstanceId == prep.instanceId) applyIncomingDataSetRR(modColResp, clearBeforeApply = false)
                }
                modColResp = comsClient.sendDataSetRR(
                    instanceId = prep.instanceId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = lock.withLock { filtersVisible },
                            columns = listOf(
                                serverRecodedCol.copy(
                                    action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                    name = cleanVarName,
                                    description = request.description.trim(),
                                ),
                            ),
                        ),
                    ),
                )
            }

            finishDerivedMutation(
                instId = prep.instanceId,
                response = modColResp,
                targetColumnId = resolvedColId,
                targetTransformId = resolvedTransformId,
            )
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSyncing = inFlightTiles.isNotEmpty()) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Recoded variable failed")
            }
            Result.failure(t)
        }
    }

    suspend fun upsertFilterRule(request: FilterRuleRequest): Result<DerivedVariableOutcome> {
        val normalizedFormula = normalizeJamoviFormula(request.formula)
        val (instId, existingFilter, insertIndex, nextFilterNo) = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                if (normalizedFormula.isEmpty()) throw IllegalArgumentException("Enter a filter expression (e.g. len > 20)")
                val existing = request.filterColumnId?.let { fid ->
                    allColumns.firstOrNull { it.id == fid && it.columnType == ColumnType.FILTER }
                        ?: throw IllegalArgumentException("Filter id $fid not found")
                }
                val filterCols = allColumns.filter { it.columnType == ColumnType.FILTER }
                val idx = existing?.datasetIndex ?: filterCols.size
                val fNo = existing?.filterNo?.takeIf { it > 0 } ?: ((filterCols.maxOfOrNull { it.filterNo } ?: 0) + 1)
                emitStateLocked(isSyncing = true, lastError = null)
                Quadruple(currentInstanceId, existing, idx, fNo)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Invalid filter formula")
            }
            return Result.failure(t)
        }

        return try {
            val resolvedFilterId: Int
            val filterName: String
            val filterIndex: Int
            val resolvedFilterNo: Int
            if (existingFilter == null) {
                val curFiltersVis = lock.withLock { filtersVisible }
                val insResp = comsClient.sendDataSetRR(
                    instanceId = instId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        incSchema = true,
                        schema = DataSetSchema(
                            filtersVisible = curFiltersVis,
                            columns = listOf(
                                DataSetSchema.ColumnSchema(
                                    index = insertIndex,
                                    action = DataSetSchema.ColumnSchema.Action.INSERT,
                                    columnType = ColumnType.FILTER,
                                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                                    measureType = DataSetSchema.MeasureType.NOMINAL,
                                    active = request.active,
                                    filterNo = nextFilterNo,
                                    hidden = !curFiltersVis,
                                ),
                            ),
                        ),
                    ),
                )
                val insertedPb = insResp.schema?.columns?.lastOrNull { it.columnType == ColumnType.FILTER }
                    ?: insResp.schema?.columns?.firstOrNull()
                    ?: throw IllegalStateException("Server did not return inserted filter column")
                lock.withLock {
                    if (currentInstanceId == instId) applyIncomingDataSetRR(insResp, clearBeforeApply = false)
                }
                resolvedFilterId = insertedPb.id
                filterName = insertedPb.name
                filterIndex = insertedPb.index
                resolvedFilterNo = if (insertedPb.filterNo > 0) insertedPb.filterNo else nextFilterNo
            } else {
                resolvedFilterId = existingFilter.id
                filterName = existingFilter.name
                filterIndex = existingFilter.datasetIndex
                resolvedFilterNo = existingFilter.filterNo
            }

            val curVis = lock.withLock { filtersVisible }
            val modResp = comsClient.sendDataSetRR(
                instanceId = instId,
                request = DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = curVis,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = resolvedFilterId,
                                index = filterIndex,
                                action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                name = filterName,
                                description = request.description.trim(),
                                columnType = ColumnType.FILTER,
                                dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                                measureType = DataSetSchema.MeasureType.NOMINAL,
                                formula = normalizedFormula,
                                active = request.active,
                                filterNo = resolvedFilterNo,
                                hidden = !curVis,
                                width = 78,
                            ),
                        ),
                    ),
                ),
            )
            finishDerivedMutation(instId, modResp, targetColumnId = resolvedFilterId, targetTransformId = null)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSyncing = inFlightTiles.isNotEmpty()) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Filter update failed")
            }
            Result.failure(t)
        }
    }

    suspend fun setFilterActive(filterColumnId: Int, active: Boolean): Result<Unit> {
        val (instId, req) = try {
            lock.withLock {
                if (currentInstanceId.isBlank()) throw IllegalStateException("No dataset loaded")
                val existing = allColumns.firstOrNull { it.id == filterColumnId && it.columnType == ColumnType.FILTER }
                    ?: throw IllegalArgumentException("Filter id $filterColumnId not found")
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
                                action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                name = existing.name,
                                description = existing.description,
                                columnType = ColumnType.FILTER,
                                dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                                measureType = DataSetSchema.MeasureType.NOMINAL,
                                formula = existing.formula,
                                active = active,
                                filterNo = existing.filterNo,
                                hidden = !filtersVisible,
                                width = existing.widthDp,
                            ),
                        ),
                    ),
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSyncing = inFlightTiles.isNotEmpty(), lastError = t.message ?: "Filter toggle failed")
            }
            return Result.failure(t)
        }
        return sendMutationRequest(instanceId = instId, request = req)
    }

    suspend fun setFiltersVisible(visible: Boolean): Result<Unit> {
        val instId = lock.withLock {
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No dataset loaded"))
            emitStateLocked(isSyncing = true, lastError = null)
            currentInstanceId
        }
        val res = sendMutationRequest(
            instanceId = instId,
            request = DataSetRR(
                op = GetSet.SET,
                incSchema = true,
                schema = DataSetSchema(filtersVisible = visible),
            ),
        )
        if (res.isSuccess) {
            // Reset tile cache when toggling excluded-row display mode (`ex_filtered`)
            lock.withLock {
                tileCache.clear()
                rowMetaTileCache.clear()
                datasetRowToDisplayRow.clear()
                schemaEpoch++
                emitStateLocked()
            }
            val vp = lock.withLock { lastViewport }
            if (vp != null) {
                fetchTilesForRegion(vp, recordAsLastViewport = false)
            }
        }
        return res
    }

    suspend fun deleteTransform(transformId: Int): Result<Unit> {
        val (instId, req) = lock.withLock {
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No dataset loaded"))
            if (allTransforms.none { it.id == transformId }) {
                return Result.failure(IllegalArgumentException("Transform id $transformId not found"))
            }
            emitStateLocked(isSyncing = true, lastError = null)
            currentInstanceId to DataSetRR(
                op = GetSet.SET,
                incSchema = true,
                schema = DataSetSchema(
                    filtersVisible = filtersVisible,
                    transforms = listOf(
                        DataSetSchema.TransformSchema(
                            id = transformId,
                            action = DataSetSchema.TransformSchema.Action.REMOVE,
                        ),
                    ),
                ),
            )
        }
        return sendMutationRequest(instanceId = instId, request = req)
    }

    private suspend fun finishDerivedMutation(
        instId: String,
        response: DataSetRR,
        targetColumnId: Int?,
        targetTransformId: Int?,
    ): Result<DerivedVariableOutcome> {
        val (vpToEnsure, outcome) = lock.withLock {
            if (currentInstanceId == instId) {
                applyIncomingDataSetRR(response, clearBeforeApply = false)
            }
            val col = targetColumnId?.let { cid -> allColumns.firstOrNull { it.id == cid } }
            val trans = targetTransformId?.let { tid -> allTransforms.firstOrNull { it.id == tid } }
            val err = trans?.firstErrorMessageOrNull()
                ?: col?.formulaMessage?.takeIf { it.isNotBlank() }
            if (err != null) {
                emitStateLocked(
                    isSyncing = inFlightTiles.isNotEmpty(),
                    lastError = err,
                )
            }
            lastViewport to DerivedVariableOutcome(column = col, transform = trans, formulaError = err)
        }
        if (vpToEnsure != null) {
            fetchTilesForRegion(vpToEnsure, recordAsLastViewport = false)
            if (outcome.formulaError != null) {
                lock.withLock {
                    if (currentInstanceId == instId) {
                        emitStateLocked(
                            isSyncing = inFlightTiles.isNotEmpty(),
                            lastError = outcome.formulaError,
                        )
                    }
                }
            }
        }
        return Result.success(outcome)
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
        if (schema != null && (rr.incSchema || schema.columns.isNotEmpty() || schema.transforms.isNotEmpty() || clearBeforeApply)) {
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
        allTransforms.clear()
        for (transPb in schema.transforms) {
            allTransforms += toTransformMeta(transPb)
        }
        updateVisibleColumnsAndCountsLocked(schema)
    }

    private fun applyIncrementalSchemaLocked(schema: DataSetSchema) {
        if (schema.transforms.isNotEmpty()) {
            for (transPb in schema.transforms) {
                if (transPb.action == DataSetSchema.TransformSchema.Action.REMOVE) {
                    allTransforms.removeAll { it.id == transPb.id }
                } else {
                    val mapped = toTransformMeta(transPb)
                    val existingIdx = allTransforms.indexOfFirst { it.id == transPb.id }
                    if (existingIdx >= 0) {
                        allTransforms[existingIdx] = mapped
                    } else {
                        allTransforms += mapped
                    }
                }
            }
        }
        if (schema.columns.isNotEmpty()) {
            var anyStructuralOrFormatChange = false
            var anyColumnAddedOrRemoved = false
            for (colPb in schema.columns) {
                when (colPb.action) {
                    DataSetSchema.ColumnSchema.Action.REMOVE -> {
                        allColumns.removeAll { it.id == colPb.id }
                        anyStructuralOrFormatChange = true
                        anyColumnAddedOrRemoved = true
                    }
                    DataSetSchema.ColumnSchema.Action.INSERT -> {
                        val insertAt = colPb.index.coerceIn(0, allColumns.size)
                        allColumns.add(insertAt, toColumnMeta(colPb, fallbackIndex = insertAt))
                        anyStructuralOrFormatChange = true
                        anyColumnAddedOrRemoved = true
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
                                oldCol.missingValues != updated.missingValues ||
                                oldCol.formula != updated.formula ||
                                oldCol.formulaMessage != updated.formulaMessage ||
                                oldCol.transform != updated.transform ||
                                oldCol.parentId != updated.parentId
                            if (colPb.dataChanged || formatOrTypeChanged) {
                                invalidateColumnTilesLocked(oldCol.displayIndex)
                                anyStructuralOrFormatChange = true
                            }
                        } else {
                            // Server populate_column_schema uses proto3 default Action.MODIFY (0) for newly inserted columns
                            val insertAt = colPb.index.coerceIn(0, allColumns.size)
                            allColumns.add(insertAt, toColumnMeta(colPb, fallbackIndex = insertAt))
                            anyStructuralOrFormatChange = true
                            anyColumnAddedOrRemoved = true
                        }
                    }
                }
            }
            if (anyStructuralOrFormatChange) {
                if (anyColumnAddedOrRemoved) {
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

        val nonVirtualCols = updatedAll.count { it.columnType != ColumnType.NONE || it.name.isNotBlank() }
        rawColumnCount = if (schema.columnCount > 0) schema.columnCount else nonVirtualCols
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

    private fun resolveColumnInsertIndexLocked(
        afterDisplayCol: Int?,
        fallbackDatasetIndex: Int? = null,
    ): Int {
        val maxRealIndex = if (rawColumnCount > 0) {
            rawColumnCount
        } else {
            allColumns.count { it.columnType != ColumnType.NONE || it.name.isNotBlank() }
        }
        val candidate = when {
            afterDisplayCol != null && afterDisplayCol in visibleColumns.indices -> {
                visibleColumns[afterDisplayCol].datasetIndex + 1
            }
            fallbackDatasetIndex != null -> fallbackDatasetIndex
            else -> maxRealIndex
        }
        return candidate.coerceIn(0, maxRealIndex)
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
            formulaMessage = colPb.formulaMessage,
            importName = colPb.importName,
            transform = colPb.transform,
            parentId = colPb.parentId,
        )
    }

    private fun toTransformMeta(transPb: DataSetSchema.TransformSchema): GridTransformMeta =
        GridTransformMeta(
            id = transPb.id,
            name = transPb.name,
            description = transPb.description,
            suffix = transPb.suffix,
            measureType = transPb.measureType,
            colourIndex = transPb.colourIndex,
            formula = transPb.formula.ifEmpty { listOf("\$source") },
            formulaMessage = transPb.formulaMessage,
        )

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
            allColumns = allColumns.toList(),
            transforms = allTransforms.toList(),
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

    private fun populateOfflineTilesLocked(viewport: GridViewport) {
        if (totalDisplayRows <= 0 || visibleColumns.isEmpty()) return
        val maxRowIdx = totalDisplayRows - 1
        val maxColIdx = visibleColumns.lastIndex
        val minTileRow = (viewport.firstRow.coerceIn(0, maxRowIdx) / tileRows - prefetchTiles).coerceAtLeast(0)
        val maxTileRow = (viewport.lastRow.coerceIn(0, maxRowIdx) / tileRows + prefetchTiles)
            .coerceAtMost(maxRowIdx / tileRows)
        val minTileCol = (viewport.firstCol.coerceIn(0, maxColIdx) / tileCols - prefetchTiles).coerceAtLeast(0)
        val maxTileCol = (viewport.lastCol.coerceIn(0, maxColIdx) / tileCols + prefetchTiles)
            .coerceAtMost(maxColIdx / tileCols)

        for (tr in minTileRow..maxTileRow) {
            val rStart = tr * tileRows
            val rCount = min(tileRows, totalDisplayRows - rStart)
            val existingRowMeta = rowMetaTileCache[tr]
            if (existingRowMeta == null) {
                val metaArr = arrayOfNulls<GridRowMeta?>(tileRows)
                for (lr in 0 until rCount) {
                    val dr = rStart + lr
                    metaArr[lr] = GridRowMeta(
                        displayRowIndex = dr,
                        datasetRowNum = dr,
                        isFilteredOut = false,
                        isLoaded = true,
                    )
                    datasetRowToDisplayRow[dr] = dr
                }
                rowMetaTileCache[tr] = metaArr
            }
            for (tc in minTileCol..maxTileCol) {
                val key = GridTileKey(tr, tc)
                val existing = tileCache.remove(key)
                if (existing != null && existing.isFullyLoaded()) {
                    tileCache[key] = existing
                    continue
                }
                val cStart = tc * tileCols
                val cCount = min(tileCols, visibleColumns.size - cStart)
                val tile = GridTile(rStart, cStart, rCount, cCount)
                for (lc in 0 until cCount) {
                    val colMeta = visibleColumns[cStart + lc]
                    val colCells = offlineColumnCells[colMeta.datasetIndex]
                    for (lr in 0 until rCount) {
                        val rowIdx = rStart + lr
                        val cell = colCells?.getOrNull(rowIdx)?.let {
                            if (it.isLoaded) it else it.copy(isLoaded = true)
                        } ?: GridCell(value = GridCellValue.Empty, isLoaded = true)
                        tile.set(lr, lc, cell)
                    }
                }
                tileCache[key] = tile
            }
        }
        evictOverflowTilesLocked()
    }

    private fun applyOfflineOpLocallyLocked(op: OfflineEditOp) {
        if (visibleColumns.isEmpty()) return
        val maxCol = visibleColumns.lastIndex
        when (op) {
            is OfflineEditOp.SetCells -> {
                val minR = op.minRow.coerceAtLeast(0)
                val maxR = op.maxRow.coerceAtLeast(minR)
                val minC = op.minCol.coerceIn(0, maxCol)
                val maxC = op.maxCol.coerceIn(minC, maxCol)
                for (c in minC..maxC) {
                    val colMeta = visibleColumns[c]
                    val encoded = parseCellValueForColumn(op.rawText, colMeta)
                    val decoded = decodeCell(encoded, colMeta)
                    for (r in minR..maxR) {
                        setOfflineCellLocked(colMeta.datasetIndex, c, r, decoded)
                    }
                }
            }

            is OfflineEditOp.ClearRange -> {
                val minR = op.minRow.coerceAtLeast(0)
                val maxR = op.maxRow.coerceAtLeast(minR)
                val minC = op.minCol.coerceIn(0, maxCol)
                val maxC = op.maxCol.coerceIn(minC, maxCol)
                val empty = GridCell(value = GridCellValue.Empty, isTreatAsMissing = false, isLoaded = true)
                for (c in minC..maxC) {
                    val colMeta = visibleColumns[c]
                    if (colMeta.isComputedOrFilter) continue
                    for (r in minR..maxR) {
                        setOfflineCellLocked(colMeta.datasetIndex, c, r, empty)
                    }
                }
            }

            is OfflineEditOp.PasteTsv -> {
                val rows = op.clipboardText.split('\n')
                val startR = op.minRow.coerceAtLeast(0)
                val startC = op.minCol.coerceIn(0, maxCol)
                rows.forEachIndexed { rOff, line ->
                    val cols = line.split('\t')
                    cols.forEachIndexed { cOff, rawCell ->
                        val targetCol = startC + cOff
                        if (targetCol in 0..maxCol) {
                            val colMeta = visibleColumns[targetCol]
                            if (!colMeta.isComputedOrFilter) {
                                val cell = if (rawCell.isEmpty()) {
                                    GridCell(GridCellValue.Empty, isLoaded = true)
                                } else {
                                    val encoded = parseCellValueForColumn(rawCell, colMeta)
                                    decodeCell(encoded, colMeta)
                                }
                                setOfflineCellLocked(colMeta.datasetIndex, targetCol, startR + rOff, cell)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setOfflineCellLocked(
        datasetCol: Int,
        displayCol: Int,
        displayRow: Int,
        cell: GridCell,
    ) {
        if (displayRow >= totalDisplayRows) {
            totalDisplayRows = displayRow + 1
            rawRowCount = max(rawRowCount, totalDisplayRows)
        }
        val list = offlineColumnCells.getOrPut(datasetCol) { mutableListOf() }
        while (list.size <= displayRow) {
            list += GridCell(value = GridCellValue.Empty, isLoaded = true)
        }
        list[displayRow] = cell
        val key = GridTileKey(displayRow / tileRows, displayCol / tileCols)
        tileCache.remove(key)
    }

    private data class FetchPlan(
        val instanceId: String,
        val epoch: Long,
        val blocks: List<DataSetRR.DataBlock>,
        val keys: List<GridTileKey>,
    )

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    private data class RecodePlan(
        val instanceId: String,
        val existingCol: GridColumnMeta?,
        val targetIndex: Int,
        val existingTransform: GridTransformMeta?,
        val transformName: String,
    )

    companion object {
        const val DEFAULT_TILE_ROWS = 64
        const val DEFAULT_TILE_COLS = 16
        const val DEFAULT_MAX_CACHED_TILES = 48
    }
}
