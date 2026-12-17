package org.jamovi.mobile.shared.coms

import jamovi.coms.AnalysisStatus
import jamovi.coms.InfoResponse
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
import org.jamovi.mobile.shared.files.CachedOmvSnapshot
import org.jamovi.mobile.shared.files.CachedSessionMetadata
import org.jamovi.mobile.shared.files.SessionCacheStore
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.OpenResult
import kotlin.coroutines.CoroutineContext

data class SessionRecoveryConfig(
    val verifyTimeoutMs: Long = 5_000L,
    val reconnectDelaysMs: List<Long> = listOf(0L, 200L, 400L, 800L, 1_600L, 3_200L),
)

sealed interface ConnectionState {
    val statusText: String

    data object Disconnected : ConnectionState {
        override val statusText: String = "Disconnected"
    }

    data class Connecting(val instanceId: String) : ConnectionState {
        override val statusText: String = "Connecting to session $instanceId..."
    }

    data class Connected(
        val instanceId: String,
        val info: InfoResponse? = null,
        val restoredFromCache: Boolean = false,
    ) : ConnectionState {
        override val statusText: String = if (restoredFromCache) {
            "Session restored ($instanceId)"
        } else {
            "Connected ($instanceId)"
        }
    }

    data class Verifying(val instanceId: String) : ConnectionState {
        override val statusText: String = "Verifying connection..."
    }

    data class Reconnecting(
        val instanceId: String,
        val attempt: Int,
        val maxAttempts: Int,
        val nextRetryDelayMs: Long,
        val reason: String,
    ) : ConnectionState {
        override val statusText: String = "Reconnecting ($attempt/$maxAttempts): $reason"
    }

    data class RehydratingFromCache(
        val expiredInstanceId: String,
        val snapshotName: String,
    ) : ConnectionState {
        override val statusText: String = "Session expired — restoring from $snapshotName..."
    }

    data class Failed(
        val instanceId: String?,
        val message: String,
        val isRecoverable: Boolean = true,
    ) : ConnectionState {
        override val statusText: String = "Connection failed: $message"
    }
}

/**
 * Coordinates WebSocket lifecycle recovery, exponential backoff mirroring `client/main/coms.ts`,
 * Android foreground/network verification, and automatic `NoSuchInstanceException` `.omv` rehydration (`JM-203`).
 */
