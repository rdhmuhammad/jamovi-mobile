package org.jamovi.mobile.shared.analysis

import jamovi.coms.AnalysisOptions
import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.Error
import jamovi.coms.InfoResponse
import jamovi.coms.Reference
import jamovi.coms.ResultsElement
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
import jamovi.coms.ModuleMeta
import org.jamovi.mobile.shared.analysis.generated.JamoviGeneratedCatalog
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.net.ModuleDescriptor
import kotlin.coroutines.CoroutineContext
import kotlin.math.max

data class ExternalModuleAnalysisSummary(
    val ns: String,
    val name: String,
    val title: String,
    val menuGroup: String = "",
    val hasCompiledYamlSpec: Boolean,
)

/**
 * Guard and fallback inspector for third-party `.jmo` modules with custom JS (`ui/<name>.src.js`)
 * outside the pure-YAML `jmv` / `scatr` catalog (`JM-405`).
 */
object ModuleCompatibilityChecker {

    fun isPureYamlSupported(ns: String, name: String): Boolean =
        JamoviGeneratedCatalog.findAnalysis(ns, name) != null

    fun inspectServerModules(modules: List<ModuleDescriptor>): List<ExternalModuleAnalysisSummary> {
        val out = mutableListOf<ExternalModuleAnalysisSummary>()
        for (mod in modules) {
            val modNs = mod.name.trim()
            if (modNs.isEmpty()) continue
            for (a in mod.analyses) {
                val aNs = a.ns.ifBlank { modNs }
                val aName = a.name.trim()
                if (aName.isEmpty()) continue
                out += ExternalModuleAnalysisSummary(
                    ns = aNs,
                    name = aName,
                    title = a.title.ifBlank { a.menuTitle.ifBlank { aName } },
                    menuGroup = a.menuGroup,
                    hasCompiledYamlSpec = isPureYamlSupported(aNs, aName),
                )
            }
        }
        return out
    }

    fun inspectComsModules(modules: List<ModuleMeta>): List<ExternalModuleAnalysisSummary> {
        val out = mutableListOf<ExternalModuleAnalysisSummary>()
        for (mod in modules) {
            val modNs = mod.name.trim()
            if (modNs.isEmpty()) continue
            for (a in mod.analyses) {
                val aNs = a.ns.ifBlank { modNs }
                val aName = a.name.trim()
                if (aName.isEmpty()) continue
                out += ExternalModuleAnalysisSummary(
                    ns = aNs,
                    name = aName,
                    title = a.title.ifBlank { a.menuTitle.ifBlank { aName } },
                    menuGroup = a.menuGroup,
                    hasCompiledYamlSpec = isPureYamlSupported(aNs, aName),
                )
            }
        }
        return out
    }

    fun buildAnalysisUiFallbackUrl(
        serverBaseUrl: String,
        instanceId: String,
        analysisId: Int,
        ns: String,
        name: String,
    ): String {
        val base = serverBaseUrl.trim().trimEnd('/')
        return "$base/analyses/$ns/$name/analysisui.html?instance=$instanceId&analysisId=$analysisId"
    }
}

data class ActiveAnalysisItem(
    val analysisId: Int,
    val name: String,
    val ns: String,
    val title: String,
    val spec: AnalysisSpec?,
    val options: Map<String, OptionValue>,
    val rawOptionsPb: AnalysisOptions? = null,
    val revision: Int = 1,
    val index: Int = 0,
    val status: AnalysisStatus = AnalysisStatus.ANALYSIS_NONE,
    val results: ResultsElement? = null,
    val references: List<Reference> = emptyList(),
    val error: Error? = null,
    val stacktrace: String = "",
) {
    val isCustomJsFallback: Boolean
        get() = spec == null

    val isRunning: Boolean
        get() = status == AnalysisStatus.ANALYSIS_RUNNING || status == AnalysisStatus.ANALYSIS_RENDERING
}

