package org.jamovi.mobile.shared.live

import jamovi.coms.ColumnType
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.GetSet
import kotlinx.coroutines.runBlocking
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Live Docker integration verification for `JM-301`: windowed `DataSetRR` loading and filtered
 * row display (`rowNums` / `rowCountExFiltered`) against real C++/Python `DataSetController`.
 */
class Phase3LiveDataGridIntegrationTest {

    @Test
    fun verifyWindowedGridAndServerFilterEvaluationOnLiveDockerServer() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")
        val savPath = System.getenv("JAMOVI_LIVE_SAV_PATH") ?: error("JAMOVI_LIVE_SAV_PATH required")

        val caPem = File(caCertPath).readText()
        val config = JamoviServerConfig(
            baseUrl = baseUrl,
            bearerTokenProvider = { jwt },
            acceptLanguage = "en",
            requestTimeoutMs = 60_000L,
        )
        val httpClient = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(caPem)),
        )
        val comsClient = JamoviComsClient(KtorComsWebSocketConnector(httpClient.httpClient, config))
        val gridStore = DataSetGridStore(
            comsClient = comsClient,
            tileRows = 16,
            tileCols = 4,
            maxCachedTiles = 16,
            prefetchTiles = 0,
        )

        try {
            val savFile = File(savPath)
            assertTrue(savFile.exists(), "Missing SAV fixture: $savPath")
            val opened = httpClient.openFile("Tooth Growth.sav", savFile.readBytes())
            val ok = assertIs<OpenResult.Ok>(opened)
            val instId = ok.instanceId!!

            comsClient.connect(instId)
            comsClient.requestInstance(instId)
            val info = comsClient.requestInfo(instId)

            gridStore.loadInitial(
                instanceId = instId,
                title = "Tooth Growth",
                info = info,
                initialViewport = GridViewport(0, 15, 0, 2),
            )

            assertEquals(60, gridStore.state.value.rawRowCount)
            assertEquals(60, gridStore.state.value.rowCountExFiltered)
            val cols = gridStore.state.value.visibleColumns.map { it.name }
            assertEquals(listOf("len", "supp", "dose"), cols.take(3))
            val row0Len = gridStore.cellAt(0, 0).value.formatForDisplay().toDouble()
            assertTrue(kotlin.math.abs(row0Len - 4.2) < 1e-3, "Unexpected row 0 len: $row0Len")
            val suppCol = gridStore.state.value.visibleColumns[1]
            val row0Supp = gridStore.cellAt(0, 1).value.formatForDisplay()
            assertEquals("Vitamin C", row0Supp)

            // Scroll down to tile 2 (rows 32..47) -> confirms lazy DataSetRR windowing
            gridStore.onViewportChanged(GridViewport(32, 47, 0, 2))
            assertTrue(gridStore.cellAt(32, 0).isLoaded)
            val row32Supp = gridStore.cellAt(32, 1).value.formatForDisplay()
            val suppLabels = suppCol.levelsByValue.values.map { it.label }.toSet()
            assertTrue(
                row32Supp != row0Supp && (row32Supp in suppLabels || row32Supp == "OJ"),
                "Unexpected row 32 supp '$row32Supp' (levels=$suppLabels)",
            )

            // Insert active server filter (`len > 20`), matching client/server protocol:
            // 1) INSERT blank filter column -> 2) MODIFY assigned column with formula -> 3) SET filtersVisible=false
            val insertResp = comsClient.sendDataSetRR(
                instId,
                DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = true,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                index = 0,
                                action = DataSetSchema.ColumnSchema.Action.INSERT,
                                columnType = ColumnType.FILTER,
                                dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                                measureType = DataSetSchema.MeasureType.NOMINAL,
                                active = true,
                            ),
                        ),
                    ),
                ),
            )
            val insertedFilter = insertResp.schema?.columns?.firstOrNull { it.columnType == ColumnType.FILTER }
                ?: error("Server did not return inserted filter column: ${insertResp.schema}")

            comsClient.sendDataSetRR(
                instId,
                DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(
                        filtersVisible = true,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = insertedFilter.id,
                                name = insertedFilter.name,
                                index = 0,
                                action = DataSetSchema.ColumnSchema.Action.MODIFY,
                                columnType = ColumnType.FILTER,
                                dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
                                measureType = DataSetSchema.MeasureType.NOMINAL,
                                formula = "len > 20",
                                active = true,
                            ),
                        ),
                    ),
                ),
            )

            comsClient.sendDataSetRR(
                instId,
                DataSetRR(
                    op = GetSet.SET,
                    incSchema = true,
                    schema = DataSetSchema(filtersVisible = false),
                ),
            )

            // Wait/reload schema + initial ex-filtered window via DataSetGridStore
            gridStore.reloadSchemaAndResetTiles()
            val exFilteredCount = gridStore.state.value.rowCountExFiltered
            assertTrue(exFilteredCount in 1 until 60, "Expected filtered count < 60, got $exFilteredCount")
            assertEquals(exFilteredCount, gridStore.state.value.totalRows)

            gridStore.onViewportChanged(GridViewport(0, exFilteredCount - 1, 0, 2))
            val mappedRowNums = (0 until exFilteredCount).map { gridStore.rowMetaAt(it).datasetRowNum }
            assertEquals(mappedRowNums.sorted(), mappedRowNums)
            assertTrue(mappedRowNums.zipWithNext().any { (a, b) -> b != a + 1 }, "Expected non-contiguous rowNums under filter")
            assertTrue((0 until exFilteredCount).any { gridStore.hasFilterGapBefore(it) })

            val firstDisplayedLen = gridStore.cellAt(0, 0).value.formatForDisplay().toDouble()
            assertTrue(firstDisplayedLen > 20.0, "Expected len > 20.0 on filtered row 0, got $firstDisplayedLen")
            println("[LIVE-OK] JM-301: Tooth Growth 60 -> $exFilteredCount ex-filtered rows (rowNums=${mappedRowNums.take(8)}...)")

            // JM-302 Live Verification: edit filtered view row, check changesCount/changesPosition, UNDO/REDO, paste TSV & clear
            val baseChangesCount = gridStore.state.value.changesCount
            val baseChangesPos = gridStore.state.value.changesPosition
            assertTrue(baseChangesCount > 0 && baseChangesPos > 0)

            // 1) Edit a filtered-view factor cell ('dose' has value labels like "medium" -> edit to "high")
            // Note: server forbids modifying filter-dependent column 'len' while filtersVisible=false; 'dose' & 'supp' are editable!
            val originalDoseRow0 = gridStore.cellAt(0, 2).value.formatForDisplay()
            val targetDoseLabel = if (originalDoseRow0 == "high") "low" else "high"
            val editDoseRes = gridStore.editCell(0, 2, targetDoseLabel)
            assertTrue(editDoseRes.isSuccess, "Edit dose failed: ${editDoseRes.exceptionOrNull()}")
            assertEquals(targetDoseLabel, gridStore.cellAt(0, 2).value.formatForDisplay())
            assertEquals(baseChangesCount + 1, gridStore.state.value.changesCount)
            assertEquals(baseChangesPos + 1, gridStore.state.value.changesPosition)
            assertTrue(gridStore.state.value.canUndo)
            assertFalse(gridStore.state.value.canRedo)

            // 2) Edit an editable numeric/auto column (index 4 in visibleColumns) and paste multi-row TSV under active filter
            val numColIdx = (gridStore.state.value.visibleColumns.indexOfFirst { it.name.startsWith("Var ") })
                .takeIf { it >= 0 } ?: error("Expected blank/numeric variable column in ${gridStore.state.value.visibleColumns.map { it.name }}")
            val editNumRes = gridStore.editCell(0, numColIdx, "1.5")
            assertTrue(editNumRes.isSuccess, "Edit numeric col failed: ${editNumRes.exceptionOrNull()}")
            assertEquals(1.5, gridStore.cellAt(0, numColIdx).value.formatForDisplay().toDouble(), 1e-4)
            assertEquals(baseChangesCount + 2, gridStore.state.value.changesCount)
            assertEquals(baseChangesPos + 2, gridStore.state.value.changesPosition)

            // 3) Paste multi-row TSV into the numeric column under active ex_filtered ordering, copy, then UNDO & REDO
            assertTrue(
                gridStore.pasteClipboardText(
                    org.jamovi.mobile.shared.datagrid.GridSelectionRange(0, numColIdx),
                    "9.25\n8.75\n",
                ).isSuccess,
            )
            val copiedTsv = gridStore.copySelectionAsTsv(org.jamovi.mobile.shared.datagrid.GridSelectionRange(0, numColIdx, 1, numColIdx))
            assertEquals(listOf(9.25, 8.75), copiedTsv.lines().map { it.toDouble() })
            assertEquals(baseChangesCount + 3, gridStore.state.value.changesCount)
            assertEquals(baseChangesPos + 3, gridStore.state.value.changesPosition)

            // 4) Clear range on numeric cells -> advances history cleanly
            assertTrue(gridStore.clearRange(org.jamovi.mobile.shared.datagrid.GridSelectionRange(0, numColIdx, 1, numColIdx)).isSuccess)
            assertEquals("", gridStore.cellAt(0, numColIdx).value.formatForDisplay())
            assertEquals(baseChangesCount + 4, gridStore.state.value.changesCount)
            assertEquals(baseChangesPos + 4, gridStore.state.value.changesPosition)

            // 5) Undo clear -> Undo paste -> Undo numeric edit -> Undo dose edit -> verify restored values & exact changesPosition
            assertTrue(gridStore.undo().isSuccess)
            assertEquals(baseChangesPos + 3, gridStore.state.value.changesPosition)
            assertEquals(9.25, gridStore.cellAt(0, numColIdx).value.formatForDisplay().toDouble(), 1e-4)

            assertTrue(gridStore.undo().isSuccess)
            assertEquals(baseChangesPos + 2, gridStore.state.value.changesPosition)
            assertEquals(1.5, gridStore.cellAt(0, numColIdx).value.formatForDisplay().toDouble(), 1e-4)

            assertTrue(gridStore.undo().isSuccess)
            assertEquals(baseChangesPos + 1, gridStore.state.value.changesPosition)

            assertTrue(gridStore.undo().isSuccess)
            assertEquals(baseChangesPos, gridStore.state.value.changesPosition)
            assertEquals(originalDoseRow0, gridStore.cellAt(0, 2).value.formatForDisplay())

            // 6) Redo once -> re-applies dose label identically to desktop jamovi
            assertTrue(gridStore.redo().isSuccess)
            assertEquals(baseChangesPos + 1, gridStore.state.value.changesPosition)
            assertEquals(targetDoseLabel, gridStore.cellAt(0, 2).value.formatForDisplay())
            println(
                "[LIVE-OK] JM-302: Filtered view cell edit ($originalDoseRow0 -> $targetDoseLabel), TSV paste/copy, clear, UNDO/REDO verified " +
                    "(changesCount=${gridStore.state.value.changesCount}, changesPosition=${gridStore.state.value.changesPosition})",
            )
        } finally {
            gridStore.close()
            comsClient.close()
            httpClient.close()
        }
    }
}
