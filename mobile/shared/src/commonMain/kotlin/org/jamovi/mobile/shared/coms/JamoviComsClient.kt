package org.jamovi.mobile.shared.coms

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.InfoRequest
import jamovi.coms.InfoResponse
import jamovi.coms.InstanceRequest
import jamovi.coms.InstanceResponse
import jamovi.coms.SettingsRequest
import jamovi.coms.SettingsResponse
import jamovi.coms.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.jamovi.mobile.shared.JamoviWireCodec
import kotlin.coroutines.CoroutineContext

data class ComsProgress(
    val progress: Int,
    val progressTotal: Int,
    val message: ComsMessage,
)

data class ComsDisconnectEvent(
    val instanceId: String,
    val closeCode: Short?,
    val reason: String?,
    val isCleanClose: Boolean,
    val cause: Throwable? = null,
)

data class AnalysisRpcReply(
    val ackMessage: ComsMessage,
    val inlineResponse: AnalysisResponse?,
)

private data class PendingCall(
    val id: Int,
    val instanceId: String,
    val session: ComsWebSocketSession,
    val onProgress: (suspend (ComsProgress) -> Unit)?,
    val deferred: CompletableDeferred<ComsMessage>,
)

/**
 * Bidirectional binary WebSocket client correlating outgoing Jamovi RPCs by monotonic
 * transaction ID while fanning out streamed/broadcast `AnalysisResponse` frames (`JM-202`).
 */
