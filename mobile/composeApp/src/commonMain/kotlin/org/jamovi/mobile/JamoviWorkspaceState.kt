package org.jamovi.mobile

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jamovi.mobile.shared.coms.ConnectionState
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.JamoviSessionManager
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.datagrid.DataGridSnapshotState
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.files.CachedSessionMetadata
import org.jamovi.mobile.shared.files.DocumentCoordinator
import org.jamovi.mobile.shared.files.ExportedOmvDocument
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.PickedDocument
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig

data class WorkspaceUiState(
    val serverUrl: String = "https://localhost",
    val bearerToken: String = "",
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val activeInstanceId: String? = null,
    val activeTitle: String = "Untitled",
    val cachedMetadata: CachedSessionMetadata? = null,
    val busyMessage: String? = null,
    val lastActionStatus: String? = null,
    val pendingExport: ExportedOmvDocument? = null,
    val gridState: DataGridSnapshotState = DataGridSnapshotState(),
)

class JamoviWorkspaceController(
    initialServerUrl: String = "https://localhost",
    initialToken: String = "",
) : AutoCloseable {

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val cacheStore = FileBackedSessionCacheStore()

    private val _uiState = MutableStateFlow(
        WorkspaceUiState(
            serverUrl = initialServerUrl,
            bearerToken = initialToken,
        ),
    )
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    private var httpClient: JamoviHttpClient? = null
    private var comsClient: JamoviComsClient? = null
    private var sessionManager: JamoviSessionManager? = null
    private var documentCoordinator: DocumentCoordinator? = null
    private var gridStore: DataSetGridStore? = null
    private var connectionObserverJob: Job? = null
    private var gridObserverJob: Job? = null

    val activeGridStore: DataSetGridStore?
        get() = gridStore

    init {
        rebuildStack(initialServerUrl, initialToken)
        scope.launch {
            val cached = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
            _uiState.update { it.copy(cachedMetadata = cached) }
        }
    }

    fun updateServerCredentials(serverUrl: String, bearerToken: String) {
        val cleanUrl = serverUrl.trim()
        val cleanTok = bearerToken.trim()
        if (cleanUrl == _uiState.value.serverUrl && cleanTok == _uiState.value.bearerToken) return
        _uiState.update { it.copy(serverUrl = cleanUrl, bearerToken = cleanTok) }
        rebuildStack(cleanUrl, cleanTok)
    }

    private fun rebuildStack(serverUrl: String, bearerToken: String) {
        connectionObserverJob?.cancel()
        gridObserverJob?.cancel()
        gridStore?.close()
        sessionManager?.close()
        comsClient?.close()
        httpClient?.close()

        val config = JamoviServerConfig(
            baseUrl = serverUrl.ifBlank { "https://localhost" },
            bearerTokenProvider = { _uiState.value.bearerToken.takeIf { it.isNotBlank() } ?: bearerToken.takeIf { it.isNotBlank() } },
        )
        val http = JamoviHttpClient(config, JamoviTlsConfig())
        val coms = JamoviComsClient(KtorComsWebSocketConnector(http.httpClient, config))
        val mgr = JamoviSessionManager(http, coms, cacheStore)
        val docs = DocumentCoordinator(http, mgr, cacheStore)
        val store = DataSetGridStore(coms)

        httpClient = http
        comsClient = coms
        sessionManager = mgr
        documentCoordinator = docs
        gridStore = store

        gridObserverJob = scope.launch {
            store.state.collect { snapshot ->
                _uiState.update { it.copy(gridState = snapshot) }
            }
        }

        connectionObserverJob = scope.launch {
            mgr.connectionState.collect { connState ->
                val inst = mgr.activeInstanceId.value
                _uiState.update {
                    it.copy(
                        connectionState = connState,
                        activeInstanceId = inst,
                    )
                }
                if (connState is ConnectionState.Connected) {
                    val activeStore = gridStore
                    if (activeStore != null && activeStore.state.value.instanceId != connState.instanceId) {
                        runCatching {
                            activeStore.loadInitial(
                                instanceId = connState.instanceId,
                                title = _uiState.value.activeTitle,
                                info = connState.info,
                            )
                        }
                    }
                }
            }
        }
    }

    fun importPickedDocument(document: PickedDocument) {
        val docs = documentCoordinator ?: return
        val store = gridStore
        scope.launch {
            _uiState.update { it.copy(busyMessage = "Opening ${document.fileName}...", lastActionStatus = null) }
            try {
                val imported = docs.importDocument(document)
                store?.loadInitial(
                    instanceId = imported.instanceId,
                    title = imported.title,
                    info = imported.info,
                )
                val cached = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        activeInstanceId = imported.instanceId,
                        activeTitle = imported.title,
                        cachedMetadata = cached,
                        lastActionStatus = "Opened ${imported.sourceFileName} (session ${imported.instanceId})",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        lastActionStatus = "Open failed: ${t.message}",
                    )
                }
            }
        }
    }

    fun saveWorkspaceProject() {
        val docs = documentCoordinator ?: return
        val id = _uiState.value.activeInstanceId ?: return
        val title = _uiState.value.activeTitle
        scope.launch {
            _uiState.update { it.copy(busyMessage = "Saving $title.omv to workspace...", lastActionStatus = null) }
            try {
                val res = docs.saveToWorkspace(id, title, overwrite = true)
                val cached = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        cachedMetadata = cached,
                        lastActionStatus = "Saved workspace project: ${res.filename ?: title}",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        lastActionStatus = "Workspace save failed: ${t.message}",
                    )
                }
            }
        }
    }

    fun prepareOmvExport(onReadyToSaveDocument: (suggestedFileName: String) -> Unit) {
        val docs = documentCoordinator ?: return
        val id = _uiState.value.activeInstanceId ?: return
        val title = _uiState.value.activeTitle
        scope.launch {
            _uiState.update { it.copy(busyMessage = "Packaging $title.omv for export...", lastActionStatus = null) }
            try {
                val exported = docs.exportOmvAndCache(id, title)
                val cached = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        cachedMetadata = cached,
                        pendingExport = exported,
                        lastActionStatus = "Ready to export ${exported.fileName} (${exported.bytes.size} bytes)",
                    )
                }
                onReadyToSaveDocument(exported.fileName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        lastActionStatus = "Export preparation failed: ${t.message}",
                    )
                }
            }
        }
    }

    fun consumePendingExport(): ExportedOmvDocument? {
        val current = _uiState.value.pendingExport
        _uiState.update { it.copy(pendingExport = null) }
        return current
    }

    fun reportStatus(message: String) {
        _uiState.update { it.copy(busyMessage = null, lastActionStatus = message) }
    }

    fun onForegroundResumed() {
        val mgr = sessionManager ?: return
        scope.launch {
            mgr.onForegroundResumed()
        }
    }

    fun onNetworkAvailable() {
        val mgr = sessionManager ?: return
        scope.launch {
            mgr.onNetworkAvailable()
        }
    }

    fun reconnectNow() {
        val mgr = sessionManager ?: return
        scope.launch {
            mgr.reconnectNow()
        }
    }

    override fun close() {
        connectionObserverJob?.cancel()
        gridObserverJob?.cancel()
        gridStore?.close()
        sessionManager?.close()
        comsClient?.close()
        httpClient?.close()
        scope.cancel()
    }
}
