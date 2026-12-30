package org.jamovi.mobile.shared.files

import jamovi.coms.AnalysisResponse
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.net.I18nCatalog
import org.jamovi.mobile.shared.net.ModuleDescriptor

@Serializable
data class CachedSessionMetadata(
    val instanceId: String,
    val fileName: String,
    val title: String,
    val workspacePath: String? = null,
    val updatedAtEpochMs: Long = 0L,
    val analysisIds: List<Int> = emptyList(),
)

data class CachedOmvSnapshot(
    val metadata: CachedSessionMetadata,
    val omvBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is CachedOmvSnapshot &&
                metadata == other.metadata &&
                omvBytes.contentEquals(other.omvBytes)
            )

    override fun hashCode(): Int = 31 * metadata.hashCode() + omvBytes.contentHashCode()
}

/**
 * Local cache interface for `.omv` snapshots, Wire `AnalysisResponse` protobufs,
 * module descriptors, and i18n catalogs (`JM-203` & `JM-204`).
 */
interface SessionCacheStore {
    suspend fun saveOmvSnapshot(metadata: CachedSessionMetadata, omvBytes: ByteArray)
    suspend fun updateSessionMetadata(metadata: CachedSessionMetadata)
    suspend fun linkSnapshotToNewInstance(oldInstanceId: String, newInstanceId: String): CachedOmvSnapshot?
    suspend fun loadLatestSnapshot(): CachedOmvSnapshot?
    suspend fun loadSnapshotForInstance(instanceId: String): CachedOmvSnapshot?
    suspend fun loadLatestMetadata(): CachedSessionMetadata?
    suspend fun listAllSnapshots(): List<CachedSessionMetadata>
    suspend fun saveAnalysisResponse(instanceId: String, response: AnalysisResponse)
    suspend fun loadAnalysisResponses(instanceId: String): List<AnalysisResponse>
    suspend fun saveAnalysisResource(instanceId: String, resourcePath: String, bytes: ByteArray)
    suspend fun loadAnalysisResource(instanceId: String, resourcePath: String): ByteArray?
    suspend fun saveOfflineEditQueueJson(snapshotKey: String, queueJson: String)
    suspend fun loadOfflineEditQueueJson(snapshotKey: String): String?
    suspend fun saveModuleDescriptor(moduleName: String, descriptor: ModuleDescriptor)
    suspend fun loadModuleDescriptor(moduleName: String): ModuleDescriptor?
    suspend fun saveI18nCatalog(cacheKey: String, catalog: I18nCatalog)
    suspend fun loadI18nCatalog(cacheKey: String): I18nCatalog?
    suspend fun clearAll()
}

/**
 * Okio-backed local cache persisting `.omv` recovery bundles and serialized Wire `AnalysisResponse` frames.
 */