class JamoviComsClient(
    private val connector: ComsWebSocketConnector,
    private val defaultRequestTimeoutMs: Long = 60_000L,
    parentContext: CoroutineContext = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(parentContext + SupervisorJob())
    private val stateMutex = Mutex()
    private val pendingMutex = Mutex()

    private var activeSession: ComsWebSocketSession? = null
    private var activeInstanceId: String? = null
    private var readerJob: Job? = null
    private var nextTransactionId: Int = 1

    private val pendingCalls = LinkedHashMap<Int, PendingCall>()

    private val _broadcasts = MutableSharedFlow<ComsMessage>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val broadcasts: SharedFlow<ComsMessage> = _broadcasts.asSharedFlow()

    private val _analysisResponses = MutableSharedFlow<AnalysisResponse>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val analysisResponses: SharedFlow<AnalysisResponse> = _analysisResponses.asSharedFlow()

    private val _disconnectEvents = MutableSharedFlow<ComsDisconnectEvent>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val disconnectEvents: SharedFlow<ComsDisconnectEvent> = _disconnectEvents.asSharedFlow()

    val isConnected: Boolean
        get() = activeSession != null

    val currentInstanceId: String?
        get() = activeInstanceId

    suspend fun connect(instanceId: String) {
        val session = connector.connect(instanceId)
        val previous = stateMutex.withLock {
            val old = activeSession
            readerJob?.cancel()
            activeSession = session
            activeInstanceId = instanceId
            readerJob = scope.launch {
                runReaderLoop(instanceId, session)
            }
            old
        }
        if (previous != null) {
            previous.forceAbandon("Replaced by new Coms connection")
            failPendingForSession(previous, ComsDisconnectedException("Replaced by new Coms connection"))
        }
    }

    suspend fun disconnect(reason: String = "Client closed") {
        val sessionToClose: ComsWebSocketSession?
        val jobToCancel: Job?
        val instId: String?
        stateMutex.withLock {
            sessionToClose = activeSession
            jobToCancel = readerJob
            instId = activeInstanceId
            activeSession = null
            readerJob = null
        }
        if (sessionToClose != null) {
            failPendingForSession(sessionToClose, ComsDisconnectedException("Disconnected: $reason"))
            sessionToClose.closeCleanly(reason)
        }
        jobToCancel?.cancel()
        if (instId != null && sessionToClose != null) {
            _disconnectEvents.tryEmit(
                ComsDisconnectEvent(
                    instanceId = instId,
                    closeCode = 1000,
                    reason = reason,
                    isCleanClose = true,
                ),
            )
        }
    }

    fun abandon(reason: String = "Connection abandoned") {
        val session = activeSession
        val job = readerJob
        activeSession = null
        readerJob = null
        if (session != null) {
            session.forceAbandon(reason)
            scope.launch {
                failPendingForSession(session, ComsDisconnectedException(reason))
            }
        }
        job?.cancel()
    }

    suspend fun sendRaw(
        instanceId: String,
        payloadType: String,
        payload: ByteArray,
        onProgress: (suspend (ComsProgress) -> Unit)? = null,
        timeoutMs: Long = defaultRequestTimeoutMs,
    ): ComsMessage {
        val session = stateMutex.withLock { activeSession }
            ?: throw ComsDisconnectedException("WebSocket is not connected")

        val deferred = CompletableDeferred<ComsMessage>()
        val txId = pendingMutex.withLock {
            val id = allocateTxIdLocked()
            pendingCalls[id] = PendingCall(
                id = id,
                instanceId = instanceId,
                session = session,
                onProgress = onProgress,
                deferred = deferred,
            )
            id
        }

        val message = JamoviWireCodec.wrapPayload(
            id = txId,
            instanceId = instanceId,
            payloadType = payloadType,
            payloadBytes = payload,
        )

        try {
            session.sendBinary(JamoviWireCodec.encodeComsMessage(message))
        } catch (ce: CancellationException) {
            removePending(txId)
            throw ce
        } catch (t: Throwable) {
            removePending(txId)
            throw ComsDisconnectedException("Failed sending $payloadType ($txId): ${t.message}", t)
        }

        val response = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
        if (response == null) {
            removePending(txId)
            throw ComsTimeoutException("Timed out after ${timeoutMs}ms waiting for $payloadType ($txId)")
        }
        return response
    }

    suspend fun requestInstance(
        instanceId: String = "",
        timeoutMs: Long = 5_000L,
    ): InstanceResponse {
        val reply = sendRaw(
            instanceId = instanceId,
            payloadType = PAYLOAD_INSTANCE_REQUEST,
            payload = InstanceRequest.ADAPTER.encode(InstanceRequest()),
            timeoutMs = timeoutMs,
        )
        return InstanceResponse.ADAPTER.decode(reply.payload)
    }

    suspend fun requestInfo(
        instanceId: String,
        timeoutMs: Long = defaultRequestTimeoutMs,
    ): InfoResponse {
        val reply = sendRaw(
            instanceId = instanceId,
            payloadType = PAYLOAD_INFO_REQUEST,
            payload = InfoRequest.ADAPTER.encode(InfoRequest()),
            timeoutMs = timeoutMs,
        )
        return InfoResponse.ADAPTER.decode(reply.payload)
    }

    suspend fun verifyConnection(
        instanceId: String,
        timeoutMs: Long = 5_000L,
    ): InfoResponse = requestInfo(instanceId = instanceId, timeoutMs = timeoutMs)

    suspend fun requestSettings(
        instanceId: String,
        timeoutMs: Long = defaultRequestTimeoutMs,
    ): SettingsResponse {
        val reply = sendRaw(
            instanceId = instanceId,
            payloadType = PAYLOAD_SETTINGS_REQUEST,
            payload = SettingsRequest.ADAPTER.encode(SettingsRequest()),
            timeoutMs = timeoutMs,
        )
        return SettingsResponse.ADAPTER.decode(reply.payload)
    }

    suspend fun sendDataSetRR(
        instanceId: String,
        request: DataSetRR,
        timeoutMs: Long = defaultRequestTimeoutMs,
    ): DataSetRR {
        val reply = sendRaw(
            instanceId = instanceId,
            payloadType = PAYLOAD_DATASET_RR,
            payload = JamoviWireCodec.encodeDataSetRR(request),
            timeoutMs = timeoutMs,
        )
        return JamoviWireCodec.decodeDataSetRR(reply.payload.toByteArray())
    }

    suspend fun sendAnalysisRequest(
        instanceId: String,
        request: AnalysisRequest,
        onProgress: (suspend (ComsProgress) -> Unit)? = null,
        timeoutMs: Long = defaultRequestTimeoutMs,
    ): AnalysisRpcReply {
        val reply = sendRaw(
            instanceId = instanceId,
            payloadType = PAYLOAD_ANALYSIS_REQUEST,
            payload = JamoviWireCodec.encodeAnalysisRequest(request),
            onProgress = onProgress,
            timeoutMs = timeoutMs,
        )
        val inline = if (reply.payload.size > 0 && isAnalysisResponseType(reply.payloadType)) {
            AnalysisResponse.ADAPTER.decode(reply.payload)
        } else {
            null
        }
        return AnalysisRpcReply(ackMessage = reply, inlineResponse = inline)
    }

    override fun close() {
        abandon("JamoviComsClient closed")
        scope.cancel()
    }

    private suspend fun runReaderLoop(instanceId: String, session: ComsWebSocketSession) {
        var loopError: Throwable? = null
        try {
            while (true) {
                val frameBytes = session.receiveBinaryOrNull() ?: break
                val msg = JamoviWireCodec.decodeComsMessage(frameBytes)
                handleIncomingMessage(instanceId, msg)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            loopError = t
        } finally {
            val closeInfo = runCatching { session.awaitCloseInfo() }
                .getOrElse { ComsCloseInfo(code = null, reason = it.message, cause = it) }
            val wasActive = stateMutex.withLock {
                if (activeSession === session) {
                    activeSession = null
                    readerJob = null
                    true
                } else {
                    false
                }
            }
            if (wasActive) {
                val effectiveCause = loopError ?: closeInfo.cause
                val errMsg = effectiveCause?.message ?: closeInfo.reason ?: "WebSocket closed"
                failPendingForSession(session, ComsDisconnectedException(errMsg, effectiveCause))
                _disconnectEvents.tryEmit(
                    ComsDisconnectEvent(
                        instanceId = instanceId,
                        closeCode = closeInfo.code,
                        reason = closeInfo.reason,
                        isCleanClose = loopError == null && closeInfo.isClean,
                        cause = effectiveCause,
                    ),
                )
            }
        }
    }

    private suspend fun handleIncomingMessage(defaultInstanceId: String, msg: ComsMessage) {
        if (isAnalysisResponseType(msg.payloadType) && msg.payload.size > 0) {
            val analysisResp = AnalysisResponse.ADAPTER.decode(msg.payload)
            _analysisResponses.emit(analysisResp)
        }

        val txId = msg.id
        if (txId <= 0) {
            _broadcasts.emit(msg)
            return
        }

        val pending = pendingMutex.withLock {
            when (msg.status) {
                Status.IN_PROGRESS -> pendingCalls[txId]
                Status.COMPLETE, Status.ERROR -> pendingCalls.remove(txId)
            }
        }

        if (pending == null) {
            _broadcasts.emit(msg)
            return
        }

        when (msg.status) {
            Status.IN_PROGRESS -> {
                pending.onProgress?.invoke(ComsProgress(msg.progress, msg.progressTotal, msg))
            }
            Status.COMPLETE -> {
                pending.deferred.complete(msg)
            }
            Status.ERROR -> {
                val errorText = msg.error?.message ?: "Coms request failed"
                val errorCause = msg.error?.cause ?: ""
                val effectiveInstance = msg.instanceId.ifBlank { pending.instanceId.ifBlank { defaultInstanceId } }
                val exception: ComsException = if (errorText.contains("No such instance", ignoreCase = true)) {
                    NoSuchInstanceException(effectiveInstance, errorText)
                } else {
                    ComsRpcException(errorText, errorCause, msg.id)
                }
                pending.deferred.completeExceptionally(exception)
            }
        }
    }

    private fun allocateTxIdLocked(): Int {
        var candidate = nextTransactionId
        if (candidate <= 0) candidate = 1
        while (pendingCalls.containsKey(candidate)) {
            candidate = if (candidate == Int.MAX_VALUE) 1 else candidate + 1
        }
        nextTransactionId = if (candidate == Int.MAX_VALUE) 1 else candidate + 1
        return candidate
    }

    private suspend fun removePending(txId: Int) {
        pendingMutex.withLock {
            pendingCalls.remove(txId)
        }
    }

    private suspend fun failPendingForSession(targetSession: ComsWebSocketSession, exception: Throwable) {
        val toFail = pendingMutex.withLock {
            val matchingKeys = pendingCalls.values
                .filter { it.session === targetSession }
                .map { it.id }
            matchingKeys.mapNotNull { pendingCalls.remove(it) }
        }
        for (call in toFail) {
            call.deferred.completeExceptionally(exception)
        }
    }

    private fun isAnalysisResponseType(payloadType: String): Boolean =
        payloadType == PAYLOAD_ANALYSIS_RESPONSE || payloadType == "jamovi.coms.$PAYLOAD_ANALYSIS_RESPONSE"

    companion object {
        const val PAYLOAD_INSTANCE_REQUEST = "InstanceRequest"
        const val PAYLOAD_INFO_REQUEST = "InfoRequest"
        const val PAYLOAD_SETTINGS_REQUEST = "SettingsRequest"
        const val PAYLOAD_DATASET_RR = "DataSetRR"
        const val PAYLOAD_ANALYSIS_REQUEST = "AnalysisRequest"
        const val PAYLOAD_ANALYSIS_RESPONSE = "AnalysisResponse"
    }
}
