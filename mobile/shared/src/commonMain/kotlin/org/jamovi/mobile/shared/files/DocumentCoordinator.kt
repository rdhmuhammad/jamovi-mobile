package org.jamovi.mobile.shared.files

import jamovi.coms.InfoResponse
import org.jamovi.mobile.shared.coms.JamoviSessionManager
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviHttpException
import org.jamovi.mobile.shared.net.OpenProgress
import org.jamovi.mobile.shared.net.OpenResult
import org.jamovi.mobile.shared.net.SaveOptions
import org.jamovi.mobile.shared.net.SaveProgress
import org.jamovi.mobile.shared.net.SaveResult

data class ImportedSession(
    val instanceId: String,
    val title: String,
    val sourceFileName: String,
    val info: InfoResponse,
)

data class ExportedOmvDocument(
    val fileName: String,
    val instanceId: String,
    val bytes: ByteArray,
    val saveResult: SaveResult.Ok,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ExportedOmvDocument &&
                fileName == other.fileName &&
                instanceId == other.instanceId &&
                saveResult == other.saveResult &&
                bytes.contentEquals(other.bytes)
            )

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + instanceId.hashCode()
        result = 31 * result + saveResult.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/**
 * Coordinates tablet document import (`.sav`/`.csv`/`.omv`), server save, local `.omv` caching,
 * and SAF export downloads (`JM-204`).
 */
class DocumentCoordinator(
    private val httpClient: JamoviHttpClient,
    private val sessionManager: JamoviSessionManager,
    private val cacheStore: SessionCacheStore,
) {
    suspend fun importDocument(
        document: PickedDocument,
        targetTitle: String? = null,
        onOpenProgress: suspend (OpenProgress) -> Unit = {},
    ): ImportedSession {
        val format = JamoviDocumentFormat.fromFileName(document.fileName)
            ?: throw IllegalArgumentException("Unsupported Jamovi dataset format: ${document.fileName}")

        val resolvedTitle = targetTitle ?: JamoviDocumentFormat.stripExtension(document.fileName)
        val openResult = httpClient.openFile(
            fileName = document.fileName,
            bytes = document.bytes,
            title = resolvedTitle,
            isTemp = true,
            onProgress = onOpenProgress,
        )

        val instanceId = when (openResult) {
            is OpenResult.Ok -> openResult.instanceId
                ?: throw IllegalStateException("Server did not return an instanceId for ${document.fileName}")
            is OpenResult.Error -> throw IllegalStateException("Failed to open ${document.fileName}: ${openResult.message}")
        }

        val info = sessionManager.attachInstance(instanceId = instanceId, title = resolvedTitle)
        val cacheName = JamoviDocumentFormat.ensureOmvFileName(resolvedTitle)
        if (format.isWorkspaceArchive) {
            cacheStore.saveOmvSnapshot(
                metadata = CachedSessionMetadata(
                    instanceId = instanceId,
                    fileName = cacheName,
                    title = resolvedTitle,
                ),
                omvBytes = document.bytes,
            )
        } else {
            cacheStore.updateSessionMetadata(
                CachedSessionMetadata(
                    instanceId = instanceId,
                    fileName = cacheName,
                    title = resolvedTitle,
                ),
            )
        }

        return ImportedSession(
            instanceId = instanceId,
            title = resolvedTitle,
            sourceFileName = document.fileName,
            info = info,
        )
    }

    suspend fun saveToWorkspace(
        instanceId: String,
        title: String,
        overwrite: Boolean = true,
        onSaveProgress: suspend (SaveProgress) -> Unit = {},
    ): SaveResult.Ok {
        val cleanOmv = JamoviDocumentFormat.ensureOmvFileName(title)
        val workspacePath = "{{Workspace}}/$cleanOmv"
        val result = httpClient.saveProject(
            instanceId = instanceId,
            options = SaveOptions(path = workspacePath, overwrite = overwrite),
            onProgress = onSaveProgress,
        )
        return when (result) {
            is SaveResult.Ok -> {
                cacheStore.updateSessionMetadata(
                    CachedSessionMetadata(
                        instanceId = instanceId,
                        fileName = result.filename ?: cleanOmv,
                        title = result.title ?: JamoviDocumentFormat.stripExtension(cleanOmv),
                        workspacePath = result.path ?: workspacePath,
                    ),
                )
                result
            }
            is SaveResult.FileExists -> throw IllegalStateException(
                result.message ?: "Workspace file already exists: $cleanOmv",
            )
            is SaveResult.Error -> throw IllegalStateException(result.message)
        }
    }

    suspend fun exportOmvAndCache(
        instanceId: String,
        exportFileName: String,
        onSaveProgress: suspend (SaveProgress) -> Unit = {},
    ): ExportedOmvDocument {
        val cleanOmv = JamoviDocumentFormat.ensureOmvFileName(exportFileName)
        val result = httpClient.saveProject(
            instanceId = instanceId,
            options = SaveOptions(
                path = "{{Temp}}/$cleanOmv",
                overwrite = true,
                export = false,
            ),
            onProgress = onSaveProgress,
        )
        val ok = when (result) {
            is SaveResult.Ok -> result
            is SaveResult.FileExists -> throw IllegalStateException(result.message ?: "Export file already exists")
            is SaveResult.Error -> throw IllegalStateException(result.message)
        }

        val omvBytes = downloadSavedOmvBytes(instanceId, ok, cleanOmv)
        val resolvedName = ok.filename?.takeIf { it.isNotBlank() } ?: cleanOmv
        val resolvedTitle = ok.title?.takeIf { it.isNotBlank() } ?: JamoviDocumentFormat.stripExtension(resolvedName)

        cacheStore.saveOmvSnapshot(
            metadata = CachedSessionMetadata(
                instanceId = instanceId,
                fileName = resolvedName,
                title = resolvedTitle,
            ),
            omvBytes = omvBytes,
        )

        return ExportedOmvDocument(
            fileName = resolvedName,
            instanceId = instanceId,
            bytes = omvBytes,
            saveResult = ok,
        )
    }

    private suspend fun downloadSavedOmvBytes(
        instanceId: String,
        ok: SaveResult.Ok,
        fallbackFileName: String,
    ): ByteArray {
        val rawPath = ok.path.orEmpty()
        if (rawPath.startsWith("{{Temp}}/")) {
            val baseName = rawPath.removePrefix("{{Temp}}/").trimStart('/').substringAfterLast('/')
            return try {
                httpClient.downloadProjectFile(instanceId, baseName)
            } catch (ex: JamoviHttpException) {
                if (ex.statusCode == 404) {
                    httpClient.downloadTempFile(instanceId, baseName)
                } else {
                    throw ex
                }
            }
        }
        if (rawPath.startsWith("{{Workspace}}/")) {
            return httpClient.downloadProjectFile(instanceId, rawPath.substringAfterLast('/'))
        }
        return httpClient.downloadProjectFile(instanceId, rawPath.ifBlank { fallbackFileName })
    }
}
