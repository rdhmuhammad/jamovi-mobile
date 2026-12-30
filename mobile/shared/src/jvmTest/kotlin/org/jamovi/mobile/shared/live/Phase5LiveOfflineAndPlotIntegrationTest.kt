package org.jamovi.mobile.shared.live

import jamovi.coms.AnalysisStatus
import jamovi.coms.ResultsElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.OptionValue
import org.jamovi.mobile.shared.analysis.generated.JmvDescriptivesSpec
import org.jamovi.mobile.shared.analysis.generated.ScatrScatSpec
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.JamoviSessionManager
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.files.DocumentCoordinator
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.defaultPlatformCacheRoot
import org.jamovi.mobile.shared.files.platformFileSystem
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import org.jamovi.mobile.shared.offline.OfflineSyncQueueManager
import org.jamovi.mobile.shared.offline.OmvArchiveReader
import org.jamovi.mobile.shared.results.PlotAssetFormat
import org.jamovi.mobile.shared.results.PlotAssetState
import org.jamovi.mobile.shared.results.ResultsResourceRepository
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * End-to-end live Docker HTTPS/WSS verification for:
 * - `JM-404`: Running `scatr::scat` with R plot rendering, fetching PNG plot resources over
 *   authenticated HTTPS `/results/{instanceId}/{analysisId}/res/...`, verifying PNG magic header &
 *   persistent disk caching for offline viewing.
 * - `JM-501`: Exporting a real `.omv` ZIP snapshot via `DocumentCoordinator`, disconnecting from
 *   the server, parsing `metadata.json`/`xdata.json`/`data.bin`/`analysis`/`resources/` 100%
 *   offline via `OmvArchiveReader`, queuing offline cell edits via `OfflineSyncQueueManager`,
 *   reconnecting to the live server session, and replaying queued edits onto the server `DataSet`.
 */
class Phase5LiveOfflineAndPlotIntegrationTest {

    @Test
    fun verifiesJm404PlotFetchAndJm501OfflineOmvAndReconnectReplayOnLiveServer() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")
        val savPath = System.getenv("JAMOVI_LIVE_SAV_PATH") ?: error("JAMOVI_LIVE_SAV_PATH required")

        val fs = platformFileSystem()
        val cacheDir = defaultPlatformCacheRoot("jamovi-mobile-live-tests") / "jm501-e2e"
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { System.currentTimeMillis() }

