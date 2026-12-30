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
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.AnalysisWorkspaceSnapshot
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
import org.jamovi.mobile.shared.offline.OfflineSyncBannerState
import org.jamovi.mobile.shared.offline.OfflineSyncQueueManager
import org.jamovi.mobile.shared.offline.OmvArchiveReader
import org.jamovi.mobile.shared.results.PlotAssetFormat
import org.jamovi.mobile.shared.results.ResultsResourceRepository

data class PendingBinaryExport(
    val fileName: String,
    val bytes: ByteArray,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PendingBinaryExport &&
                fileName == other.fileName &&
                mimeType == other.mimeType &&
                bytes.contentEquals(other.bytes)
            )

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

data class WorkspaceUiState(
    val serverUrl: String = "https://localhost",
    val bearerToken: String = "",
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val activeInstanceId: String? = null,
    val activeTitle: String = "Untitled",
    val cachedMetadata: CachedSessionMetadata? = null,
    val cachedSnapshots: List<CachedSessionMetadata> = emptyList(),
    val offlineBanner: OfflineSyncBannerState = OfflineSyncBannerState(),
    val busyMessage: String? = null,
    val lastActionStatus: String? = null,
    val pendingExport: ExportedOmvDocument? = null,
    val pendingBinaryExport: PendingBinaryExport? = null,
    val gridState: DataGridSnapshotState = DataGridSnapshotState(),
    val analysisState: AnalysisWorkspaceSnapshot = AnalysisWorkspaceSnapshot(),
)

