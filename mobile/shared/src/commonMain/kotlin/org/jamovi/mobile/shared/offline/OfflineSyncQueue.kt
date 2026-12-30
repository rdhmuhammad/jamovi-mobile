package org.jamovi.mobile.shared.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jamovi.mobile.shared.files.SessionCacheStore

@Serializable
sealed interface OfflineEditOp {
    val queuedAtEpochMs: Long

    @Serializable
    @SerialName("set_cells")
    data class SetCells(
        val minRow: Int,
        val maxRow: Int,
        val minCol: Int,
        val maxCol: Int,
        val rawText: String,
        override val queuedAtEpochMs: Long = 0L,
    ) : OfflineEditOp

    @Serializable
    @SerialName("clear_range")
    data class ClearRange(
        val minRow: Int,
        val maxRow: Int,
        val minCol: Int,
        val maxCol: Int,
        override val queuedAtEpochMs: Long = 0L,
    ) : OfflineEditOp

    @Serializable
    @SerialName("paste_tsv")
    data class PasteTsv(
        val minRow: Int,
        val maxRow: Int,
        val minCol: Int,
        val maxCol: Int,
        val clipboardText: String,
        override val queuedAtEpochMs: Long = 0L,
    ) : OfflineEditOp
}

data class OfflineSyncBannerState(
    val isOffline: Boolean = false,
    val viewingCachedSnapshot: Boolean = false,
    val cachedSnapshotInstanceId: String? = null,
    val cachedSnapshotTitle: String = "",
    val queuedEdits: List<OfflineEditOp> = emptyList(),
    val isReplayingQueue: Boolean = false,
    val lastSyncMessage: String? = null,
) {
    val pendingEditCount: Int get() = queuedEdits.size
    val shouldShowBanner: Boolean
        get() = isOffline || viewingCachedSnapshot || queuedEdits.isNotEmpty() || isReplayingQueue || lastSyncMessage != null
}

/**
 * Persists and manages offline cell edits (`OfflineEditOp`) per document snapshot (`JM-501`)
 * and replays them against the server `DataSetGridStore` once HTTPS/WSS connectivity returns.
 */
class OfflineSyncQueueManager(
    private val cacheStore: SessionCacheStore?,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "opType"
    }
    private val lock = Mutex()
    private var activeSnapshotKey: String = "default"

    private val _state = MutableStateFlow(OfflineSyncBannerState())
    val state: StateFlow<OfflineSyncBannerState> = _state.asStateFlow()

    suspend fun bindSnapshot(
        snapshotKey: String,
        title: String,
        viewingCached: Boolean,
        isOffline: Boolean,
    ) {
        val normalizedKey = snapshotKey.ifBlank { "default" }
        val loaded = loadPersistedQueue(normalizedKey)
        lock.withLock {
            activeSnapshotKey = normalizedKey
            _state.value = OfflineSyncBannerState(
                isOffline = isOffline,
                viewingCachedSnapshot = viewingCached,
                cachedSnapshotInstanceId = snapshotKey.takeIf { it.isNotBlank() },
                cachedSnapshotTitle = title,
                queuedEdits = loaded,
                isReplayingQueue = false,
                lastSyncMessage = null,
            )
        }
    }

    suspend fun setConnectivity(
        isOffline: Boolean,
        viewingCached: Boolean = _state.value.viewingCachedSnapshot,
        lastMessage: String? = _state.value.lastSyncMessage,
    ) {
        lock.withLock {
            _state.value = _state.value.copy(
                isOffline = isOffline,
                viewingCachedSnapshot = viewingCached,
                lastSyncMessage = lastMessage,
            )
        }
    }

    suspend fun enqueue(op: OfflineEditOp): List<OfflineEditOp> {
        return lock.withLock {
            val updated = _state.value.queuedEdits + op
            persistQueueLocked(updated)
            _state.value = _state.value.copy(
                queuedEdits = updated,
                lastSyncMessage = "Offline: ${updated.size} edit${if (updated.size == 1) "" else "s"} queued / analyses require server connection",
            )
            updated
        }
    }

    suspend fun peekAll(): List<OfflineEditOp> = lock.withLock { _state.value.queuedEdits }

    suspend fun markReplaying(replaying: Boolean, message: String? = null) {
        lock.withLock {
            _state.value = _state.value.copy(
                isReplayingQueue = replaying,
                lastSyncMessage = message ?: _state.value.lastSyncMessage,
            )
        }
    }

    suspend fun removeHead(count: Int = 1): List<OfflineEditOp> {
        return lock.withLock {
            val updated = _state.value.queuedEdits.drop(count.coerceAtLeast(0))
            persistQueueLocked(updated)
            _state.value = _state.value.copy(queuedEdits = updated)
            updated
        }
    }

    suspend fun clearQueue(syncMessage: String? = null) {
        lock.withLock {
            persistQueueLocked(emptyList())
            _state.value = _state.value.copy(
                queuedEdits = emptyList(),
                isReplayingQueue = false,
                lastSyncMessage = syncMessage,
            )
        }
    }

    private suspend fun loadPersistedQueue(snapshotKey: String): List<OfflineEditOp> {
        val raw = cacheStore?.loadOfflineEditQueueJson(snapshotKey) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<OfflineEditOp>>(raw) }.getOrDefault(emptyList())
    }

    private suspend fun persistQueueLocked(ops: List<OfflineEditOp>) {
        val raw = if (ops.isEmpty()) "[]" else json.encodeToString(ops)
        cacheStore?.saveOfflineEditQueueJson(activeSnapshotKey, raw)
    }
}