data class AnalysisWorkspaceSnapshot(
    val instanceId: String = "",
    val analyses: List<ActiveAnalysisItem> = emptyList(),
    val selectedAnalysisId: Int? = null,
    val externalAnalyses: List<ExternalModuleAnalysisSummary> = emptyList(),
    val syntaxMode: Boolean = false,
    val showReferences: Boolean = true,
    val isSubmitting: Boolean = false,
    val lastError: String? = null,
) {
    val selectedAnalysis: ActiveAnalysisItem?
        get() = selectedAnalysisId?.let { id -> analyses.firstOrNull { it.analysisId == id } }
            ?: analyses.lastOrNull()
}

/**
 * Manages active statistical analyses (`INIT`, `RUN`, `DELETE`), option synchronization,
 * streamed `AnalysisResponse` correlation, and custom-JS `.jmo` module fallback (`JM-402`..`JM-405`).
 */
class AnalysisSessionStore(
    private val comsClient: JamoviComsClient,
    parentContext: CoroutineContext = Dispatchers.Default,
) : AutoCloseable {

    private val scope = CoroutineScope(parentContext + SupervisorJob())
    private val lock = Mutex()

    private var currentInstanceId: String = ""
    private var offlineMode: Boolean = false
    private val analysesById = LinkedHashMap<Int, ActiveAnalysisItem>()
    private var selectedAnalysisId: Int? = null
    private var externalAnalyses: List<ExternalModuleAnalysisSummary> = emptyList()
    private var syntaxMode: Boolean = false
    private var showReferences: Boolean = true
    private var nextEvenAnalysisId: Int = 2

    private val _state = MutableStateFlow(AnalysisWorkspaceSnapshot())
    val state: StateFlow<AnalysisWorkspaceSnapshot> = _state.asStateFlow()

    private val responseCollectorJob: Job = scope.launch {
        comsClient.analysisResponses.collect { resp ->
            lock.withLock {
                if (!offlineMode &&
                    currentInstanceId.isNotBlank() &&
                    (resp.instanceId.isBlank() || resp.instanceId == currentInstanceId)
                ) {
                    applyIncomingResponseLocked(resp)
                    emitStateLocked()
                }
            }
        }
    }

    suspend fun loadInitial(
        instanceId: String,
        info: InfoResponse? = null,
        datasetColumns: List<GridColumnMeta> = emptyList(),
    ) {
        lock.withLock {
            offlineMode = false
            currentInstanceId = instanceId
            analysesById.clear()
            selectedAnalysisId = null
            nextEvenAnalysisId = 2

            val initialAnalyses = info?.analyses.orEmpty()
                .filter { !(it.ns == "jmv" && (it.name == "empty" || it.name == "weights")) }
                .sortedBy { if (it.index > 0) it.index else it.analysisId }

            for (resp in initialAnalyses) {
                applyIncomingResponseLocked(resp, datasetColumns = datasetColumns)
            }
            selectedAnalysisId = analysesById.keys.lastOrNull()
            emitStateLocked(lastError = null)
        }
    }

    suspend fun loadOfflineAnalyses(
        snapshotInstanceId: String,
        analyses: List<AnalysisResponse>,
        datasetColumns: List<GridColumnMeta> = emptyList(),
    ) {
        lock.withLock {
            offlineMode = true
            currentInstanceId = snapshotInstanceId
            analysesById.clear()
            selectedAnalysisId = null
            nextEvenAnalysisId = 2

            val filtered = analyses
                .filter { !(it.ns == "jmv" && (it.name == "empty" || it.name == "weights")) }
                .sortedBy { if (it.index > 0) it.index else it.analysisId }

            for (resp in filtered) {
                applyIncomingResponseLocked(resp, datasetColumns = datasetColumns)
            }
            selectedAnalysisId = analysesById.keys.lastOrNull()
            emitStateLocked(isSubmitting = false, lastError = null)
        }
    }

    suspend fun setOfflineMode(enabled: Boolean) {
        lock.withLock {
            offlineMode = enabled
            if (!enabled) {
                emitStateLocked(isSubmitting = false)
            }
        }
    }

    fun registerServerModules(modules: List<ModuleDescriptor>) {
        val summaries = ModuleCompatibilityChecker.inspectServerModules(modules)
            .filter { !it.hasCompiledYamlSpec }
        scope.launch {
            lock.withLock {
                externalAnalyses = summaries
                emitStateLocked()
            }
        }
    }

    fun registerComsModules(modules: List<ModuleMeta>) {
        val summaries = ModuleCompatibilityChecker.inspectComsModules(modules)
            .filter { !it.hasCompiledYamlSpec }
        scope.launch {
            lock.withLock {
                externalAnalyses = summaries
                emitStateLocked()
            }
        }
    }

    fun selectAnalysis(analysisId: Int?) {
        scope.launch {
            lock.withLock {
                selectedAnalysisId = analysisId?.takeIf { it in analysesById }
                emitStateLocked()
            }
        }
    }

    fun setSyntaxMode(enabled: Boolean) {
        scope.launch {
            lock.withLock {
                syntaxMode = enabled
                emitStateLocked()
            }
        }
    }

    fun setShowReferences(enabled: Boolean) {
        scope.launch {
            lock.withLock {
                showReferences = enabled
                emitStateLocked()
            }
        }
    }

    suspend fun createAnalysis(
        spec: AnalysisSpec,
        datasetColumns: List<GridColumnMeta> = emptyList(),
        initialOverrides: Map<String, OptionValue> = emptyMap(),
        perform: AnalysisRequest.Perform = if (initialOverrides.isEmpty()) {
            AnalysisRequest.Perform.INIT
        } else {
            AnalysisRequest.Perform.RUN
        },
    ): Result<ActiveAnalysisItem> {
        val (instId, item, req) = try {
            lock.withLock {
                if (offlineMode) {
                    throw IllegalStateException("Offline: analyses require server connection")
                }
                if (currentInstanceId.isBlank()) {
                    throw IllegalStateException("Open a dataset session before adding an analysis")
                }
                val id = allocateClientAnalysisIdLocked()
                val syncedOpts = AnalysisOptionSynchronizer.initializeOptions(
                    spec = spec,
                    overrides = initialOverrides,
                    datasetColumns = datasetColumns,
                )
                val optsPb = AnalysisOptionsCodec.toPB(syncedOpts)
                val created = ActiveAnalysisItem(
                    analysisId = id,
                    name = spec.name,
                    ns = spec.ns,
                    title = spec.title,
                    spec = spec,
                    options = syncedOpts,
                    rawOptionsPb = optsPb,
                    revision = 1,
                    index = analysesById.size + 1,
                    status = AnalysisStatus.ANALYSIS_RUNNING,
                )
                analysesById[id] = created
                selectedAnalysisId = id
                emitStateLocked(isSubmitting = true, lastError = null)

                val analysisReq = AnalysisRequest(
                    instanceId = currentInstanceId,
                    analysisId = id,
                    name = spec.name,
                    ns = spec.ns,
                    perform = perform,
                    options = optsPb,
                    changed = initialOverrides.keys.toList(),
                    revision = 1,
                    index = created.index,
                    enabled = true,
                )
                Triple(currentInstanceId, created, analysisReq)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock { emitStateLocked(isSubmitting = false, lastError = t.message) }
            return Result.failure(t)
        }

        return try {
            val reply = comsClient.sendAnalysisRequest(instId, req)
            lock.withLock {
                reply.inlineResponse?.let { applyIncomingResponseLocked(it, datasetColumns) }
                val latest = analysesById[item.analysisId] ?: item
                emitStateLocked(isSubmitting = false)
                Result.success(latest)
            }
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSubmitting = false) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSubmitting = false, lastError = "Failed starting ${spec.title}: ${t.message}")
            }
            Result.failure(t)
        }
    }

    /**
     * Safely opens or initializes a third-party / custom-JS `.jmo` analysis without crashing
     * Compose, enabling `JM-405` fallback badge / WebView handling.
     */
    suspend fun openExternalModuleAnalysis(
        ns: String,
        name: String,
        title: String = name,
        sendServerInit: Boolean = false,
    ): Result<ActiveAnalysisItem> {
        val compiled = JamoviGeneratedCatalog.findAnalysis(ns, name)
        if (compiled != null) {
            return createAnalysis(compiled)
        }
        val (instId, item, req) = lock.withLock {
            if (currentInstanceId.isBlank()) {
                return Result.failure(IllegalStateException("Open a dataset session first"))
            }
            val id = allocateClientAnalysisIdLocked()
            val emptyPb = AnalysisOptions(hasNames = true)
            val externalItem = ActiveAnalysisItem(
                analysisId = id,
                name = name,
                ns = ns,
                title = title.ifBlank { "$ns::$name" },
                spec = null,
                options = emptyMap(),
                rawOptionsPb = emptyPb,
                revision = 1,
                index = analysesById.size + 1,
                status = AnalysisStatus.ANALYSIS_INITED,
            )
            analysesById[id] = externalItem
            selectedAnalysisId = id
            emitStateLocked(isSubmitting = sendServerInit, lastError = null)
            val initReq = if (sendServerInit) {
                AnalysisRequest(
                    instanceId = currentInstanceId,
                    analysisId = id,
                    name = name,
                    ns = ns,
                    perform = AnalysisRequest.Perform.INIT,
                    options = emptyPb,
                    revision = 1,
                    index = externalItem.index,
                    enabled = true,
                )
            } else {
                null
            }
            Triple(currentInstanceId, externalItem, initReq)
        }

        if (req != null) {
            runCatching {
                val reply = comsClient.sendAnalysisRequest(instId, req)
                lock.withLock {
                    reply.inlineResponse?.let { applyIncomingResponseLocked(it) }
                    emitStateLocked(isSubmitting = false)
                }
            }.onFailure { err ->
                lock.withLock {
                    emitStateLocked(
                        isSubmitting = false,
                        lastError = "External module $ns::$name fallback notice: ${err.message}",
                    )
                }
            }
        }
        return Result.success(lock.withLock { analysesById[item.analysisId] ?: item })
    }

    suspend fun updateOption(
        analysisId: Int,
        optionName: String,
        value: OptionValue,
        datasetColumns: List<GridColumnMeta> = emptyList(),
        perform: AnalysisRequest.Perform = AnalysisRequest.Perform.RUN,
    ): Result<Unit> = updateOptions(
        analysisId = analysisId,
        updates = mapOf(optionName to value),
        datasetColumns = datasetColumns,
        perform = perform,
    )

    suspend fun updateOptions(
        analysisId: Int,
        updates: Map<String, OptionValue>,
        datasetColumns: List<GridColumnMeta> = emptyList(),
        perform: AnalysisRequest.Perform = AnalysisRequest.Perform.RUN,
    ): Result<Unit> {
        val (instId, req) = try {
            lock.withLock {
                if (offlineMode) throw IllegalStateException("Offline: analyses require server connection")
                if (currentInstanceId.isBlank()) throw IllegalStateException("No active session")
                val existing = analysesById[analysisId]
                    ?: throw IllegalArgumentException("Analysis $analysisId not found")

                val (syncedOpts, changedKeys) = if (existing.spec != null) {
                    AnalysisOptionSynchronizer.applyUpdates(
                        spec = existing.spec,
                        currentOptions = existing.options,
                        updates = updates,
                        datasetColumns = datasetColumns,
                    )
                } else {
                    val merged = LinkedHashMap(existing.options).apply { putAll(updates) }
                    merged to updates.keys.toList()
                }

                val nextRev = existing.revision + 1
                val optsPb = AnalysisOptionsCodec.toPB(syncedOpts)
                analysesById[analysisId] = existing.copy(
                    options = syncedOpts,
                    rawOptionsPb = optsPb,
                    revision = nextRev,
                    status = AnalysisStatus.ANALYSIS_RUNNING,
                    error = null,
                )
                emitStateLocked(isSubmitting = true, lastError = null)

                currentInstanceId to AnalysisRequest(
                    instanceId = currentInstanceId,
                    analysisId = analysisId,
                    name = existing.name,
                    ns = existing.ns,
                    perform = perform,
                    options = optsPb,
                    changed = changedKeys.ifEmpty { updates.keys.toList() },
                    revision = nextRev,
                    index = existing.index,
                    enabled = true,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lock.withLock { emitStateLocked(isSubmitting = false, lastError = t.message) }
            return Result.failure(t)
        }

        return try {
            val reply = comsClient.sendAnalysisRequest(instId, req)
            lock.withLock {
                reply.inlineResponse?.let { applyIncomingResponseLocked(it, datasetColumns) }
                emitStateLocked(isSubmitting = false)
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSubmitting = false) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSubmitting = false, lastError = "Analysis update failed: ${t.message}")
            }
            Result.failure(t)
        }
    }

    suspend fun rerunAnalysis(analysisId: Int): Result<Unit> {
        val (instId, req) = lock.withLock {
            if (offlineMode) return Result.failure(IllegalStateException("Offline: analyses require server connection"))
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No active session"))
            val existing = analysesById[analysisId]
                ?: return Result.failure(IllegalArgumentException("Analysis $analysisId not found"))
            val nextRev = existing.revision + 1
            val optsPb = existing.rawOptionsPb ?: AnalysisOptionsCodec.toPB(existing.options)
            analysesById[analysisId] = existing.copy(
                revision = nextRev,
                status = AnalysisStatus.ANALYSIS_RUNNING,
                error = null,
            )
            emitStateLocked(isSubmitting = true, lastError = null)
            currentInstanceId to AnalysisRequest(
                instanceId = currentInstanceId,
                analysisId = analysisId,
                name = existing.name,
                ns = existing.ns,
                perform = AnalysisRequest.Perform.RUN,
                options = optsPb,
                revision = nextRev,
                index = existing.index,
                enabled = true,
            )
        }
        return try {
            val reply = comsClient.sendAnalysisRequest(instId, req)
            lock.withLock {
                reply.inlineResponse?.let { applyIncomingResponseLocked(it) }
                emitStateLocked(isSubmitting = false)
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSubmitting = false) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSubmitting = false, lastError = "Re-run failed: ${t.message}")
            }
            Result.failure(t)
        }
    }

    suspend fun deleteAnalysis(analysisId: Int): Result<Unit> {
        val (instId, existing) = lock.withLock {
            if (offlineMode) return Result.failure(IllegalStateException("Offline: analyses require server connection"))
            if (currentInstanceId.isBlank()) return Result.failure(IllegalStateException("No active session"))
            val removed = analysesById.remove(analysisId)
                ?: return Result.failure(IllegalArgumentException("Analysis $analysisId not found"))
            if (selectedAnalysisId == analysisId) {
                selectedAnalysisId = analysesById.keys.lastOrNull()
            }
            emitStateLocked(isSubmitting = true, lastError = null)
            currentInstanceId to removed
        }
        return try {
            comsClient.sendAnalysisRequest(
                instId,
                AnalysisRequest(
                    instanceId = instId,
                    analysisId = existing.analysisId,
                    name = existing.name,
                    ns = existing.ns,
                    perform = AnalysisRequest.Perform.DELETE,
                    revision = existing.revision + 1,
                ),
            )
            lock.withLock { emitStateLocked(isSubmitting = false) }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            lock.withLock { emitStateLocked(isSubmitting = false) }
            throw ce
        } catch (t: Throwable) {
            lock.withLock {
                emitStateLocked(isSubmitting = false, lastError = "Delete analysis warning: ${t.message}")
            }
            Result.failure(t)
        }
    }

    override fun close() {
        responseCollectorJob.cancel()
        scope.cancel()
    }

    private fun allocateClientAnalysisIdLocked(): Int {
        val maxExisting = analysesById.keys.maxOrNull() ?: 0
        if (nextEvenAnalysisId <= maxExisting) {
            nextEvenAnalysisId = if (maxExisting % 2 == 0) maxExisting + 2 else maxExisting + 1
        }
        val allocated = nextEvenAnalysisId
        nextEvenAnalysisId += 2
        return allocated
    }

    private fun applyIncomingResponseLocked(
        resp: AnalysisResponse,
        datasetColumns: List<GridColumnMeta> = emptyList(),
    ) {
        if (resp.analysisId <= 0) return
        if (resp.ns == "jmv" && (resp.name == "empty" || resp.name == "weights")) return

        if (resp.analysisId >= nextEvenAnalysisId) {
            nextEvenAnalysisId = if (resp.analysisId % 2 == 0) resp.analysisId + 2 else resp.analysisId + 1
        }

        val existing = analysesById[resp.analysisId]
        if (existing != null && resp.revision > 0 && resp.revision < existing.revision) {
            return
        }
        val resolvedNs = resp.ns.ifBlank { existing?.ns.orEmpty() }
        val resolvedName = resp.name.ifBlank { existing?.name.orEmpty() }
        val spec = existing?.spec ?: JamoviGeneratedCatalog.findAnalysis(resolvedNs, resolvedName)

        val decodedServerOpts = resp.options?.let { AnalysisOptionsCodec.fromPB(it) }.orEmpty()
        val resolvedOptions: Map<String, OptionValue> = when {
            spec != null -> {
                val base = existing?.options ?: AnalysisOptionSynchronizer.initializeOptions(
                    spec = spec,
                    datasetColumns = datasetColumns,
                )
                if (decodedServerOpts.isNotEmpty()) {
                    val merged = LinkedHashMap(base)
                    merged.putAll(decodedServerOpts)
                    merged
                } else {
                    base
                }
            }
            decodedServerOpts.isNotEmpty() -> decodedServerOpts
            else -> existing?.options.orEmpty()
        }

        val resolvedTitle = when {
            resp.hasTitle && resp.title.isNotBlank() -> resp.title
            resp.title.isNotBlank() -> resp.title
            resp.results?.title?.isNotBlank() == true -> resp.results.title
            existing?.title?.isNotBlank() == true -> existing.title
            spec != null -> spec.title
            else -> "$resolvedNs::$resolvedName"
        }

        val mergedReferences = if (resp.references.isNotEmpty()) {
            resp.references
        } else {
            existing?.references.orEmpty()
        }

        val updated = ActiveAnalysisItem(
            analysisId = resp.analysisId,
            name = resolvedName,
            ns = resolvedNs,
            title = resolvedTitle,
            spec = spec,
            options = resolvedOptions,
            rawOptionsPb = resp.options ?: existing?.rawOptionsPb,
            revision = max(existing?.revision ?: 1, max(1, resp.revision)),
            index = if (resp.index > 0) resp.index else (existing?.index ?: (analysesById.size + 1)),
            status = resp.status,
            results = resp.results ?: existing?.results,
            references = mergedReferences,
            error = resp.error?.takeIf { it.message.isNotBlank() }
                ?: resp.results?.error?.takeIf { it.message.isNotBlank() },
            stacktrace = resp.stacktrace.ifBlank { existing?.stacktrace.orEmpty() },
        )
        analysesById[resp.analysisId] = updated
        if (selectedAnalysisId == null) {
            selectedAnalysisId = resp.analysisId
        }
    }

    private fun emitStateLocked(
        isSubmitting: Boolean = _state.value.isSubmitting,
        lastError: String? = _state.value.lastError,
    ) {
        val ordered = analysesById.values.sortedWith(compareBy({ it.index }, { it.analysisId }))
        _state.value = AnalysisWorkspaceSnapshot(
            instanceId = currentInstanceId,
            analyses = ordered,
            selectedAnalysisId = selectedAnalysisId,
            externalAnalyses = externalAnalyses,
            syntaxMode = syntaxMode,
            showReferences = showReferences,
            isSubmitting = isSubmitting,
            lastError = lastError,
        )
    }
}
