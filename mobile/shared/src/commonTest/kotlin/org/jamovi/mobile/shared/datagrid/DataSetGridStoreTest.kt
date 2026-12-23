package org.jamovi.mobile.shared.datagrid

import jamovi.coms.ColumnType
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.GetSet
import jamovi.coms.InfoResponse
import jamovi.coms.SpecialValues
import jamovi.coms.Status
import jamovi.coms.VariableLevel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.coms.ComsWebSocketConnector
import org.jamovi.mobile.shared.coms.FakeComsWebSocketSession
import org.jamovi.mobile.shared.coms.JamoviComsClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataSetGridStoreTest {

    @Test
    fun windows10000x100DatasetWithoutLoadingAllCellsUpFrontAndBoundsLruTiles() = runTest {
        val totalRows = 10_000
        val totalCols = 100
        val fetchedBlocks = mutableListOf<DataSetRR.DataBlock>()

        val columns = (0 until totalCols).map { colIdx ->
            DataSetSchema.ColumnSchema(
                id = colIdx + 1,
                index = colIdx,
                name = "V${colIdx + 1}",
                columnType = ColumnType.DATA,
                dataType = if (colIdx % 2 == 0) {
                    DataSetSchema.ColumnSchema.DataType.INTEGER
                } else {
                    DataSetSchema.ColumnSchema.DataType.DECIMAL
                },
                measureType = DataSetSchema.MeasureType.CONTINUOUS,
                width = 96,
                dps = 2,
                hidden = false,
            )
        }
        val info = InfoResponse(
            hasDataSet = true,
            title = "Huge10kBy100",
            schema = DataSetSchema(
                columns = columns,
                rowCount = totalRows,
                vRowCount = totalRows,
                columnCount = totalCols,
                vColumnCount = totalCols,
                tColumnCount = totalCols,
                rowCountExFiltered = totalRows,
                filtersVisible = true,
            ),
        )

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR) {
                        val req = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                        val replyBlocks = req.data_.map { reqBlock ->
                            fetchedBlocks += reqBlock
                            // Server packs values column-major: for c -> for r
                            val vals = ArrayList<DataSetRR.DataBlock.CellValue>(reqBlock.rowCount * reqBlock.columnCount)
                            for (c in 0 until reqBlock.columnCount) {
                                val col = reqBlock.columnStart + c
                                for (r in 0 until reqBlock.rowCount) {
                                    val row = reqBlock.rowStart + r
                                    vals += if (col % 2 == 0) {
                                        DataSetRR.DataBlock.CellValue(i = row * 100 + col)
                                    } else {
                                        DataSetRR.DataBlock.CellValue(d = row + col / 100.0)
                                    }
                                }
                            }
                            DataSetRR.DataBlock(
                                rowStart = reqBlock.rowStart,
                                rowCount = reqBlock.rowCount,
                                columnStart = reqBlock.columnStart,
                                columnCount = reqBlock.columnCount,
                                values = vals,
                            )
                        }
                        val rowBlocks = req.data_.map { b ->
                            DataSetRR.RowData(
                                rowStart = b.rowStart,
                                rowCount = b.rowCount,
                                action = DataSetRR.RowData.RowDataAction.MODIFY,
                                filterData = ByteArray(b.rowCount) { 0 }.toByteString(),
                            )
                        }
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                                payload = JamoviWireCodec.encodeDataSetRR(
                                    DataSetRR(
                                        op = GetSet.GET,
                                        incData = true,
                                        data_ = replyBlocks,
                                        rows = rowBlocks,
                                    ),
                                ).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val store = DataSetGridStore(
            comsClient = comsClient,
            tileRows = 64,
            tileCols = 16,
            maxCachedTiles = 8,
            prefetchTiles = 1,
            parentContext = backgroundScope.coroutineContext,
        )

        comsClient.connect("inst-10k")
        store.loadInitial(
            instanceId = "inst-10k",
            info = info,
            initialViewport = GridViewport(0, 35, 0, 10),
        )

        assertEquals(totalRows, store.state.value.totalRows)
        assertEquals(totalCols, store.state.value.visibleColumns.size)
        val initialFetchedCellCount = fetchedBlocks.sumOf { it.rowCount * it.columnCount }
        assertTrue(initialFetchedCellCount < 10_000, "Must not fetch whole 1M matrix up front; fetched $initialFetchedCellCount")
        assertTrue(store.cellAt(0, 0).isLoaded)
        assertEquals("0", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("10.01", store.cellAt(10, 1).value.formatForDisplay())
        assertFalse(store.cellAt(9999, 99).isLoaded)

        // Rapidly jump to middle and tail across 10k rows and 100 cols -> triggers LRU eviction
        store.onViewportChanged(GridViewport(4980, 5020, 42, 52))
        assertEquals("4995.45", store.cellAt(4995, 45).value.formatForDisplay())

        store.onViewportChanged(GridViewport(7500, 7540, 20, 35))
        store.onViewportChanged(GridViewport(9950, 9999, 88, 99))
        assertEquals("9999.99", store.cellAt(9999, 99).value.formatForDisplay())
        assertEquals("999998", store.cellAt(9999, 98).value.formatForDisplay())
        assertTrue(store.state.value.cachedTileCount <= 8, "LRU cache exceeded cap: ${store.state.value.cachedTileCount}")

        val totalCellsEverRequested = fetchedBlocks.sumOf { it.rowCount * it.columnCount }
        assertTrue(
            totalCellsEverRequested < 50_000,
            "Windowed fetches should remain tiny fraction of 1,000,000 cells; fetched $totalCellsEverRequested",
        )

        store.close()
        comsClient.disconnect()
    }

    @Test
    fun rendersFilteredRowNumsExFilteredCountLevelLabelsAndSparseRowIndices() = runTest {
        lateinit var activeSession: FakeComsWebSocketSession
        val filterSchema = DataSetSchema(
            columns = listOf(
                DataSetSchema.ColumnSchema(
                    id = 1,
                    index = 0,
                    name = "Filter 1",
                    columnType = ColumnType.FILTER,
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.NONE,
                    hidden = false,
                    active = true,
                    filterNo = 1,
                ),
                DataSetSchema.ColumnSchema(
                    id = 2,
                    index = 1,
                    name = "group",
                    columnType = ColumnType.DATA,
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.NOMINAL,
                    hasLevels = true,
                    levels = listOf(
                        VariableLevel(value_ = 1, label = "Control"),
                        VariableLevel(value_ = 2, label = "Treatment"),
                    ),
                ),
                DataSetSchema.ColumnSchema(
                    id = 3,
                    index = 2,
                    name = "score",
                    columnType = ColumnType.DATA,
                    dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                    measureType = DataSetSchema.MeasureType.CONTINUOUS,
                    dps = 3,
                ),
            ),
            rowCount = 10,
            vRowCount = 50,
            columnCount = 3,
            vColumnCount = 2,
            tColumnCount = 3,
            rowCountExFiltered = 4,
            filtersVisible = false,
        )

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR) {
                        val req = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                        // In ex_filtered mode, 4 rows remain matching dataset indices [0, 3, 7, 9]
                        val rowNums = listOf(0, 3, 7, 9)
                        val groupVals = listOf(1, 2, 1, 2).map { DataSetRR.DataBlock.CellValue(i = it) }
                        val scoreVals = listOf(
                            DataSetRR.DataBlock.CellValue(d = 1.2345),
                            DataSetRR.DataBlock.CellValue(d = 5.6, missing = true),
                            DataSetRR.DataBlock.CellValue(o = SpecialValues.MISSING),
                            DataSetRR.DataBlock.CellValue(d = 9.0),
                        )
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                                payload = JamoviWireCodec.encodeDataSetRR(
                                    DataSetRR(
                                        op = GetSet.GET,
                                        incData = true,
                                        data_ = listOf(
                                            DataSetRR.DataBlock(
                                                rowStart = 0,
                                                rowCount = 4,
                                                columnStart = 0,
                                                columnCount = 2,
                                                // Column-major: column 0 (4 cells), then column 1 (4 cells)
                                                values = groupVals + scoreVals,
                                            ),
                                        ),
                                        rows = listOf(
                                            DataSetRR.RowData(
                                                rowStart = 0,
                                                rowCount = 4,
                                                action = DataSetRR.RowData.RowDataAction.MODIFY,
                                                rowNums = rowNums,
                                            ),
                                        ),
                                    ),
                                ).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }.also { activeSession = it }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val store = DataSetGridStore(
            comsClient = comsClient,
            tileRows = 16,
            tileCols = 8,
            parentContext = backgroundScope.coroutineContext,
        )

        comsClient.connect("inst-filt")
        store.loadInitial(
            instanceId = "inst-filt",
            info = InfoResponse(hasDataSet = true, title = "FilteredTrial", schema = filterSchema),
        )

        // With filtersVisible=false and active filter, Filter column is hidden & totalRows == rowCountExFiltered (4)
        assertEquals(2, store.state.value.visibleColumns.size)
        assertEquals(listOf("group", "score"), store.state.value.visibleColumns.map { it.name })
        assertEquals(4, store.state.value.totalRows)
        assertEquals(4, store.state.value.rowCountExFiltered)

        // Check level label resolution, dps formatting, missing values, and dataset rowNums mapping
        assertEquals("Control", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("Treatment", store.cellAt(1, 0).value.formatForDisplay())
        assertEquals("1.235", store.cellAt(0, 1).value.formatForDisplay())
        assertEquals("5.600", store.cellAt(1, 1).value.formatForDisplay())
        assertTrue(store.cellAt(1, 1).isTreatAsMissing)
        assertEquals("", store.cellAt(2, 1).value.formatForDisplay())
        assertEquals("9.000", store.cellAt(3, 1).value.formatForDisplay())

        // Underlying dataset row numbers: [0, 3, 7, 9] -> 1-based UI labels 1, 4, 8, 10 with filter gaps before 1, 2, 3
        assertEquals(listOf(0, 3, 7, 9), (0 until 4).map { store.rowMetaAt(it).datasetRowNum })
        assertFalse(store.hasFilterGapBefore(0))
        assertTrue(store.hasFilterGapBefore(1))
        assertTrue(store.hasFilterGapBefore(2))
        assertTrue(store.hasFilterGapBefore(3))

        // Broadcast sparse DataSetRR with rowIndices = [3, 9] should update display rows 1 and 3 only!
        val revBeforeBroadcast = store.state.value.revision
        activeSession.pushMessage(
            ComsMessage(
                id = 0,
                instanceId = "inst-filt",
                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                payload = JamoviWireCodec.encodeDataSetRR(
                    DataSetRR(
                        op = GetSet.SET,
                        incData = true,
                        data_ = listOf(
                            DataSetRR.DataBlock(
                                rowStart = 0,
                                rowCount = 2,
                                columnStart = 1,
                                columnCount = 1,
                                rowIndices = listOf(3, 9),
                                values = listOf(
                                    DataSetRR.DataBlock.CellValue(d = 42.125),
                                    DataSetRR.DataBlock.CellValue(d = 99.5),
                                ),
                            ),
                        ),
                    ),
                ).toByteString(),
                status = Status.COMPLETE,
            ),
        )
        withTimeout(2_000L) {
            store.state.first { it.revision > revBeforeBroadcast }
        }
        assertEquals("42.125", store.cellAt(1, 1).value.formatForDisplay())
        assertEquals("99.500", store.cellAt(3, 1).value.formatForDisplay())
        assertEquals("1.235", store.cellAt(0, 1).value.formatForDisplay())

        store.close()
        comsClient.disconnect()
    }

    @Test
    fun computesVisibleHorizontalColumnWindowAcross100ColumnsAndFormatsDecimals() {
        val offsets = IntArray(101) { idx -> idx * 100 }
        assertEquals(0..11, computeVisibleColumnWindow(offsets, 0f, 1080f, 100, bufferDp = 120f))
        assertEquals(47..63, computeVisibleColumnWindow(offsets, 4900f, 6200f, 100, bufferDp = 120f))
        assertEquals(86..99, computeVisibleColumnWindow(offsets, 8800f, 10500f, 100, bufferDp = 120f))
        assertEquals(0..-1, computeVisibleColumnWindow(intArrayOf(0), 0f, 800f, 0))

        assertEquals("25.00", formatDecimal(25.0, 2))
        assertEquals("-0.346", formatDecimal(-0.3456, 3))
        assertEquals("42", formatDecimal(42.4, 0))
    }

    @Test
    fun parsesColumnValuesAndRejectsDerivedColumnsOrInvalidNumericInput() {
        val autoCol = GridColumnMeta(
            id = 1, datasetIndex = 0, displayIndex = 0, name = "Auto",
            columnType = ColumnType.DATA,
            dataType = DataSetSchema.ColumnSchema.DataType.TEXT,
            measureType = DataSetSchema.MeasureType.NOMINAL,
            widthDp = 100, dps = 2, hidden = false, active = true, autoMeasure = true,
        )
        assertEquals(42, parseCellValueForColumn("42", autoCol).i)
        assertEquals(3.14, parseCellValueForColumn("3,14", autoCol).d!!, 1e-6)
        assertEquals("hello", parseCellValueForColumn("hello", autoCol).s)
        assertEquals(SpecialValues.MISSING, parseCellValueForColumn("", autoCol).o)
        assertEquals(-2147483648.0, parseCellValueForColumn("-2147483648", autoCol).d!!, 1e-6)

        val decCol = autoCol.copy(
            dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
            measureType = DataSetSchema.MeasureType.CONTINUOUS,
            autoMeasure = false,
        )
        assertEquals(25.5, parseCellValueForColumn("25.5", decCol).d!!, 1e-6)
        assertTrue(runCatching { parseCellValueForColumn("not_a_num", decCol) }.isFailure)

        val intNominalCol = autoCol.copy(
            dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
            measureType = DataSetSchema.MeasureType.NOMINAL,
            autoMeasure = false,
            levelsByValue = mapOf(
                1 to VariableLevel(value_ = 1, label = "Orange Juice"),
                2 to VariableLevel(value_ = 2, label = "Vitamin C"),
            ),
        )
        assertEquals(2, parseCellValueForColumn("Vitamin C", intNominalCol).i)
        assertEquals("Apple", parseCellValueForColumn("Apple", intNominalCol).s)

        val intContCol = intNominalCol.copy(
            measureType = DataSetSchema.MeasureType.CONTINUOUS,
            levelsByValue = emptyMap(),
        )
        assertTrue(runCatching { parseCellValueForColumn("abc", intContCol) }.isFailure)

        val computedCol = autoCol.copy(columnType = ColumnType.COMPUTED)
        assertTrue(runCatching { parseCellValueForColumn("10", computedCol) }.isFailure)

        assertEquals("1\t2\n3\t4", normalizeClipboardTsv("1\t2\r\n3\t4\r\n"))
    }

    @Test
    fun editsClearsCopiesPastesAndTracksChangesCountAndPositionThroughUndoRedo() = runTest {
        val backingScore = mutableListOf(1.0, 2.0, 3.0)
        val backingGroup = mutableListOf("A", "B", "C")
        data class Snapshot(val score: List<Double>, val group: List<String>)
        val history = mutableListOf(Snapshot(backingScore.toList(), backingGroup.toList()))
        var pos = 0

        val requestsSeen = mutableListOf<DataSetRR>()
        val schema = DataSetSchema(
            columns = listOf(
                DataSetSchema.ColumnSchema(
                    id = 1,
                    index = 0,
                    name = "score",
                    columnType = ColumnType.DATA,
                    dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                    measureType = DataSetSchema.MeasureType.CONTINUOUS,
                    dps = 2,
                ),
                DataSetSchema.ColumnSchema(
                    id = 2,
                    index = 1,
                    name = "grp",
                    columnType = ColumnType.DATA,
                    dataType = DataSetSchema.ColumnSchema.DataType.TEXT,
                    measureType = DataSetSchema.MeasureType.NOMINAL,
                ),
            ),
            rowCount = 3,
            vRowCount = 3,
            columnCount = 2,
            vColumnCount = 2,
            tColumnCount = 2,
            rowCountExFiltered = 3,
            filtersVisible = true,
        )

        fun buildDataBlock(rStart: Int, rCount: Int, cStart: Int, cCount: Int): DataSetRR.DataBlock {
            val vals = ArrayList<DataSetRR.DataBlock.CellValue>(rCount * cCount)
            for (c in cStart until cStart + cCount) {
                for (r in rStart until rStart + rCount) {
                    if (c == 0) {
                        val v = backingScore[r]
                        vals += if (v.isNaN()) DataSetRR.DataBlock.CellValue(o = SpecialValues.MISSING) else DataSetRR.DataBlock.CellValue(d = v)
                    } else {
                        val s = backingGroup[r]
                        vals += if (s.isEmpty()) DataSetRR.DataBlock.CellValue(o = SpecialValues.MISSING) else DataSetRR.DataBlock.CellValue(s = s)
                    }
                }
            }
            return DataSetRR.DataBlock(
                rowStart = rStart,
                rowCount = rCount,
                columnStart = cStart,
                columnCount = cCount,
                values = vals,
            )
        }

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR) {
                        val req = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                        requestsSeen += req
                        val resp = when (req.op) {
                            GetSet.GET -> {
                                val blocks = req.data_.map { b -> buildDataBlock(b.rowStart, b.rowCount, b.columnStart, b.columnCount) }
                                DataSetRR(
                                    op = GetSet.GET,
                                    incData = true,
                                    data_ = blocks,
                                    changesCount = if (history.size == 1) 0 else history.size,
                                    changesPosition = if (history.size == 1) -1 else pos,
                                )
                            }
                            GetSet.SET -> {
                                for (b in req.data_) {
                                    if (b.clear) {
                                        for (c in b.columnStart until b.columnStart + b.columnCount) {
                                            for (r in b.rowStart until b.rowStart + b.rowCount) {
                                                if (c == 0) backingScore[r] = Double.NaN else backingGroup[r] = ""
                                            }
                                        }
                                    } else if (b.incCBData) {
                                        val rows = b.cbText.split('\n')
                                        rows.forEachIndexed { rOff, line ->
                                            line.split('\t').forEachIndexed { cOff, token ->
                                                val targetR = b.rowStart + rOff
                                                val targetC = b.columnStart + cOff
                                                if (targetC == 0) backingScore[targetR] = token.toDouble() else backingGroup[targetR] = token
                                            }
                                        }
                                    } else {
                                        for (c in 0 until b.columnCount) {
                                            for (r in 0 until b.rowCount) {
                                                val cv = b.values[c * b.rowCount + r]
                                                val tr = b.rowStart + r
                                                val tc = b.columnStart + c
                                                if (tc == 0) {
                                                    backingScore[tr] = if (cv.o != null) Double.NaN else cv.d!!
                                                } else {
                                                    backingGroup[tr] = if (cv.o != null) "" else cv.s!!
                                                }
                                            }
                                        }
                                    }
                                }
                                while (history.size - 1 > pos) history.removeAt(history.lastIndex)
                                history += Snapshot(backingScore.toList(), backingGroup.toList())
                                pos = history.lastIndex
                                DataSetRR(
                                    op = GetSet.SET,
                                    incData = true,
                                    data_ = listOf(buildDataBlock(0, 3, 0, 2)),
                                    changesCount = history.size,
                                    changesPosition = pos,
                                )
                            }
                            GetSet.UNDO -> {
                                if (pos > 0) pos--
                                val snap = history[pos]
                                backingScore.clear(); backingScore.addAll(snap.score)
                                backingGroup.clear(); backingGroup.addAll(snap.group)
                                DataSetRR(
                                    op = GetSet.UNDO,
                                    incData = true,
                                    data_ = listOf(buildDataBlock(0, 3, 0, 2)),
                                    changesCount = history.size,
                                    changesPosition = pos,
                                )
                            }
                            GetSet.REDO -> {
                                if (pos < history.lastIndex) pos++
                                val snap = history[pos]
                                backingScore.clear(); backingScore.addAll(snap.score)
                                backingGroup.clear(); backingGroup.addAll(snap.group)
                                DataSetRR(
                                    op = GetSet.REDO,
                                    incData = true,
                                    data_ = listOf(buildDataBlock(0, 3, 0, 2)),
                                    changesCount = history.size,
                                    changesPosition = pos,
                                )
                            }
                        }
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                                payload = JamoviWireCodec.encodeDataSetRR(resp).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val store = DataSetGridStore(
            comsClient = comsClient,
            tileRows = 16,
            tileCols = 4,
            parentContext = backgroundScope.coroutineContext,
        )

        comsClient.connect("inst-edit")
        store.loadInitial(
            instanceId = "inst-edit",
            info = InfoResponse(hasDataSet = true, title = "EditTrial", schema = schema, changesCount = 0, changesPosition = -1),
        )
        assertFalse(store.state.value.canUndo)
        assertFalse(store.state.value.canRedo)
        assertEquals(-1, store.state.value.changesPosition)

        // 1) Range edit (rows 0..1, col 0 -> "99.5")
        assertTrue(store.editRange(GridSelectionRange(0, 0, 1, 0), "99.5").isSuccess)
        assertEquals(2, store.state.value.changesCount)
        assertEquals(1, store.state.value.changesPosition)
        assertTrue(store.state.value.canUndo)
        assertFalse(store.state.value.canRedo)
        assertEquals("99.50", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("99.50", store.cellAt(1, 0).value.formatForDisplay())

        // 2) Paste 2x2 TSV clipboard block + copy back
        assertTrue(store.pasteClipboardText(GridSelectionRange(0, 0), "11.1\tX\r\n22.2\tY\r\n").isSuccess)
        val pasteReq = requestsSeen.last().data_.single()
        assertTrue(pasteReq.incCBData)
        assertEquals("11.1\tX\n22.2\tY", pasteReq.cbText)
        assertEquals(3, store.state.value.changesCount)
        assertEquals(2, store.state.value.changesPosition)
        assertEquals("11.10\tX\n22.20\tY", store.copySelectionAsTsv(GridSelectionRange(0, 0, 1, 1)))

        // 3) Undo twice -> back to initial state; Redo once -> back to 99.5 range edit
        assertTrue(store.undo().isSuccess)
        assertEquals(1, store.state.value.changesPosition)
        assertTrue(store.state.value.canUndo)
        assertTrue(store.state.value.canRedo)
        assertEquals("99.50", store.cellAt(0, 0).value.formatForDisplay())

        assertTrue(store.undo().isSuccess)
        assertEquals(0, store.state.value.changesPosition)
        assertFalse(store.state.value.canUndo)
        assertTrue(store.state.value.canRedo)
        assertEquals("1.00", store.cellAt(0, 0).value.formatForDisplay())

        assertTrue(store.redo().isSuccess)
        assertEquals(1, store.state.value.changesPosition)
        assertEquals("99.50", store.cellAt(1, 0).value.formatForDisplay())

        // 4) Clear selection clears cell and truncates redo branch
        assertTrue(store.clearRange(GridSelectionRange(0, 0, 0, 1)).isSuccess)
        assertEquals(3, store.state.value.changesCount)
        assertEquals(2, store.state.value.changesPosition)
        assertFalse(store.state.value.canRedo)
        assertEquals("", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("", store.cellAt(0, 1).value.formatForDisplay())

        store.close()
        comsClient.disconnect()
    }

    @Test
    fun validatesVariableUpdatesAndNormalizesMissingValueRules() {
        assertEquals("== -99", normalizeMissingValueRule("-99", DataSetSchema.ColumnSchema.DataType.INTEGER))
        assertEquals("== 'NA'", normalizeMissingValueRule("NA", DataSetSchema.ColumnSchema.DataType.TEXT))
        assertEquals("< 0", normalizeMissingValueRule(" < 0 ", DataSetSchema.ColumnSchema.DataType.DECIMAL))
        assertEquals(null, normalizeMissingValueRule("   ", DataSetSchema.ColumnSchema.DataType.DECIMAL))

        val cols = listOf(
            GridColumnMeta(
                id = 1, datasetIndex = 0, displayIndex = 0, name = "len",
                columnType = ColumnType.DATA,
                dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                measureType = DataSetSchema.MeasureType.CONTINUOUS,
                widthDp = 100, dps = 2, hidden = false, active = true,
            ),
            GridColumnMeta(
                id = 2, datasetIndex = 1, displayIndex = 1, name = "group",
                columnType = ColumnType.DATA,
                dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                measureType = DataSetSchema.MeasureType.NOMINAL,
                widthDp = 100, dps = 0, hidden = false, active = true,
            ),
        )

        assertTrue(
            validateVariableUpdate(
                VariableUpdateRequest(
                    columnId = 2,
                    name = "",
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.NOMINAL,
                ),
                cols,
            ) != null,
        )
        assertTrue(
            validateVariableUpdate(
                VariableUpdateRequest(
                    columnId = 2,
                    name = "len",
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.NOMINAL,
                ),
                cols,
            ) != null,
        )
        assertTrue(
            validateVariableUpdate(
                VariableUpdateRequest(
                    columnId = 2,
                    name = "group",
                    dataType = DataSetSchema.ColumnSchema.DataType.TEXT,
                    measureType = DataSetSchema.MeasureType.CONTINUOUS,
                ),
                cols,
            ) != null,
        )
        assertEquals(
            null,
            validateVariableUpdate(
                VariableUpdateRequest(
                    columnId = 2,
                    name = "group_num",
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.CONTINUOUS,
                ),
                cols,
            ),
        )
    }

    @Test
    fun modifiesVariableMeasureLevelsMissingRulesInsertDeleteAndInvalidatesColumnTiles() = runTest {
        var currentColSchema = DataSetSchema.ColumnSchema(
            id = 10,
            index = 0,
            name = "dose",
            description = "",
            columnType = ColumnType.DATA,
            dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
            measureType = DataSetSchema.MeasureType.NOMINAL,
            autoMeasure = false,
            hasLevels = true,
            levels = listOf(
                VariableLevel(value_ = 1, label = "low", importValue = "1", pinned = false),
                VariableLevel(value_ = 2, label = "high", importValue = "2", pinned = false),
            ),
            trimLevels = true,
            missingValues = emptyList(),
        )
        val extraCols = mutableListOf<DataSetSchema.ColumnSchema>()
        val seenRequests = mutableListOf<DataSetRR>()
        var getCalls = 0

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR) {
                        val req = JamoviWireCodec.decodeDataSetRR(msg.payload.toByteArray())
                        seenRequests += req
                        val resp = when (req.op) {
                            GetSet.GET -> {
                                getCalls++
                                val blockCols = (listOf(currentColSchema) + extraCols)
                                val vals = ArrayList<DataSetRR.DataBlock.CellValue>()
                                for (c in blockCols.indices) {
                                    vals += DataSetRR.DataBlock.CellValue(i = 1)
                                    vals += DataSetRR.DataBlock.CellValue(i = 2)
                                }
                                DataSetRR(
                                    op = GetSet.GET,
                                    incData = true,
                                    data_ = listOf(
                                        DataSetRR.DataBlock(
                                            rowStart = 0,
                                            rowCount = 2,
                                            columnStart = 0,
                                            columnCount = blockCols.size,
                                            values = vals,
                                        ),
                                    ),
                                )
                            }
                            GetSet.SET -> {
                                val modCol = req.schema?.columns?.firstOrNull()
                                    ?: error("Expected schema column in SET")
                                when (modCol.action) {
                                    DataSetSchema.ColumnSchema.Action.MODIFY -> {
                                        currentColSchema = modCol
                                        DataSetRR(
                                            op = GetSet.SET,
                                            incSchema = true,
                                            schema = DataSetSchema(
                                                filtersVisible = true,
                                                columns = listOf(currentColSchema),
                                                rowCount = 2,
                                                vRowCount = 2,
                                                columnCount = 1 + extraCols.size,
                                                vColumnCount = 1 + extraCols.size,
                                                tColumnCount = 1 + extraCols.size,
                                                rowCountExFiltered = 2,
                                            ),
                                            changesCount = 2,
                                            changesPosition = 1,
                                        )
                                    }
                                    DataSetSchema.ColumnSchema.Action.INSERT -> {
                                        val inserted = modCol.copy(
                                            id = 99,
                                            name = modCol.name.ifBlank { "Var 2" },
                                            action = DataSetSchema.ColumnSchema.Action.INSERT,
                                        )
                                        extraCols += inserted
                                        DataSetRR(
                                            op = GetSet.SET,
                                            incSchema = true,
                                            schema = DataSetSchema(
                                                filtersVisible = true,
                                                columns = listOf(inserted),
                                                rowCount = 2,
                                                vRowCount = 2,
                                                columnCount = 2,
                                                vColumnCount = 2,
                                                tColumnCount = 2,
                                                rowCountExFiltered = 2,
                                            ),
                                            changesCount = 3,
                                            changesPosition = 2,
                                        )
                                    }
                                    DataSetSchema.ColumnSchema.Action.REMOVE -> {
                                        extraCols.removeAll { it.id == modCol.id }
                                        DataSetRR(
                                            op = GetSet.SET,
                                            incSchema = true,
                                            schema = DataSetSchema(
                                                filtersVisible = true,
                                                columns = listOf(modCol),
                                                rowCount = 2,
                                                vRowCount = 2,
                                                columnCount = 1,
                                                vColumnCount = 1,
                                                tColumnCount = 1,
                                                rowCountExFiltered = 2,
                                            ),
                                            changesCount = 4,
                                            changesPosition = 3,
                                        )
                                    }
                                }
                            }
                            else -> DataSetRR(op = req.op)
                        }
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                                payload = JamoviWireCodec.encodeDataSetRR(resp).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val store = DataSetGridStore(
            comsClient = comsClient,
            tileRows = 16,
            tileCols = 4,
            parentContext = backgroundScope.coroutineContext,
        )
        comsClient.connect("inst-var")
        store.loadInitial(
            instanceId = "inst-var",
            info = InfoResponse(
                hasDataSet = true,
                title = "VarEditorTrial",
                schema = DataSetSchema(
                    columns = listOf(currentColSchema),
                    rowCount = 2,
                    vRowCount = 2,
                    columnCount = 1,
                    vColumnCount = 1,
                    tColumnCount = 1,
                    rowCountExFiltered = 2,
                    filtersVisible = true,
                ),
            ),
        )
        // Before switch: NOMINAL level labels displayed ("low", "high")
        assertEquals("low", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("high", store.cellAt(1, 0).value.formatForDisplay())
        val initialGets = getCalls

        // Pin & rename/reorder levels first while ORDINAL
        val reordered = listOf(
            VariableLevel(value_ = 2, label = "High Dose", importValue = "2", pinned = true),
            VariableLevel(value_ = 1, label = "Low Dose", importValue = "1", pinned = true),
        )
        assertTrue(
            store.modifyVariable(
                VariableUpdateRequest(
                    columnId = 10,
                    name = "dose_ord",
                    description = "Dosage ordinal",
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.ORDINAL,
                    trimLevels = false,
                    orderedLevels = reordered,
                    missingValues = listOf("== -99"),
                ),
            ).isSuccess,
        )
        assertTrue(getCalls > initialGets, "Expected invalidated column tiles to re-fetch after schema update")
        assertEquals("Low Dose", store.cellAt(0, 0).value.formatForDisplay())
        val updatedMeta = store.state.value.visibleColumns.single()
        assertEquals("dose_ord", updatedMeta.name)
        assertEquals("Dosage ordinal", updatedMeta.description)
        assertEquals(DataSetSchema.MeasureType.ORDINAL, updatedMeta.measureType)
        assertFalse(updatedMeta.trimLevels)
        assertEquals(listOf("== -99"), updatedMeta.missingValues)
        assertEquals(listOf(2, 1), updatedMeta.orderedLevels.map { it.value_ })
        assertTrue(updatedMeta.orderedLevels.all { it.pinned })

        // Now switch Nominal/Ordinal -> Continuous -> levels cleared and raw numbers displayed ("1", "2")
        assertTrue(
            store.modifyVariable(
                VariableUpdateRequest(
                    columnId = 10,
                    name = "dose_cont",
                    description = "Numeric dosage",
                    dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                    measureType = DataSetSchema.MeasureType.CONTINUOUS,
                    orderedLevels = updatedMeta.orderedLevels,
                    missingValues = listOf("== -99"),
                ),
            ).isSuccess,
        )
        assertEquals(DataSetSchema.MeasureType.CONTINUOUS, store.state.value.visibleColumns.single().measureType)
        assertEquals("1", store.cellAt(0, 0).value.formatForDisplay())
        assertEquals("2", store.cellAt(1, 0).value.formatForDisplay())

        // Insert then delete variable
        assertTrue(store.insertDataVariable(afterDisplayCol = 0, name = "extra").isSuccess)
        assertEquals(listOf("dose_cont", "extra"), store.state.value.visibleColumns.map { it.name })
        assertTrue(store.deleteVariable(99).isSuccess)
        assertEquals(listOf("dose_cont"), store.state.value.visibleColumns.map { it.name })

        store.close()
        comsClient.disconnect()
    }
}
