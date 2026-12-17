package org.jamovi.mobile.shared.coms

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ComsMessage
import jamovi.coms.Error
import jamovi.coms.InfoResponse
import jamovi.coms.InstanceResponse
import jamovi.coms.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.files.CachedSessionMetadata
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.defaultPlatformCacheRoot
import org.jamovi.mobile.shared.files.platformFileSystem
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.configureJamoviClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JamoviSessionManagerTest {

    private fun testTempDir(name: String) =
        defaultPlatformCacheRoot("jamovi-mobile-tests") / name

    @Test
    fun foregroundResumeAbandonsStaleSocketAndReconnectsWithBackoff() = runTest {
        val cacheDir = testTempDir("mgr-backoff")
        val fs = platformFileSystem()
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { 1000L }

        val config = JamoviServerConfig("https://jamovi.example.org", { "jwt" })
        val httpClient = JamoviHttpClient(
            config,
            HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }) { configureJamoviClient(config) },
        )

        var connectAttempt = 0
        var activeSession: FakeComsWebSocketSession? = null
        val recordedDelays = mutableListOf<Long>()

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                connectAttempt++
                when (connectAttempt) {
                    1 -> FakeComsWebSocketSession(instanceId) { session, msg ->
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
                            JamoviComsClient.PAYLOAD_INFO_REQUEST -> {
                                // Respond only on initial attach (id == 2); hang on verifyConnection (id == 3)!
                                if (msg.id == 2) {
                                    session.pushMessage(
                                        ComsMessage(
                                            id = msg.id,
                                            instanceId = instanceId,
                                            payloadType = "InfoResponse",
                                            payload = InfoResponse.ADAPTER.encode(InfoResponse(hasDataSet = true, title = "iris")).toByteString(),
                                            status = Status.COMPLETE,
                                        ),
                                    )
                                }
                            }
                        }
                    }.also { activeSession = it }
                    2 -> throw ComsDisconnectedException("Airplane mode active")
                    else -> FakeComsWebSocketSession(instanceId) { session, msg ->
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
                                    payload = InfoResponse.ADAPTER.encode(InfoResponse(hasDataSet = true, title = "iris")).toByteString(),
                                    status = Status.COMPLETE,
                                ),
                            )
                        }
                    }.also { activeSession = it }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val manager = JamoviSessionManager(
            httpClient = httpClient,
            comsClient = comsClient,
            cacheStore = cacheStore,
            config = SessionRecoveryConfig(
                verifyTimeoutMs = 50L,
                reconnectDelaysMs = listOf(0L, 25L, 50L),
            ),
            delayFn = { ms -> recordedDelays += ms },
            parentContext = backgroundScope.coroutineContext,
        )

        val attachedInfo = manager.attachInstance("inst-1", title = "iris")
        assertEquals("iris", attachedInfo.title)
        val firstSession = activeSession!!

        // Simulate Android app resuming after 60s Doze while half-open socket drops heartbeat
        val resumed = manager.onForegroundResumed()
        assertTrue(resumed)
        assertTrue(firstSession.abandonCalled)
        assertEquals(3, connectAttempt)
        assertEquals(listOf(25L), recordedDelays)
        val state = assertIs<ConnectionState.Connected>(manager.connectionState.value)
        assertEquals("inst-1", state.instanceId)
        assertFalse(state.restoredFromCache)

        manager.disconnectSession()
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)

        manager.close()
        comsClient.close()
        httpClient.close()
        fs.deleteRecursively(cacheDir)
    }

    @Test
    fun noSuchInstanceRehydratesFromLatestCachedOmvSnapshot() = runTest {
        val cacheDir = testTempDir("mgr-rehydrate")
        val fs = platformFileSystem()
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { 2000L }
        val omvPayload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x42, 0x43)

        cacheStore.saveOmvSnapshot(
            CachedSessionMetadata(
                instanceId = "inst-old",
                fileName = "study.omv",
                title = "Study",
            ),
            omvPayload,
        )

        var reopenedFromBytes = byteArrayOf()
        val config = JamoviServerConfig("https://jamovi.example.org", { "jwt" })
        val mockEngine = MockEngine { request ->
            assertEquals("/open", request.url.encodedPath)
            reopenedFromBytes = omvPayload
            respond(
                content = """{"status":"OK","instanceId":"inst-new"}""" + "\n",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
            )
        }
        val httpClient = JamoviHttpClient(config, HttpClient(mockEngine) { configureJamoviClient(config) })

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (instanceId == "inst-old" && msg.id == 3) {
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                status = Status.ERROR,
                                error = Error(message = "No such instance"),
                            ),
                        )
                    } else if (msg.payloadType == JamoviComsClient.PAYLOAD_INSTANCE_REQUEST) {
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InstanceResponse",
                                payload = InstanceResponse.ADAPTER.encode(InstanceResponse(instanceId)).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    } else if (msg.payloadType == JamoviComsClient.PAYLOAD_INFO_REQUEST) {
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InfoResponse",
                                payload = InfoResponse.ADAPTER.encode(InfoResponse(hasDataSet = true, title = "Study")).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val manager = JamoviSessionManager(
            httpClient = httpClient,
            comsClient = comsClient,
            cacheStore = cacheStore,
            delayFn = {},
            parentContext = backgroundScope.coroutineContext,
        )

        manager.attachInstance("inst-old", title = "Study")

        val seenStates = mutableListOf<ConnectionState>()
        val stateReady = CompletableDeferred<Unit>()
        val observerJob = launch {
            manager.connectionState
                .onSubscription { stateReady.complete(Unit) }
                .take(4)
                .toList(seenStates)
        }
        stateReady.await()

        val recovered = manager.onNetworkAvailable()
        assertTrue(recovered)
        observerJob.join()

        val connected = assertIs<ConnectionState.Connected>(manager.connectionState.value)
        assertEquals("inst-new", connected.instanceId)
        assertTrue(connected.restoredFromCache)
        assertEquals("inst-new", manager.activeInstanceId.value)
        assertTrue(reopenedFromBytes.contentEquals(omvPayload))
        assertTrue(seenStates.any { it is ConnectionState.RehydratingFromCache })
        assertEquals("inst-new", cacheStore.loadLatestSnapshot()?.metadata?.instanceId)

        manager.close()
        comsClient.close()
        httpClient.close()
        fs.deleteRecursively(cacheDir)
    }

    @Test
    fun uncleanDisconnect1006TriggersAutomaticRecoveryWithoutManualCall() = runTest {
        val cacheDir = testTempDir("mgr-autorec")
        val fs = platformFileSystem()
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { 3000L }

        val config = JamoviServerConfig("https://jamovi.example.org", { "jwt" })
        val httpClient = JamoviHttpClient(
            config,
            HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }) { configureJamoviClient(config) },
        )

        var connNum = 0
        lateinit var firstSession: FakeComsWebSocketSession
        val reconnected = CompletableDeferred<String>()

        val comsClient = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                connNum++
                FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_INSTANCE_REQUEST) {
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InstanceResponse",
                                payload = InstanceResponse.ADAPTER.encode(InstanceResponse(instanceId)).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    } else if (msg.payloadType == JamoviComsClient.PAYLOAD_INFO_REQUEST) {
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "InfoResponse",
                                payload = InfoResponse.ADAPTER.encode(InfoResponse(hasDataSet = true, title = "auto")).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                        if (connNum == 2) {
                            reconnected.complete(instanceId)
                        }
                    }
                }.also { if (connNum == 1) firstSession = it }
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val manager = JamoviSessionManager(
            httpClient = httpClient,
            comsClient = comsClient,
            cacheStore = cacheStore,
            config = SessionRecoveryConfig(reconnectDelaysMs = listOf(0L, 10L)),
            delayFn = {},
            parentContext = backgroundScope.coroutineContext,
        )

        manager.attachInstance("inst-auto", title = "auto")
        // Simulate abrupt 1006 disconnect from network drop
        firstSession.simulateDrop(code = 1006, reason = "EOF")

        val restoredId = reconnected.await()
        assertEquals("inst-auto", restoredId)

        manager.close()
        comsClient.close()
        httpClient.close()
        fs.deleteRecursively(cacheDir)
    }
}