        val config = JamoviServerConfig(
            baseUrl = baseUrl,
            bearerTokenProvider = { jwt },
            acceptLanguage = "en",
            requestTimeoutMs = 60_000L,
        )
        val http = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(File(caCertPath).readText())),
        )
        val coms = JamoviComsClient(KtorComsWebSocketConnector(http.httpClient, config))
        val sessionManager = JamoviSessionManager(http, coms, cacheStore)
        val coordinator = DocumentCoordinator(http, sessionManager, cacheStore)
        val queueManager = OfflineSyncQueueManager(cacheStore)
        val gridStore = DataSetGridStore(coms, tileRows = 16, tileCols = 8, prefetchTiles = 0)
            .apply { setOfflineQueueManager(queueManager) }
        val analysisStore = AnalysisSessionStore(coms)
        var isOffline = false
        val resourceRepo = ResultsResourceRepository(
            httpClientProvider = { if (isOffline) null else http },
            cacheStore = cacheStore,
            offlineModeProvider = { isOffline },
        )

        try {
            val opened = http.openFile("Tooth Growth.sav", File(savPath).readBytes())
            val instId = assertIs<OpenResult.Ok>(opened).instanceId!!
            coms.connect(instId)
            coms.requestInstance(instId)
            val info = coms.requestInfo(instId)

            gridStore.loadInitial(instId, "Tooth Growth", info, GridViewport(0, 15, 0, 7))
            analysisStore.loadInitial(instId, info, gridStore.state.value.dataAndDerivedColumns)
            val cols = gridStore.state.value.dataAndDerivedColumns

            // JM-404: Run `scatr::scat` to generate a real server-rendered PNG plot
            val created = analysisStore.createAnalysis(
                spec = ScatrScatSpec.spec,
                datasetColumns = cols,
                initialOverrides = mapOf(
                    "x" to OptionValue.StringVal("dose"),
                    "y" to OptionValue.StringVal("len"),
                    "group" to OptionValue.StringVal("supp"),
                ),
            ).getOrThrow()

            val completed = withTimeout(60_000L) {
                while (true) {
                    val item = analysisStore.state.value.analyses.firstOrNull { it.analysisId == created.analysisId }
                    if (item?.status == AnalysisStatus.ANALYSIS_COMPLETE && item.results != null) {
                        val plotPaths = collectPlotResourcePaths(item.results!!)
                        if (plotPaths.isNotEmpty()) break
                    }
                    delay(200L)
                }
                analysisStore.state.value.analyses.first { it.analysisId == created.analysisId }
            }

            val plotPaths = collectPlotResourcePaths(completed.results!!)
            assertTrue(plotPaths.isNotEmpty(), "Expected scatr::scat to emit ResultsImage/ResultsSvg resource")
            val primaryPlotPath = plotPaths.first()

            val loadedLivePlot = resourceRepo.loadResource(
                instanceId = instId,
                analysisId = completed.analysisId,
                resourcePath = primaryPlotPath,
            )
            if (loadedLivePlot is PlotAssetState.Unavailable) {
                throw AssertionError("Failed loading plot '$primaryPlotPath' for $instId/${completed.analysisId}: ${loadedLivePlot.reason}")
            }
            val readyLive = assertIs<PlotAssetState.Ready>(loadedLivePlot)
            assertTrue(
                readyLive.format == PlotAssetFormat.PNG || readyLive.format == PlotAssetFormat.SVG,
                "Unexpected plot format: ${readyLive.format}",
            )
            assertTrue(readyLive.bytes.size > 512, "Expected non-trivial rendered plot bytes, got ${readyLive.bytes.size}")
            if (readyLive.format == PlotAssetFormat.PNG) {
                assertEquals(0x89.toByte(), readyLive.bytes[0])
                assertEquals(0x50.toByte(), readyLive.bytes[1])
                assertEquals(0x4E.toByte(), readyLive.bytes[2])
                assertEquals(0x47.toByte(), readyLive.bytes[3])
            }
            println("[LIVE-OK] JM-404: Fetched ${readyLive.format} plot '$primaryPlotPath' (${readyLive.bytes.size} bytes) over HTTPS")

            // JM-501: Export real .omv snapshot, go offline, parse offline, queue edits, reconnect & replay
            val exported = coordinator.exportOmvAndCache(instId, "Tooth Growth")
            assertTrue(exported.bytes.size > 1024, "Expected exported .omv ZIP bytes")

            val parsedArchive = OmvArchiveReader.parse(exported.bytes, "Tooth Growth")
            assertEquals(60, parsedArchive.rowCount)
            assertTrue(
                parsedArchive.columns.map { it.name }.containsAll(listOf("len", "supp", "dose")),
                "Expected Tooth Growth columns in ${parsedArchive.columns.map { it.name }}",
            )
            assertTrue(parsedArchive.analyses.isNotEmpty(), "Expected serialized analysis in .omv")

            // Switch stores into offline mode and clear live WebSocket state
            isOffline = true
            coms.disconnect()
            val offlineStore = DataSetGridStore(coms, tileRows = 16, tileCols = 8, prefetchTiles = 0)
                .apply { setOfflineQueueManager(queueManager) }
            val offlineAnalyses = AnalysisSessionStore(coms)

            resourceRepo.preloadOmvResources(instId, parsedArchive.resources)
            queueManager.bindSnapshot(instId, parsedArchive.title, viewingCached = true, isOffline = true)
            offlineStore.loadOfflineArchive(instId, parsedArchive, GridViewport(0, 15, 0, 7))
            offlineAnalyses.loadOfflineAnalyses(
                snapshotInstanceId = instId,
                analyses = parsedArchive.analyses,
                datasetColumns = offlineStore.state.value.dataAndDerivedColumns,
            )

            assertEquals("4.20", offlineStore.cellAt(0, 0).value.formatForDisplay())
            assertEquals("Vitamin C", offlineStore.cellAt(0, 1).value.formatForDisplay())
            assertTrue(offlineAnalyses.createAnalysis(JmvDescriptivesSpec.spec).isFailure)

            // Plot loads purely from persistent cache offline
            val offlinePlot = assertIs<PlotAssetState.Ready>(
                resourceRepo.loadResource(instId, completed.analysisId, primaryPlotPath),
            )
            assertTrue(offlinePlot.fromCache)

            // Perform offline edit on row 0 col 0 ('len' 4.2 -> 99.5) and verify queued op
            assertTrue(offlineStore.editCell(0, 0, "99.5").isSuccess)
            assertEquals("99.50", offlineStore.cellAt(0, 0).value.formatForDisplay())
            assertEquals(1, queueManager.peekAll().size)

            // Reconnect live and replay queued edits onto the real server DataSet
            isOffline = false
            coms.connect(instId)
            coms.requestInstance(instId)
            val reconnectedInfo = coms.requestInfo(instId)
            gridStore.loadInitial(instId, "Tooth Growth", reconnectedInfo, GridViewport(0, 15, 0, 7))
            analysisStore.setOfflineMode(false)

            val replayedCount = gridStore.replayOfflineEdits(queueManager.peekAll(), queueManager).getOrThrow()
            assertEquals(1, replayedCount)
            assertEquals(0, queueManager.peekAll().size)

            gridStore.reloadSchemaAndResetTiles()
            val serverCellText = gridStore.cellAt(0, 0).value.formatForDisplay()
            assertEquals(99.5, serverCellText.toDouble(), 1e-6)
            println("[LIVE-OK] JM-501: Offline .omv open, queued edit replay, and server sync verified (cell='$serverCellText')")

            offlineAnalyses.close()
            offlineStore.close()
        } finally {
            analysisStore.close()
            gridStore.close()
            sessionManager.close()
            coms.close()
            http.close()
            fs.deleteRecursively(cacheDir)
        }
    }

    private fun collectPlotResourcePaths(element: ResultsElement): List<String> {
        val out = mutableListOf<String>()
        element.image?.path?.takeIf { it.isNotBlank() }?.let { out += it }
        element.svg?.path?.takeIf { it.isNotBlank() }?.let { out += it }
        element.group?.elements?.forEach { out += collectPlotResourcePaths(it) }
        element.array?.header_?.let { out += collectPlotResourcePaths(it) }
        element.array?.elements?.forEach { out += collectPlotResourcePaths(it) }
        return out
    }
}
