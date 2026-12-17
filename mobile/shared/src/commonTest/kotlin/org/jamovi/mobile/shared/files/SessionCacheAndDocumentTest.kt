package org.jamovi.mobile.shared.files

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ComsMessage
import jamovi.coms.InfoResponse
import jamovi.coms.InstanceResponse
import jamovi.coms.ResultsCell
import jamovi.coms.ResultsColumn
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsGroup
import jamovi.coms.ResultsTable
import jamovi.coms.Status
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.coms.ComsWebSocketConnector
import org.jamovi.mobile.shared.coms.FakeComsWebSocketSession
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.JamoviSessionManager
import org.jamovi.mobile.shared.net.I18nCatalog
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.ModuleDescriptor
import org.jamovi.mobile.shared.net.configureJamoviClient
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionCacheAndDocumentTest {

    @Test
    fun fileBackedCachePersistsOmvSnapshotsAnalysesModulesAndI18n() = runTest {
        val fs = platformFileSystem()
        val dir = defaultPlatformCacheRoot("jamovi-mobile-tests") / "cache-roundtrip"
        fs.deleteRecursively(dir)

        val store = FileBackedSessionCacheStore(fs, dir) { 123456L }
        val omvBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x11, 0x22)
        store.saveOmvSnapshot(
            CachedSessionMetadata(
                instanceId = "inst-cache-1",
                fileName = "trial.omv",
                title = "Trial",
                workspacePath = "{{Workspace}}/trial.omv",
            ),
            omvBytes,
        )

        val response = AnalysisResponse(
            instanceId = "inst-cache-1",
            analysisId = 7,
            name = "descriptives",
            ns = "jmv",
            status = AnalysisStatus.ANALYSIS_COMPLETE,
            results = ResultsElement(
                group = ResultsGroup(
                    elements = listOf(
                        ResultsElement(
                            table = ResultsTable(
                                columns = listOf(
                                    ResultsColumn(
                                        name = "n",
                                        cells = listOf(ResultsCell(i = 50)),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        store.saveAnalysisResponse("inst-cache-1", response)

        store.saveModuleDescriptor(
            "scatr",
            ModuleDescriptor(name = "scatr", title = "Scatterplots", version = "1.4.0"),
        )
        store.saveI18nCatalog(
            "jmv_id",
            I18nCatalog(code = "id", messages = mapOf("Mean" to listOf("Rerata"))),
        )

        // Re-instantiate store from same directory to verify disk persistence
        val reloaded = FileBackedSessionCacheStore(fs, dir) { 123457L }
        val snap = reloaded.loadLatestSnapshot()
        assertNotNull(snap)
        assertEquals("trial.omv", snap.metadata.fileName)
        assertEquals(listOf(7), snap.metadata.analysisIds)
        assertContentEquals(omvBytes, snap.omvBytes)

        val cachedAnalyses = reloaded.loadAnalysisResponses("inst-cache-1")
        assertEquals(1, cachedAnalyses.size)
        assertEquals(50, cachedAnalyses.single().results?.group?.elements?.single()?.table?.columns?.single()?.cells?.single()?.i)
        assertEquals("Scatterplots", reloaded.loadModuleDescriptor("scatr")?.title)
        assertEquals("Rerata", reloaded.loadI18nCatalog("jmv_id")?.translate("Mean"))

        reloaded.clearAll()
        assertNull(reloaded.loadLatestSnapshot())
    }

    @Test
    fun documentCoordinatorImportsSavSavesWorkspaceAndExportsOmvBytes() = runTest {
        val fs = platformFileSystem()
        val dir = defaultPlatformCacheRoot("jamovi-mobile-tests") / "doc-coord"
        fs.deleteRecursively(dir)
        val cacheStore = FileBackedSessionCacheStore(fs, dir) { 999L }

        val exportedOmvPayload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x7F, 0x01)
        val savPayload = "$#SAV2-MOCK".encodeToByteArray()

        val mockEngine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/open" -> respond(
                    content = """{"status":"OK","instanceId":"inst-sav-1"}""" + "\n",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
                )
                "/inst-sav-1/save" -> {
                    respond(
                        content = """{"status":"OK","path":"{{Temp}}/tmp-export-1","filename":"survey_clean.omv","title":"survey_clean","saveFormat":"jamovi","download":true}""" + "\n",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
                    )
                }
                "/inst-sav-1/dl/tmp-export-1" -> respond(
                    content = exportedOmvPayload,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString()),
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val config = JamoviServerConfig("https://jamovi.example.org", { "jwt" })
        val httpClient = JamoviHttpClient(config, HttpClient(mockEngine) { configureJamoviClient(config) })
        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    when (msg.payloadType) {
                        JamoviComsClient.PAYLOAD_INSTANCE_REQUEST -> session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InstanceResponse",
                                payload = InstanceResponse.ADAPTER.encode(InstanceResponse(instanceId)).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                        JamoviComsClient.PAYLOAD_INFO_REQUEST -> session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InfoResponse",
                                payload = InfoResponse.ADAPTER.encode(InfoResponse(hasDataSet = true, title = "survey")).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )
        val sessionManager = JamoviSessionManager(
            httpClient = httpClient,
            comsClient = comsClient,
            cacheStore = cacheStore,
            delayFn = {},
            parentContext = backgroundScope.coroutineContext,
        )

        val coordinator = DocumentCoordinator(httpClient, sessionManager, cacheStore)

        assertFailsWith<IllegalArgumentException> {
            coordinator.importDocument(PickedDocument("notes.txt", byteArrayOf(1, 2, 3)))
        }

        val imported = coordinator.importDocument(
            PickedDocument("survey.sav", savPayload, "application/x-spss-sav"),
        )
        assertEquals("inst-sav-1", imported.instanceId)
        assertEquals("survey", imported.title)

        val exported = coordinator.exportOmvAndCache("inst-sav-1", "survey_clean")
        assertEquals("survey_clean.omv", exported.fileName)
        assertContentEquals(exportedOmvPayload, exported.bytes)
        assertTrue(exported.saveResult.download)

        val cached = cacheStore.loadSnapshotForInstance("inst-sav-1")
        assertNotNull(cached)
        assertContentEquals(exportedOmvPayload, cached.omvBytes)

        sessionManager.close()
        comsClient.close()
        httpClient.close()
        fs.deleteRecursively(dir)
    }
}
