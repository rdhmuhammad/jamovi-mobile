package org.jamovi.mobile.shared.coms

import jamovi.coms.AnalysisOption
import jamovi.coms.AnalysisOptions
import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.Error
import jamovi.coms.GetSet
import jamovi.coms.InfoResponse
import jamovi.coms.InstanceResponse
import jamovi.coms.ResultsCell
import jamovi.coms.ResultsColumn
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsGroup
import jamovi.coms.ResultsTable
import jamovi.coms.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class FakeComsWebSocketSession(
    val instanceId: String,
    val onOutgoing: suspend (FakeComsWebSocketSession, ComsMessage) -> Unit = { _, _ -> },
) : ComsWebSocketSession {

    val incomingFrames = Channel<ByteArray>(Channel.UNLIMITED)
    val sentMessages = mutableListOf<ComsMessage>()
    var closeInfo = ComsCloseInfo(code = 1000, reason = "Closed")
    var abandonCalled = false
    var closedCleanly = false

    suspend fun pushMessage(message: ComsMessage) {
        incomingFrames.send(JamoviWireCodec.encodeComsMessage(message))
    }

    fun simulateDrop(code: Short? = 1006, reason: String? = "Connection lost", cause: Throwable? = null) {
        closeInfo = ComsCloseInfo(code = code, reason = reason, cause = cause)
        incomingFrames.close()
    }

    override suspend fun sendBinary(bytes: ByteArray) {
        val msg = JamoviWireCodec.decodeComsMessage(bytes)
        sentMessages += msg
        onOutgoing(this, msg)
    }

    override suspend fun receiveBinaryOrNull(): ByteArray? =
        incomingFrames.receiveCatching().getOrNull()

    override suspend fun closeCleanly(reason: String) {
        closedCleanly = true
        closeInfo = ComsCloseInfo(code = 1000, reason = reason)
        incomingFrames.close()
    }

    override fun forceAbandon(reason: String) {
        abandonCalled = true
        closeInfo = ComsCloseInfo(code = 1006, reason = reason)
        incomingFrames.close()
    }

    override suspend fun awaitCloseInfo(): ComsCloseInfo = closeInfo
}

class JamoviComsClientTest {