class JamoviSessionManager(
    private val httpClient: JamoviHttpClient,
    private val comsClient: JamoviComsClient,
    private val cacheStore: SessionCacheStore,
    private val config: SessionRecoveryConfig = SessionRecoveryConfig(),
    private val delayFn: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    parentContext: CoroutineContext = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(parentContext + SupervisorJob())
    private val recoveryMutex = Mutex()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _activeInstanceId = MutableStateFlow<String?>(null)
    val activeInstanceId: StateFlow<String?> = _activeInstanceId.asStateFlow()

    private var lastKnownTitle: String = "Untitled"
    private var lastKnownWorkspacePath: String? = null
    private var manualDisconnectInProgress: Boolean = false
    private val disconnectListenerJob: Job
    private val responseCacheListenerJob: Job

    init {
        disconnectListenerJob = scope.launch {
            comsClient.disconnectEvents.collect { event ->
                if (manualDisconnectInProgress || event.isCleanClose) {
                    return@collect
                }
                val tracked = _activeInstanceId.value ?: return@collect
                if (event.instanceId == tracked) {
                    recoveryMutex.withLock {
                        val currentTarget = _activeInstanceId.value ?: return@withLock
                        if (!comsClient.isConnected) {
                            reconnectWithBackoffLocked(
                                instanceId = currentTarget,
                                reason = event.reason ?: "Connection lost (${event.closeCode ?: "unclean"})",
                            )
                        }
                    }
                }
            }
        }

        responseCacheListenerJob = scope.launch {
            comsClient.analysisResponses.collect { response ->
                if (response.status == AnalysisStatus.ANALYSIS_COMPLETE) {
                    val targetId = response.instanceId.ifBlank { _activeInstanceId.value.orEmpty() }
                    if (targetId.isNotBlank()) {
                        runCatching {
                            cacheStore.saveAnalysisResponse(targetId, response)
                        }
                    }
                }
            }
        }
    }

    suspend fun attachInstance(
        instanceId: String,
        title: String = "Untitled",
        workspacePath: String? = null,
    ): InfoResponse = recoveryMutex.withLock {
        manualDisconnectInProgress = false
        _activeInstanceId.value = instanceId
        lastKnownTitle = title
        lastKnownWorkspacePath = workspacePath ?: lastKnownWorkspacePath
        _connectionState.value = ConnectionState.Connecting(instanceId)

        try {
            comsClient.connect(instanceId)
            comsClient.requestInstance(instanceId)
            val info = comsClient.requestInfo(instanceId)
            _connectionState.value = ConnectionState.Connected(instanceId, info, restoredFromCache = false)
            info
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _connectionState.value = ConnectionState.Failed(
                instanceId = instanceId,
                message = t.message ?: "Failed to attach instance $instanceId",
                isRecoverable = t !is NoSuchInstanceException,
            )
            throw t
        }
    }

    /**
     * Verifies connection health when Android resumes from background or regains network connectivity.
     */
    suspend fun onForegroundResumed(): Boolean = verifyOrRecover("App resumed from background")

    suspend fun onNetworkAvailable(): Boolean = verifyOrRecover("Network connectivity restored")

    suspend fun reconnectNow(reason: String = "Manual reconnect"): Boolean = verifyOrRecover(reason)

    private suspend fun verifyOrRecover(reason: String): Boolean = recoveryMutex.withLock {
        val targetId = _activeInstanceId.value ?: return@withLock false
        if (comsClient.isConnected) {
            _connectionState.value = ConnectionState.Verifying(targetId)
            try {
                val info = comsClient.verifyConnection(targetId, timeoutMs = config.verifyTimeoutMs)
                _connectionState.value = ConnectionState.Connected(targetId, info, restoredFromCache = false)
                return@withLock true
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: NoSuchInstanceException) {
                comsClient.abandon("Server reported instance expired during verification")
                return@withLock rehydrateFromCacheOrWorkspaceLocked(targetId)
            } catch (t: Throwable) {
                // Mirror coms.ts verify -> _abandon -> reconnect
                comsClient.abandon("Verification failed: ${t.message}")
                return@withLock reconnectWithBackoffLocked(targetId, t.message ?: reason)
            }
        }
        return@withLock reconnectWithBackoffLocked(targetId, reason)
    }

    suspend fun disconnectSession(reason: String = "Session closed by user") {
        recoveryMutex.withLock {
            manualDisconnectInProgress = true
            _activeInstanceId.value = null
            try {
                comsClient.disconnect(reason)
            } finally {
                manualDisconnectInProgress = false
                _connectionState.value = ConnectionState.Disconnected
            }
        }
    }

    private suspend fun reconnectWithBackoffLocked(instanceId: String, reason: String): Boolean {
        val delays = config.reconnectDelaysMs.ifEmpty { listOf(0L) }
        var lastError: Throwable? = null

        for ((index, delayMs) in delays.withIndex()) {
            _connectionState.value = ConnectionState.Reconnecting(
                instanceId = instanceId,
                attempt = index + 1,
                maxAttempts = delays.size,
                nextRetryDelayMs = delayMs,
                reason = reason,
            )
            if (delayMs > 0L) {
                delayFn(delayMs)
            }
            try {
                comsClient.connect(instanceId)
                comsClient.requestInstance(instanceId)
                val info = comsClient.requestInfo(instanceId)
                _activeInstanceId.value = instanceId
                _connectionState.value = ConnectionState.Connected(
                    instanceId = instanceId,
                    info = info,
                    restoredFromCache = false,
                )
                return true
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: NoSuchInstanceException) {
                comsClient.abandon("Instance $instanceId expired on server")
                return rehydrateFromCacheOrWorkspaceLocked(instanceId)
            } catch (t: Throwable) {
                lastError = t
                comsClient.abandon("Reconnect attempt ${index + 1} failed: ${t.message}")
            }
        }

        _connectionState.value = ConnectionState.Failed(
            instanceId = instanceId,
            message = lastError?.message ?: "Reconnect failed after ${delays.size} attempts",
            isRecoverable = true,
        )
        return false
    }

    private suspend fun rehydrateFromCacheOrWorkspaceLocked(expiredInstanceId: String): Boolean {
        val snapshot: CachedOmvSnapshot? = cacheStore.loadSnapshotForInstance(expiredInstanceId)
            ?: cacheStore.loadLatestSnapshot()

        if (snapshot != null) {
            _connectionState.value = ConnectionState.RehydratingFromCache(
                expiredInstanceId = expiredInstanceId,
                snapshotName = snapshot.metadata.fileName,
            )
            return try {
                when (
                    val opened = httpClient.openFile(
                        fileName = snapshot.metadata.fileName,
                        bytes = snapshot.omvBytes,
                        title = snapshot.metadata.title.ifBlank { lastKnownTitle },
                        isTemp = true,
                    )
                ) {
                    is OpenResult.Ok -> {
                        val newId = opened.instanceId
                            ?: throw IllegalStateException("Server did not return instanceId during cache restore")
                        comsClient.connect(newId)
                        comsClient.requestInstance(newId)
                        val info = comsClient.requestInfo(newId)
                        cacheStore.linkSnapshotToNewInstance(snapshot.metadata.instanceId, newId)
                        _activeInstanceId.value = newId
                        lastKnownTitle = snapshot.metadata.title.ifBlank { lastKnownTitle }
                        _connectionState.value = ConnectionState.Connected(
                            instanceId = newId,
                            info = info,
                            restoredFromCache = true,
                        )
                        true
                    }
                    is OpenResult.Error -> {
                        _connectionState.value = ConnectionState.Failed(
                            instanceId = expiredInstanceId,
                            message = "Failed re-opening cached .omv: ${opened.message}",
                            isRecoverable = true,
                        )
                        false
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _connectionState.value = ConnectionState.Failed(
                    instanceId = expiredInstanceId,
                    message = "Cache rehydration failed: ${t.message}",
                    isRecoverable = true,
                )
                false
            }
        }

        val workspacePath = lastKnownWorkspacePath
        if (!workspacePath.isNullOrBlank()) {
            _connectionState.value = ConnectionState.RehydratingFromCache(
                expiredInstanceId = expiredInstanceId,
                snapshotName = workspacePath,
            )
            return try {
                when (val opened = httpClient.openWorkspacePath(workspacePath, title = lastKnownTitle)) {
                    is OpenResult.Ok -> {
                        val newId = opened.instanceId
                            ?: throw IllegalStateException("Server did not return instanceId on workspace reopen")
                        comsClient.connect(newId)
                        comsClient.requestInstance(newId)
                        val info = comsClient.requestInfo(newId)
                        _activeInstanceId.value = newId
                        _connectionState.value = ConnectionState.Connected(
                            instanceId = newId,
                            info = info,
                            restoredFromCache = true,
                        )
                        true
                    }
                    is OpenResult.Error -> {
                        _connectionState.value = ConnectionState.Failed(
                            instanceId = expiredInstanceId,
                            message = "Workspace reopen failed: ${opened.message}",
                            isRecoverable = true,
                        )
                        false
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _connectionState.value = ConnectionState.Failed(
                    instanceId = expiredInstanceId,
                    message = "Workspace rehydration failed: ${t.message}",
                    isRecoverable = true,
                )
                false
            }
        }

        _connectionState.value = ConnectionState.Failed(
            instanceId = expiredInstanceId,
            message = "Session expired on server and no local saved .omv snapshot is available",
            isRecoverable = false,
        )
        return false
    }

    override fun close() {
        disconnectListenerJob.cancel()
        responseCacheListenerJob.cancel()
        scope.cancel()
    }
}
