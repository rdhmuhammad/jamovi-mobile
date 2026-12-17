package org.jamovi.mobile.shared.live

import jamovi.coms.AnalysisOption
import jamovi.coms.AnalysisOptions
import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.DataSetRR
import jamovi.coms.GetSet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jamovi.mobile.shared.coms.ConnectionState
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.JamoviSessionManager
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.coms.SessionRecoveryConfig
import org.jamovi.mobile.shared.files.DocumentCoordinator
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.PickedDocument
import org.jamovi.mobile.shared.files.defaultPlatformCacheRoot
import org.jamovi.mobile.shared.files.platformFileSystem
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Live end-to-end integration test against the hardened Docker Compose Caddy HTTPS/WSS + Jamovi engine.
 * Activated when `JAMOVI_LIVE_URL` is exported in the environment.
 */
class Phase2LiveServerIntegrationTest {

    @Test
    fun verifyPhase2EndToEndAgainstLiveDockerGateway() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")
        val savPath = System.getenv("JAMOVI_LIVE_SAV_PATH")

        val caPem = File(caCertPath).readText()
        val fs = platformFileSystem()
        val cacheDir = defaultPlatformCacheRoot("jamovi-mobile-live-test")
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir)

        val config = JamoviServerConfig(
            baseUrl = baseUrl,
            bearerTokenProvider = { jwt },
            acceptLanguage = "id",
            requestTimeoutMs = 60_000L,
        )
        val httpClient = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(caPem)),
        )
        val comsClient = JamoviComsClient(KtorComsWebSocketConnector(httpClient.httpClient, config))
        val sessionManager = JamoviSessionManager(
            httpClient = httpClient,
            comsClient = comsClient,
            cacheStore = cacheStore,
            config = SessionRecoveryConfig(
                verifyTimeoutMs = 5_000L,
                reconnectDelaysMs = listOf(0L, 200L, 400L),
            ),
        )
        val coordinator = DocumentCoordinator(httpClient, sessionManager, cacheStore)

        try {
            // 1. JM-201 AC2: /version, /config.js, modules (jmv, scatr/plots), and i18n JSON decode
            assertEquals("28.21.0.0", httpClient.fetchVersion())
            assertTrue(httpClient.fetchConfigRoots().isNotEmpty())

            val jmv = httpClient.fetchModuleDescriptor(JamoviHttpClient.MODULE_JMV)
            assertEquals("jmv", jmv.name)
            assertTrue(jmv.analyses.any { it.name == "descriptives" })
            cacheStore.saveModuleDescriptor("jmv", jmv)

            val scatr = httpClient.fetchModuleDescriptor(JamoviHttpClient.MODULE_PLOTS)
            assertEquals("scatr", scatr.name)
            assertTrue(scatr.analyses.isNotEmpty())
            cacheStore.saveModuleDescriptor(JamoviHttpClient.MODULE_PLOTS, scatr)

            val manifest = httpClient.fetchAppI18nManifest()
            assertTrue(manifest.available.isNotEmpty())
            val appI18n = httpClient.fetchAppI18n("id")
            assertEquals("id", appI18n.code)
            assertTrue(appI18n.messages.isNotEmpty())
            cacheStore.saveI18nCatalog("app_id", appI18n)

            val jmvI18n = httpClient.fetchModuleI18n("jmv", "id")
            assertEquals("id", jmvI18n.code)
            println("[LIVE-OK] JM-201 AC2: jmv (${jmv.analyses.size} analyses), scatr (${scatr.analyses.size} analyses), i18n decoded & cached")

            // 2. JM-201 AC1 + JM-202 AC1: Upload CSV -> receive OK instanceId -> WSS InstanceRequest, InfoRequest, DataSetRR GET
            val csvBytes = "grp,score\nA,10\nA,20\nB,30\nB,40\n".encodeToByteArray()
            val importedCsv = coordinator.importDocument(PickedDocument("live_scores.csv", csvBytes, "text/csv"))
            val csvId = importedCsv.instanceId
            assertTrue(importedCsv.info.hasDataSet)

            val dsReply = comsClient.sendDataSetRR(
                csvId,
                DataSetRR(op = GetSet.GET, incData = true, incSchema = true),
            )
            val colNames = dsReply.schema?.columns?.map { it.name }.orEmpty()
            assertTrue("grp" in colNames && "score" in colNames, "Unexpected columns: $colNames")
            println("[LIVE-OK] JM-201 AC1 & JM-202 AC1: CSV uploaded -> instance=$csvId, columns=$colNames")

            // 3. JM-202 AC2: Run concurrent R jmv::descriptives analyses over wss:// without dropping frames
            val seenFrames = mutableListOf<AnalysisResponse>()
            val completedIds = mutableSetOf<Int>()
            val bothDone = CompletableDeferred<Unit>()
            val subscribed = CompletableDeferred<Unit>()
            val collectorJob = launch {
                comsClient.analysisResponses
                    .onSubscription { subscribed.complete(Unit) }
                    .collect { resp ->
                        seenFrames += resp
                        if (resp.status == AnalysisStatus.ANALYSIS_COMPLETE &&
                            (resp.analysisId == 100 || resp.analysisId == 102)
                        ) {
                            completedIds += resp.analysisId
                            if (completedIds.size == 2 && !bothDone.isCompleted) {
                                bothDone.complete(Unit)
                            }
                        } else if (resp.status == AnalysisStatus.ANALYSIS_ERROR && !bothDone.isCompleted) {
                            bothDone.completeExceptionally(
                                IllegalStateException("Analysis ${resp.analysisId} errored: ${resp.error?.message}"),
                            )
                        }
                    }
            }
            subscribed.await()

            fun buildDescriptives(analysisId: Int) = AnalysisRequest(
                instanceId = csvId,
                analysisId = analysisId,
                name = "descriptives",
                ns = "jmv",
                perform = AnalysisRequest.Perform.RUN,
                revision = 1,
                enabled = true,
                options = AnalysisOptions(
                    hasNames = true,
                    names = listOf("vars"),
                    options = listOf(
                        AnalysisOption(
                            c = AnalysisOptions(
                                hasNames = false,
                                options = listOf(AnalysisOption(s = "score")),
                            ),
                        ),
                    ),
                ),
            )

            listOf(
                async { comsClient.sendAnalysisRequest(csvId, buildDescriptives(100)) },
                async { comsClient.sendAnalysisRequest(csvId, buildDescriptives(102)) },
            ).awaitAll()

            withTimeout(60_000L) {
                bothDone.await()
            }
            collectorJob.cancel()

            val final100 = seenFrames.last { it.analysisId == 100 && it.status == AnalysisStatus.ANALYSIS_COMPLETE }
            val tableEl = final100.results?.group?.elements?.firstOrNull { it.table != null }?.table
                ?: error("Expected ResultsTable in AnalysisResponse 100")
            val cellNumbers = tableEl.columns.flatMap { col ->
                col.cells.mapNotNull { c ->
                    c.d ?: c.i?.toDouble()
                }
            }
            assertTrue(cellNumbers.any { abs(it - 4.0) < 1e-6 }, "Expected N=4 in $cellNumbers")
            assertTrue(cellNumbers.any { abs(it - 25.0) < 1e-6 }, "Expected Mean=25.0 in $cellNumbers")
            assertTrue(cacheStore.loadAnalysisResponses(csvId).size >= 2)
            println("[LIVE-OK] JM-202 AC2: Concurrent analyses 100 & 102 completed (${seenFrames.size} frames, values=$cellNumbers)")

            // 4. JM-204 AC1 + JM-201 AC1 (.omv upload & .sav if provided)
            if (!savPath.isNullOrBlank() && File(savPath).exists()) {
                val savBytes = File(savPath).readBytes()
                val savRes = httpClient.openFile("live_sample.sav", savBytes)
                val savOk = assertIs<OpenResult.Ok>(savRes)
                println("[LIVE-OK] JM-204: Real .sav uploaded over HTTPS -> instance=${savOk.instanceId}")
            }

            val savedWs = coordinator.saveToWorkspace(csvId, "live_phase2_study")
            assertEquals("live_phase2_study.omv", savedWs.filename)

            val exportedOmv = coordinator.exportOmvAndCache(csvId, "live_phase2_export.omv")
            assertTrue(exportedOmv.bytes.size > 100)
            assertEquals(0x50.toByte(), exportedOmv.bytes[0])
            assertEquals(0x4B.toByte(), exportedOmv.bytes[1])

            val omvOpenResult = httpClient.openFile("live_phase2_export.omv", exportedOmv.bytes)
            val omvOpenOk = assertIs<OpenResult.Ok>(omvOpenResult)
            assertTrue(!omvOpenOk.instanceId.isNullOrBlank())
            println("[LIVE-OK] JM-204 & JM-201: Exported ${exportedOmv.bytes.size}B .omv and re-opened -> ${omvOpenOk.instanceId}")

            // 5. JM-203 AC1: Reconnect after forced drop, then auto-rehydrate from cached .omv on server session expiry
            comsClient.abandon("Simulated airplane mode drop")
            assertTrue(sessionManager.onForegroundResumed(), "Expected live WSS reconnect on csvId=$csvId")
            val reconnectedState = assertIs<ConnectionState.Connected>(sessionManager.connectionState.value)
            assertEquals(csvId, reconnectedState.instanceId)

            // Now simulate waking up after container restart / TTL expiry against an expired server instance ID:
            val expiredManager = JamoviSessionManager(
                httpClient = httpClient,
                comsClient = JamoviComsClient(KtorComsWebSocketConnector(httpClient.httpClient, config)),
                cacheStore = cacheStore,
                config = SessionRecoveryConfig(
                    verifyTimeoutMs = 5_000L,
                    reconnectDelaysMs = listOf(0L, 100L),
                ),
            )
            try {
                val expiredId = "expired-instance-999"
                cacheStore.linkSnapshotToNewInstance(csvId, expiredId)
                // Attach fails against live Caddy/Tornado (404 / No such instance), yet cached .omv is bound to expiredId;
                // invoking onNetworkAvailable exercises real live server expiry -> .omv cache rehydration!
                runCatching { expiredManager.attachInstance(expiredId, title = "live_phase2_export") }
                assertTrue(expiredManager.onNetworkAvailable(), "Expected live cache rehydration on expiredId=$expiredId")
                val rehydrated = assertIs<ConnectionState.Connected>(expiredManager.connectionState.value)
                assertTrue(rehydrated.restoredFromCache)
                assertNotEquals(expiredId, rehydrated.instanceId)

                val restoredComs = JamoviComsClient(KtorComsWebSocketConnector(httpClient.httpClient, config))
                restoredComs.connect(rehydrated.instanceId)
                val restoredData = restoredComs.sendDataSetRR(
                    rehydrated.instanceId,
                    DataSetRR(op = GetSet.GET, incData = false, incSchema = true),
                )
                assertTrue(restoredData.schema?.columns?.any { it.name == "score" } == true)
                restoredComs.disconnect()
                restoredComs.close()
                println("[LIVE-OK] JM-203 AC1: Recovered live WSS drop & rehydrated expired session -> ${rehydrated.instanceId}")
            } finally {
                expiredManager.close()
            }
        } finally {
            sessionManager.close()
            comsClient.close()
            httpClient.close()
            fs.deleteRecursively(cacheDir)
        }
    }
}