class JamoviWorkspaceController(
    initialServerUrl: String = "https://localhost",
    initialToken: String = "",
) : AutoCloseable {

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val cacheStore = FileBackedSessionCacheStore()
    private val offlineQueueManager = OfflineSyncQueueManager(cacheStore)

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
    private var analysisStore: AnalysisSessionStore? = null
    private var resourceRepo: ResultsResourceRepository? = null
    private var connectionObserverJob: Job? = null
    private var gridObserverJob: Job? = null
    private var analysisObserverJob: Job? = null
    private var offlineObserverJob: Job? = null

    val activeGridStore: DataSetGridStore?
        get() = gridStore

    val activeAnalysisStore: AnalysisSessionStore?
        get() = analysisStore

    val activeResourceRepository: ResultsResourceRepository?
        get() = resourceRepo

    init {
        rebuildStack(initialServerUrl, initialToken)
        refreshCachedSnapshots()
    }

    fun refreshCachedSnapshots() {
        scope.launch {
            val latest = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
            val list = runCatching { cacheStore.listAllSnapshots() }.getOrDefault(emptyList())
            _uiState.update { it.copy(cachedMetadata = latest, cachedSnapshots = list) }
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
        analysisObserverJob?.cancel()
        offlineObserverJob?.cancel()
        analysisStore?.close()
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
        val store = DataSetGridStore(coms).apply {
            setOfflineQueueManager(offlineQueueManager)
        }
        val analyses = AnalysisSessionStore(coms)
        val repo = ResultsResourceRepository(
            httpClientProvider = { httpClient },
            cacheStore = cacheStore,
            offlineModeProvider = {
                offlineQueueManager.state.value.isOffline || offlineQueueManager.state.value.viewingCachedSnapshot
            },
        )

        httpClient = http
        comsClient = coms
        sessionManager = mgr
        documentCoordinator = docs
        gridStore = store
        analysisStore = analyses
        resourceRepo = repo

        gridObserverJob = scope.launch {
            store.state.collect { snapshot ->
                _uiState.update { it.copy(gridState = snapshot) }
            }
        }

        analysisObserverJob = scope.launch {
            analyses.state.collect { snapshot ->
                _uiState.update { it.copy(analysisState = snapshot) }
            }
        }

        offlineObserverJob = scope.launch {
            offlineQueueManager.state.collect { banner ->
                _uiState.update { it.copy(offlineBanner = banner) }
            }
        }

        connectionObserverJob = scope.launch {
            mgr.connectionState.collect { connState ->
                val inst = mgr.activeInstanceId.value
                _uiState.update {
                    it.copy(
                        connectionState = connState,
                        activeInstanceId = inst ?: it.activeInstanceId,
                    )
                }
                when (connState) {
                    is ConnectionState.Connected -> {
                        val activeStore = gridStore
                        val activeAnalyses = analysisStore
                        val pendingOps = offlineQueueManager.peekAll()
                        val wasOfflineOrDifferent = activeStore?.state?.value?.instanceId != connState.instanceId ||
                            _uiState.value.offlineBanner.viewingCachedSnapshot

                        if (activeStore != null && wasOfflineOrDifferent) {
                            runCatching {
                                activeStore.loadInitial(
                                    instanceId = connState.instanceId,
                                    title = _uiState.value.activeTitle,
                                    info = connState.info,
                                )
                            }
                        } else {
                            activeStore?.setOfflineMode(false)
                        }

                        if (activeAnalyses != null && wasOfflineOrDifferent) {
                            runCatching {
                                activeAnalyses.loadInitial(
                                    instanceId = connState.instanceId,
                                    info = connState.info,
                                    datasetColumns = activeStore?.state?.value?.dataAndDerivedColumns.orEmpty(),
                                )
                            }
                            launch {
                                runCatching { coms.requestSettings(connState.instanceId) }
                                    .onSuccess { resp -> activeAnalyses.registerComsModules(resp.modules) }
                            }
                        } else {
                            activeAnalyses?.setOfflineMode(false)
                        }

                        if (pendingOps.isNotEmpty() && activeStore != null) {
                            offlineQueueManager.markReplaying(true, "Replaying ${pendingOps.size} queued offline edits...")
                            val replayRes = activeStore.replayOfflineEdits(pendingOps, offlineQueueManager)
                            if (replayRes.isSuccess) {
                                val count = replayRes.getOrDefault(pendingOps.size)
                                offlineQueueManager.bindSnapshot(
                                    snapshotKey = connState.instanceId,
                                    title = _uiState.value.activeTitle,
                                    viewingCached = false,
                                    isOffline = false,
                                )
                                _uiState.update {
                                    it.copy(lastActionStatus = "Replayed $count queued offline edit(s) on reconnect")
                                }
                            } else {
                                offlineQueueManager.markReplaying(
                                    false,
                                    "Offline edit replay failed: ${replayRes.exceptionOrNull()?.message}",
                                )
                            }
                        } else {
                            offlineQueueManager.bindSnapshot(
                                snapshotKey = connState.instanceId,
                                title = _uiState.value.activeTitle,
                                viewingCached = false,
                                isOffline = false,
                            )
                        }

                        launch {
                            runCatching {
                                docs.exportOmvAndCache(connState.instanceId, _uiState.value.activeTitle)
                                refreshCachedSnapshots()
                            }
                        }
                    }

                    is ConnectionState.Reconnecting,
                    is ConnectionState.Failed,
                    is ConnectionState.Disconnected -> {
                        val isOffline = connState !is ConnectionState.Disconnected ||
                            _uiState.value.offlineBanner.viewingCachedSnapshot
                        offlineQueueManager.setConnectivity(isOffline = isOffline)
                    }

                    is ConnectionState.Connecting,
                    is ConnectionState.Verifying,
                    is ConnectionState.RehydratingFromCache -> {
                        offlineQueueManager.setConnectivity(
                            isOffline = _uiState.value.offlineBanner.viewingCachedSnapshot,
                        )
                    }
                }
            }
        }
    }

    fun importPickedDocument(document: PickedDocument) {
        val docs = documentCoordinator ?: return
        val store = gridStore
        val analyses = analysisStore
        val coms = comsClient
        scope.launch {
            _uiState.update { it.copy(busyMessage = "Opening ${document.fileName}...", lastActionStatus = null) }
            try {
                val imported = docs.importDocument(document)
                offlineQueueManager.bindSnapshot(
                    snapshotKey = imported.instanceId,
                    title = imported.title,
                    viewingCached = false,
                    isOffline = false,
                )
                store?.loadInitial(
                    instanceId = imported.instanceId,
                    title = imported.title,
                    info = imported.info,
                )
                analyses?.loadInitial(
                    instanceId = imported.instanceId,
                    info = imported.info,
                    datasetColumns = store?.state?.value?.dataAndDerivedColumns.orEmpty(),
                )
                if (coms != null && analyses != null) {
                    launch {
                        runCatching { coms.requestSettings(imported.instanceId) }
                            .onSuccess { resp -> analyses.registerComsModules(resp.modules) }
                    }
                }
                val cached = runCatching { cacheStore.loadLatestMetadata() }.getOrNull()
                val allCached = runCatching { cacheStore.listAllSnapshots() }.getOrDefault(_uiState.value.cachedSnapshots)
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        activeInstanceId = imported.instanceId,
                        activeTitle = imported.title,
                        cachedMetadata = cached,
                        cachedSnapshots = allCached,
                        lastActionStatus = "Opened ${imported.sourceFileName} (session ${imported.instanceId})",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (document.fileName.lowercase().endsWith(".omv")) {
                    runCatching {
                        val offlineId = "local-${document.fileName.hashCode()}"
                        val archive = OmvArchiveReader.parse(document.bytes, document.fileName.removeSuffix(".omv"))
                        resourceRepo?.preloadOmvResources(offlineId, archive.resources)
                        offlineQueueManager.bindSnapshot(
                            snapshotKey = offlineId,
                            title = archive.title,
                            viewingCached = true,
                            isOffline = true,
                        )
                        store?.loadOfflineArchive(offlineId, archive)
                        analyses?.loadOfflineAnalyses(
                            snapshotInstanceId = offlineId,
                            analyses = archive.analyses,
                            datasetColumns = store?.state?.value?.dataAndDerivedColumns.orEmpty(),
                        )
                        _uiState.update {
                            it.copy(
                                busyMessage = null,
                                activeInstanceId = offlineId,
                                activeTitle = archive.title,
                                lastActionStatus = "Server unreachable — opened ${document.fileName} offline",
                            )
                        }
                    }.onFailure { offlineErr ->
                        _uiState.update {
                            it.copy(
                                busyMessage = null,
                                lastActionStatus = "Open failed: ${t.message}; offline parse failed: ${offlineErr.message}",
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            busyMessage = null,
                            lastActionStatus = "Open failed: ${t.message}",
                        )
                    }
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
                val list = runCatching { cacheStore.listAllSnapshots() }.getOrDefault(_uiState.value.cachedSnapshots)
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        cachedMetadata = cached,
                        cachedSnapshots = list,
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

    fun prepareBinaryExport(
        fileName: String,
        bytes: ByteArray,
        onReadyToSaveDocument: (suggestedFileName: String, mimeType: String) -> Unit,
    ) {
        val fmt = ResultsResourceRepository.detectPlotAssetFormat(fileName, "", bytes)
        val mime = if (fmt == PlotAssetFormat.UNKNOWN) "application/octet-stream" else fmt.mimeType
        _uiState.update {
            it.copy(
                pendingBinaryExport = PendingBinaryExport(
                    fileName = fileName,
                    bytes = bytes,
                    mimeType = mime,
                ),
            )
        }
        onReadyToSaveDocument(fileName, mime)
    }

    fun consumePendingBinaryExport(): PendingBinaryExport? {
        val current = _uiState.value.pendingBinaryExport
        _uiState.update { it.copy(pendingBinaryExport = null) }
        return current
    }

    fun openOfflineSnapshot(instanceId: String) {
        val store = gridStore ?: return
        val analyses = analysisStore ?: return
        val repo = resourceRepo
        scope.launch {
            _uiState.update { it.copy(busyMessage = "Loading cached .omv snapshot...", lastActionStatus = null) }
            try {
                val snapshot = cacheStore.loadSnapshotForInstance(instanceId)
                    ?: throw IllegalStateException("Cached .omv snapshot not found for session $instanceId")
                val archive = OmvArchiveReader.parse(
                    omvBytes = snapshot.omvBytes,
                    fallbackTitle = snapshot.metadata.title,
                )
                repo?.preloadOmvResources(snapshot.metadata.instanceId, archive.resources)
                val cachedResponses = runCatching {
                    cacheStore.loadAnalysisResponses(snapshot.metadata.instanceId)
                }.getOrDefault(emptyList())
                val mergedAnalyses = if (archive.analyses.isNotEmpty()) {
                    archive.analyses
                } else {
                    cachedResponses
                }

                offlineQueueManager.bindSnapshot(
                    snapshotKey = snapshot.metadata.instanceId,
                    title = archive.title,
                    viewingCached = true,
                    isOffline = true,
                )
                store.loadOfflineArchive(
                    snapshotInstanceId = snapshot.metadata.instanceId,
                    archive = archive,
                )
                analyses.loadOfflineAnalyses(
                    snapshotInstanceId = snapshot.metadata.instanceId,
                    analyses = mergedAnalyses,
                    datasetColumns = store.state.value.dataAndDerivedColumns,
                )
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        activeInstanceId = snapshot.metadata.instanceId,
                        activeTitle = archive.title,
                        lastActionStatus = "Opened cached offline snapshot: ${archive.title}",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busyMessage = null,
                        lastActionStatus = "Offline open failed: ${t.message}",
                    )
                }
            }
        }
    }

    fun openLatestOfflineSnapshot() {
        val latest = _uiState.value.cachedSnapshots.firstOrNull()?.instanceId
            ?: _uiState.value.cachedMetadata?.instanceId
        if (latest != null) {
            openOfflineSnapshot(latest)
        } else {
            reportStatus("No cached offline .omv snapshots available yet.")
        }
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
        val docs = documentCoordinator
        val banner = _uiState.value.offlineBanner
        scope.launch {
            if (mgr.activeInstanceId.value != null) {
                mgr.reconnectNow()
                return@launch
            }
            val cachedId = banner.cachedSnapshotInstanceId ?: _uiState.value.activeInstanceId
            if (banner.viewingCachedSnapshot && cachedId != null && docs != null) {
                _uiState.update { it.copy(busyMessage = "Syncing cached snapshot to server...") }
                runCatching {
                    val snap = cacheStore.loadSnapshotForInstance(cachedId)
                        ?: throw IllegalStateException("Cached .omv snapshot missing")
                    val pendingOps = offlineQueueManager.peekAll()
                    val imported = docs.importDocument(
                        PickedDocument(
                            fileName = snap.metadata.fileName.ifBlank { "${snap.metadata.title}.omv" },
                            bytes = snap.omvBytes,
                        ),
                    )
                    val store = gridStore
                    val analyses = analysisStore
                    store?.loadInitial(imported.instanceId, imported.title, imported.info)
                    analyses?.loadInitial(
                        imported.instanceId,
                        imported.info,
                        store?.state?.value?.dataAndDerivedColumns.orEmpty(),
                    )
                    if (pendingOps.isNotEmpty() && store != null) {
                        store.replayOfflineEdits(pendingOps, offlineQueueManager)
                    }
                    offlineQueueManager.bindSnapshot(
                        snapshotKey = imported.instanceId,
                        title = imported.title,
                        viewingCached = false,
                        isOffline = false,
                    )
                    _uiState.update {
                        it.copy(
                            busyMessage = null,
                            activeInstanceId = imported.instanceId,
                            activeTitle = imported.title,
                            lastActionStatus = "Reconnected & synced ${pendingOps.size} queued edit(s)",
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            busyMessage = null,
                            lastActionStatus = "Reconnect failed: ${err.message}",
                        )
                    }
                }
            } else {
                mgr.reconnectNow()
            }
        }
    }

    override fun close() {
        connectionObserverJob?.cancel()
        gridObserverJob?.cancel()
        analysisObserverJob?.cancel()
        offlineObserverJob?.cancel()
        analysisStore?.close()
        gridStore?.close()
        sessionManager?.close()
        comsClient?.close()
        httpClient?.close()
        scope.cancel()
    }
}