class FileBackedSessionCacheStore(
    private val fileSystem: FileSystem = platformFileSystem(),
    private val rootDir: Path = defaultPlatformCacheRoot(),
    private val clockMs: () -> Long = { currentEpochMillis() },
) : SessionCacheStore {

    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private fun latestMetadataPath(): Path = rootDir / "latest.json"
    private fun snapshotDir(instanceId: String): Path = rootDir / "snapshots" / sanitizeSegment(instanceId)
    private fun snapshotMetaPath(instanceId: String): Path = snapshotDir(instanceId) / "metadata.json"
    private fun snapshotOmvPath(instanceId: String): Path = snapshotDir(instanceId) / "session.omv"
    private fun analysesDir(instanceId: String): Path = snapshotDir(instanceId) / "analyses"
    private fun analysisFilePath(instanceId: String, analysisId: Int): Path =
        analysesDir(instanceId) / "analysis_$analysisId.pb"
    private fun resourcesDir(instanceId: String): Path = snapshotDir(instanceId) / "resources"
    private fun resourceFilePath(instanceId: String, resourcePath: String): Path {
        val clean = resourcePath.trim().trimStart('/')
            .replace("..", "_")
            .replace('\\', '/')
        val encodedName = sanitizeSegment(clean.replace('/', '~'))
        return resourcesDir(instanceId) / encodedName
    }
    private fun offlineQueuePath(snapshotKey: String): Path =
        snapshotDir(snapshotKey) / "offline_queue.json"
    private fun moduleFilePath(moduleName: String): Path =
        rootDir / "modules" / "${sanitizeSegment(moduleName)}.json"
    private fun i18nFilePath(cacheKey: String): Path =
        rootDir / "i18n" / "${sanitizeSegment(cacheKey)}.json"

    override suspend fun saveOmvSnapshot(metadata: CachedSessionMetadata, omvBytes: ByteArray) {
        mutex.withLock {
            val stamped = if (metadata.updatedAtEpochMs == 0L) {
                metadata.copy(updatedAtEpochMs = clockMs())
            } else {
                metadata
            }
            val dir = snapshotDir(stamped.instanceId)
            fileSystem.createDirectories(dir)
            fileSystem.write(snapshotOmvPath(stamped.instanceId)) {
                write(omvBytes)
            }
            val metaJson = json.encodeToString(CachedSessionMetadata.serializer(), stamped)
            fileSystem.write(snapshotMetaPath(stamped.instanceId)) {
                writeUtf8(metaJson)
            }
            fileSystem.createDirectories(rootDir)
            fileSystem.write(latestMetadataPath()) {
                writeUtf8(metaJson)
            }
        }
    }

    override suspend fun updateSessionMetadata(metadata: CachedSessionMetadata) {
        mutex.withLock {
            val existing = readMetaLocked(snapshotMetaPath(metadata.instanceId))
            val mergedIds = ((existing?.analysisIds ?: emptyList()) + metadata.analysisIds).distinct()
            val stamped = metadata.copy(
                updatedAtEpochMs = if (metadata.updatedAtEpochMs == 0L) clockMs() else metadata.updatedAtEpochMs,
                analysisIds = mergedIds,
            )
            fileSystem.createDirectories(snapshotDir(stamped.instanceId))
            val metaJson = json.encodeToString(CachedSessionMetadata.serializer(), stamped)
            fileSystem.write(snapshotMetaPath(stamped.instanceId)) {
                writeUtf8(metaJson)
            }
            fileSystem.createDirectories(rootDir)
            fileSystem.write(latestMetadataPath()) {
                writeUtf8(metaJson)
            }
        }
    }

    override suspend fun linkSnapshotToNewInstance(oldInstanceId: String, newInstanceId: String): CachedOmvSnapshot? {
        return mutex.withLock {
            val oldOmvPath = snapshotOmvPath(oldInstanceId)
            val oldMeta = readMetaLocked(snapshotMetaPath(oldInstanceId)) ?: return@withLock null
            if (!fileSystem.exists(oldOmvPath)) return@withLock null
            val bytes = fileSystem.read(oldOmvPath) { readByteArray() }
            val updated = oldMeta.copy(
                instanceId = newInstanceId,
                updatedAtEpochMs = clockMs(),
            )
            val dir = snapshotDir(newInstanceId)
            fileSystem.createDirectories(dir)
            fileSystem.write(snapshotOmvPath(newInstanceId)) {
                write(bytes)
            }
            val metaJson = json.encodeToString(CachedSessionMetadata.serializer(), updated)
            fileSystem.write(snapshotMetaPath(newInstanceId)) {
                writeUtf8(metaJson)
            }
            fileSystem.write(latestMetadataPath()) {
                writeUtf8(metaJson)
            }
            CachedOmvSnapshot(updated, bytes)
        }
    }

    override suspend fun loadLatestSnapshot(): CachedOmvSnapshot? {
        return mutex.withLock {
            val latest = readMetaLocked(latestMetadataPath()) ?: return@withLock null
            loadSnapshotLocked(latest.instanceId, latest)
        }
    }

    override suspend fun loadSnapshotForInstance(instanceId: String): CachedOmvSnapshot? {
        return mutex.withLock {
            val meta = readMetaLocked(snapshotMetaPath(instanceId)) ?: return@withLock null
            loadSnapshotLocked(instanceId, meta)
        }
    }

    override suspend fun loadLatestMetadata(): CachedSessionMetadata? {
        return mutex.withLock {
            readMetaLocked(latestMetadataPath())
        }
    }

    override suspend fun listAllSnapshots(): List<CachedSessionMetadata> {
        return mutex.withLock {
            val snapshotsRoot = rootDir / "snapshots"
            if (!fileSystem.exists(snapshotsRoot)) return@withLock emptyList()
            fileSystem.list(snapshotsRoot).mapNotNull { dir ->
                val meta = readMetaLocked(dir / "metadata.json") ?: return@mapNotNull null
                if (fileSystem.exists(dir / "session.omv")) meta else null
            }.sortedByDescending { it.updatedAtEpochMs }
        }
    }

    override suspend fun saveAnalysisResource(instanceId: String, resourcePath: String, bytes: ByteArray) {
        mutex.withLock {
            val target = resourceFilePath(instanceId, resourcePath)
            fileSystem.createDirectories(target.parent!!)
            fileSystem.write(target) {
                write(bytes)
            }
        }
    }

    override suspend fun loadAnalysisResource(instanceId: String, resourcePath: String): ByteArray? {
        return mutex.withLock {
            val target = resourceFilePath(instanceId, resourcePath)
            if (!fileSystem.exists(target)) return@withLock null
            runCatching { fileSystem.read(target) { readByteArray() } }.getOrNull()
        }
    }

    override suspend fun saveOfflineEditQueueJson(snapshotKey: String, queueJson: String) {
        mutex.withLock {
            val target = offlineQueuePath(snapshotKey)
            fileSystem.createDirectories(target.parent!!)
            fileSystem.write(target) {
                writeUtf8(queueJson)
            }
        }
    }

    override suspend fun loadOfflineEditQueueJson(snapshotKey: String): String? {
        return mutex.withLock {
            val target = offlineQueuePath(snapshotKey)
            if (!fileSystem.exists(target)) return@withLock null
            runCatching { fileSystem.read(target) { readUtf8() } }.getOrNull()
        }
    }

    override suspend fun saveAnalysisResponse(instanceId: String, response: AnalysisResponse) {
        mutex.withLock {
            val dir = analysesDir(instanceId)
            fileSystem.createDirectories(dir)
            val bytes = JamoviWireCodec.encodeAnalysisResponse(response)
            fileSystem.write(analysisFilePath(instanceId, response.analysisId)) {
                write(bytes)
            }
            val meta = readMetaLocked(snapshotMetaPath(instanceId))
            if (meta != null && response.analysisId !in meta.analysisIds) {
                val updated = meta.copy(
                    updatedAtEpochMs = clockMs(),
                    analysisIds = meta.analysisIds + response.analysisId,
                )
                val metaJson = json.encodeToString(CachedSessionMetadata.serializer(), updated)
                fileSystem.write(snapshotMetaPath(instanceId)) {
                    writeUtf8(metaJson)
                }
                val latest = readMetaLocked(latestMetadataPath())
                if (latest == null || latest.instanceId == instanceId) {
                    fileSystem.write(latestMetadataPath()) {
                        writeUtf8(metaJson)
                    }
                }
            }
        }
    }

    override suspend fun loadAnalysisResponses(instanceId: String): List<AnalysisResponse> {
        return mutex.withLock {
            val dir = analysesDir(instanceId)
            if (!fileSystem.exists(dir)) return@withLock emptyList()
            val files = fileSystem.list(dir)
                .filter { it.name.endsWith(".pb") }
                .sortedBy { it.name }
            files.mapNotNull { path ->
                runCatching {
                    val bytes = fileSystem.read(path) { readByteArray() }
                    JamoviWireCodec.decodeAnalysisResponse(bytes)
                }.getOrNull()
            }
        }
    }

    override suspend fun saveModuleDescriptor(moduleName: String, descriptor: ModuleDescriptor) {
        mutex.withLock {
            val path = moduleFilePath(moduleName)
            fileSystem.createDirectories(path.parent!!)
            val encoded = json.encodeToString(ModuleDescriptor.serializer(), descriptor)
            fileSystem.write(path) {
                writeUtf8(encoded)
            }
        }
    }

    override suspend fun loadModuleDescriptor(moduleName: String): ModuleDescriptor? {
        return mutex.withLock {
            val path = moduleFilePath(moduleName)
            if (!fileSystem.exists(path)) return@withLock null
            runCatching {
                val text = fileSystem.read(path) { readUtf8() }
                json.decodeFromString(ModuleDescriptor.serializer(), text)
            }.getOrNull()
        }
    }

    override suspend fun saveI18nCatalog(cacheKey: String, catalog: I18nCatalog) {
        mutex.withLock {
            val path = i18nFilePath(cacheKey)
            fileSystem.createDirectories(path.parent!!)
            val encoded = json.encodeToString(I18nCatalog.serializer(), catalog)
            fileSystem.write(path) {
                writeUtf8(encoded)
            }
        }
    }

    override suspend fun loadI18nCatalog(cacheKey: String): I18nCatalog? {
        return mutex.withLock {
            val path = i18nFilePath(cacheKey)
            if (!fileSystem.exists(path)) return@withLock null
            runCatching {
                val text = fileSystem.read(path) { readUtf8() }
                json.decodeFromString(I18nCatalog.serializer(), text)
            }.getOrNull()
        }
    }

    override suspend fun clearAll() {
        mutex.withLock {
            if (fileSystem.exists(rootDir)) {
                fileSystem.deleteRecursively(rootDir)
            }
        }
    }

    private fun loadSnapshotLocked(instanceId: String, meta: CachedSessionMetadata): CachedOmvSnapshot? {
        val omvPath = snapshotOmvPath(instanceId)
        if (!fileSystem.exists(omvPath)) return null
        val bytes = fileSystem.read(omvPath) { readByteArray() }
        return CachedOmvSnapshot(metadata = meta, omvBytes = bytes)
    }

    private fun readMetaLocked(path: Path): CachedSessionMetadata? {
        if (!fileSystem.exists(path)) return null
        return runCatching {
            val text = fileSystem.read(path) { readUtf8() }
            json.decodeFromString(CachedSessionMetadata.serializer(), text)
        }.getOrNull()
    }

    private fun sanitizeSegment(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }
}