    @Test
    fun correlatesOutOfOrderTransactionIdsAcrossInstanceInfoAndDataSetRR() = runTest {
        lateinit var activeSession: FakeComsWebSocketSession
        val deferredOutbound = mutableMapOf<Int, ComsMessage>()

        val client = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                activeSession = FakeComsWebSocketSession(instanceId) { session, msg ->
                    deferredOutbound[msg.id] = msg
                    if (deferredOutbound.size == 3) {
                        // Reply in reverse order: 3 (DataSetRR), 2 (InfoRequest), 1 (InstanceRequest)
                        val m3 = deferredOutbound.getValue(3)
                        session.pushMessage(
                            ComsMessage(
                                id = m3.id,
                                instanceId = instanceId,
                                payloadType = "DataSetRR",
                                payload = JamoviWireCodec.encodeDataSetRR(
                                    DataSetRR(op = GetSet.GET, incData = true, changesCount = 7),
                                ).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                        val m2 = deferredOutbound.getValue(2)
                        session.pushMessage(
                            ComsMessage(
                                id = m2.id,
                                instanceId = instanceId,
                                payloadType = "InfoResponse",
                                payload = InfoResponse.ADAPTER.encode(
                                    InfoResponse(hasDataSet = true, title = "iris.csv", changesCount = 7),
                                ).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                        val m1 = deferredOutbound.getValue(1)
                        session.pushMessage(
                            ComsMessage(
                                id = m1.id,
                                instanceId = instanceId,
                                payloadType = "InstanceResponse",
                                payload = InstanceResponse.ADAPTER.encode(
                                    InstanceResponse(instanceId = instanceId),
                                ).toByteString(),
                                status = Status.COMPLETE,
                            ),
                        )
                    }
                }
                activeSession
            },
            parentContext = backgroundScope.coroutineContext,
        )

        client.connect("inst-42")
        val d1 = async { client.requestInstance("inst-42") }
        val d2 = async { client.requestInfo("inst-42") }
        val d3 = async {
            client.sendDataSetRR("inst-42", DataSetRR(op = GetSet.GET, incData = true, incSchema = true))
        }

        val instResp = d1.await()
        val infoResp = d2.await()
        val dataResp = d3.await()

        assertEquals("inst-42", instResp.instanceId)
        assertTrue(infoResp.hasDataSet)
        assertEquals("iris.csv", infoResp.title)
        assertEquals(7, dataResp.changesCount)
        assertEquals(listOf(1, 2, 3), activeSession.sentMessages.map { it.id })

        client.disconnect()
    }

    @Test
    fun streamsConcurrentAnalysisUpdatesWithoutDroppingFrames() = runTest {
        lateinit var activeSession: FakeComsWebSocketSession
        val client = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                activeSession = FakeComsWebSocketSession(instanceId) { session, msg ->
                    if (msg.payloadType == JamoviComsClient.PAYLOAD_ANALYSIS_REQUEST) {
                        val req = JamoviWireCodec.decodeAnalysisRequest(msg.payload.toByteArray())
                        // Send one IN_PROGRESS update on msg.id, then COMPLETE ack
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "AnalysisResponse",
                                status = Status.IN_PROGRESS,
                                progress = 1,
                                progressTotal = 2,
                            ),
                        )
                        session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                payloadType = "AnalysisResponse",
                                status = Status.COMPLETE,
                            ),
                        )
                        // Stream 40 rapid ANALYSIS_IN_PROGRESS + 1 ANALYSIS_COMPLETE frames on broadcast channel (id=0)
                        for (step in 1..40) {
                            session.pushMessage(
                                ComsMessage(
                                    id = 0,
                                    instanceId = instanceId,
                                    payloadType = "AnalysisResponse",
                                    payload = JamoviWireCodec.encodeAnalysisResponse(
                                        AnalysisResponse(
                                            instanceId = instanceId,
                                            analysisId = req.analysisId,
                                            name = req.name,
                                            ns = req.ns,
                                            status = AnalysisStatus.ANALYSIS_RUNNING,
                                        ),
                                    ).toByteString(),
                                ),
                            )
                        }
                        session.pushMessage(
                            ComsMessage(
                                id = 0,
                                instanceId = instanceId,
                                payloadType = "AnalysisResponse",
                                payload = JamoviWireCodec.encodeAnalysisResponse(
                                    AnalysisResponse(
                                        instanceId = instanceId,
                                        analysisId = req.analysisId,
                                        name = req.name,
                                        ns = req.ns,
                                        status = AnalysisStatus.ANALYSIS_COMPLETE,
                                        results = ResultsElement(
                                            group = ResultsGroup(
                                                elements = listOf(
                                                    ResultsElement(
                                                        table = ResultsTable(
                                                            columns = listOf(
                                                                ResultsColumn(
                                                                    name = "mean",
                                                                    cells = listOf(ResultsCell(d = 25.0)),
                                                                ),
                                                            ),
                                                        ),
                                                    ),
                                                ),
                                            ),
                                        ),
                                    ),
                                ).toByteString(),
                            ),
                        )
                    }
                }
                activeSession
            },
            parentContext = backgroundScope.coroutineContext,
        )

        client.connect("inst-stream")
        val collectedResponses = mutableListOf<AnalysisResponse>()
        val collectStarted = CompletableDeferred<Unit>()
        val collectorJob = launch {
            client.analysisResponses
                .onSubscription { collectStarted.complete(Unit) }
                .take(82)
                .toList(collectedResponses)
        }
        collectStarted.await()

        val progressEvents = mutableListOf<ComsProgress>()
        val reqA = AnalysisRequest(
            instanceId = "inst-stream",
            analysisId = 10,
            name = "descriptives",
            ns = "jmv",
            perform = AnalysisRequest.Perform.RUN,
            options = AnalysisOptions(options = listOf(AnalysisOption(s = "A"))),
        )
        val reqB = AnalysisRequest(
            instanceId = "inst-stream",
            analysisId = 11,
            name = "ttestIS",
            ns = "jmv",
            perform = AnalysisRequest.Perform.RUN,
        )

        listOf(
            async { client.sendAnalysisRequest("inst-stream", reqA, onProgress = { progressEvents += it }) },
            async { client.sendAnalysisRequest("inst-stream", reqB, onProgress = { progressEvents += it }) },
        ).awaitAll()

        collectorJob.join()

        assertEquals(82, collectedResponses.size)
        val byId10 = collectedResponses.filter { it.analysisId == 10 }
        val byId11 = collectedResponses.filter { it.analysisId == 11 }
        assertEquals(41, byId10.size)
        assertEquals(41, byId11.size)
        assertEquals(AnalysisStatus.ANALYSIS_COMPLETE, byId10.last().status)
        assertEquals(25.0, byId10.last().results?.group?.elements?.single()?.table?.columns?.single()?.cells?.single()?.d)
        assertEquals(AnalysisStatus.ANALYSIS_COMPLETE, byId11.last().status)
        assertEquals(2, progressEvents.size)

        client.disconnect()
    }

    @Test
    fun mapsNoSuchInstanceErrorsAndUncleanDisconnects() = runTest {
        lateinit var activeSession: FakeComsWebSocketSession
        val client = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                activeSession = FakeComsWebSocketSession(instanceId) { session, msg ->
                    when (msg.id) {
                        1 -> session.pushMessage(
                            ComsMessage(
                                id = msg.id,
                                instanceId = instanceId,
                                status = Status.ERROR,
                                error = Error(message = "No such instance"),
                            ),
                        )
                        2 -> session.simulateDrop(code = 1006, reason = "Socket reset")
                    }
                }
                activeSession
            },
            parentContext = backgroundScope.coroutineContext,
        )

        val disconnects = mutableListOf<ComsDisconnectEvent>()
        val dcReady = CompletableDeferred<Unit>()
        val dcJob = launch {
            client.disconnectEvents
                .onSubscription { dcReady.complete(Unit) }
                .take(1)
                .toList(disconnects)
        }
        dcReady.await()

        client.connect("expired-99")
        assertFailsWith<NoSuchInstanceException> {
            client.requestInfo("expired-99")
        }

        assertFailsWith<ComsDisconnectedException> {
            client.requestInfo("expired-99")
        }
        dcJob.join()
        assertFalse(disconnects.single().isCleanClose)
        assertEquals(1006.toShort(), disconnects.single().closeCode)
    }
}
