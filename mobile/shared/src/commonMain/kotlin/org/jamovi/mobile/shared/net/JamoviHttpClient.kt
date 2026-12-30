package org.jamovi.mobile.shared.net

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class UploadFilePart(
    val fileName: String,
    val bytes: ByteArray,
    val contentType: ContentType = ContentType.Application.OctetStream,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is UploadFilePart && fileName == other.fileName && contentType == other.contentType && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
}

/**
 * Authenticated Ktor HTTPS client covering Jamovi's REST and streaming NDJSON endpoints (`JM-201`).
 */
class JamoviHttpClient(
    val config: JamoviServerConfig,
    val httpClient: HttpClient,
) : AutoCloseable {

    constructor(
        config: JamoviServerConfig,
        tlsConfig: JamoviTlsConfig = JamoviTlsConfig(),
    ) : this(config, createJamoviHttpClient(config, tlsConfig))

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @kotlin.concurrent.Volatile
    private var cachedResultsRootPrefix: String? = null

    suspend fun fetchVersion(): String {
        val response = httpClient.get(config.endpointUrl("/version"))
        ensureSuccess(response)
        return response.bodyAsText().trim()
    }

    suspend fun fetchConfigRoots(): List<String> {
        val response = httpClient.get(config.endpointUrl("/config.js")) {
            attachAuth()
        }
        ensureSuccess(response)
        val raw = response.bodyAsText()
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) {
            throw JamoviHttpException(response.status.value, "invalid_config", "Malformed /config.js payload")
        }
        val rootObj = json.parseToJsonElement(raw.substring(jsonStart, jsonEnd + 1)).jsonObject
        val rootsArray = rootObj["client"]?.jsonObject?.get("roots")?.jsonArray ?: return emptyList()
        val roots = rootsArray.map { it.jsonPrimitive.content }
        cachedResultsRootPrefix = deriveResultsRootPrefix(roots)
        return roots
    }

    fun deriveResultsRootPrefix(roots: List<String>): String {
        val resultsRoot = roots.getOrNull(2)?.trim().orEmpty()
        if (resultsRoot.isBlank()) return ""
        val withoutScheme = resultsRoot.substringAfter("://", resultsRoot)
        val slashIdx = withoutScheme.indexOf('/')
        return if (slashIdx >= 0) {
            "/" + withoutScheme.substring(slashIdx + 1).trim('/').takeIf { it.isNotEmpty() }.orEmpty()
        } else {
            ""
        }
    }

    suspend fun listDatasets(): List<DatasetSummary> {
        val response = httpClient.get(config.endpointUrl("/api/datasets")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.body()
    }

    suspend fun listProjects(): List<WorkspaceProject> {
        val response = httpClient.get(config.endpointUrl("/api/projects")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.body<ProjectsResponse>().projects
    }

    suspend fun openBlank(
        instanceId: String? = null,
        onProgress: suspend (OpenProgress) -> Unit = {},
    ): OpenResult {
        val route = if (instanceId != null) "/$instanceId/open" else "/open"
        val statement = httpClient.prepareGet(config.endpointUrl(route)) {
            attachAuth()
        }
        return statement.execute { response ->
            if (response.status == HttpStatusCode.NoContent) {
                return@execute OpenResult.Ok(instanceId)
            }
            ensureSuccess(response)
            parseOpenNdjsonStream(response, onProgress)
        }
    }

    suspend fun openWorkspacePath(
        workspacePath: String,
        title: String? = null,
        instanceId: String? = null,
        onProgress: suspend (OpenProgress) -> Unit = {},
    ): OpenResult {
        val route = if (instanceId != null) "/$instanceId/open" else "/open"
        val statement = httpClient.prepareGet(config.endpointUrl(route)) {
            attachAuth()
            parameter("url", workspacePath)
            if (title != null) parameter("title", title)
        }
        return statement.execute { response ->
            if (response.status == HttpStatusCode.NoContent) {
                return@execute OpenResult.Ok(instanceId)
            }
            ensureSuccess(response)
            parseOpenNdjsonStream(response, onProgress)
        }
    }

    suspend fun openFile(
        fileName: String,
        bytes: ByteArray,
        title: String? = null,
        isTemp: Boolean = true,
        instanceId: String? = null,
        onProgress: suspend (OpenProgress) -> Unit = {},
    ): OpenResult {
        if (bytes.size.toLong() > config.maxUploadBytes) {
            throw JamoviHttpException(413, "upload_too_large", "File exceeds ${config.maxUploadBytes} byte upload limit")
        }
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "dataset.csv" }
        val dotIdx = cleanName.lastIndexOf('.')
        val derivedTitle = title ?: if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName
        val ext = if (dotIdx > 0 && dotIdx < cleanName.length - 1) cleanName.substring(dotIdx + 1).lowercase() else null

        val optionsJson = json.encodeToString(
            OpenOptions.serializer(),
            OpenOptions(title = derivedTitle, temp = isTemp, ext = ext),
        )
        val route = if (instanceId != null) "/$instanceId/open" else "/open"

        val statement = httpClient.preparePost(config.endpointUrl(route)) {
            attachAuth()
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("options", optionsJson)
                        append(
                            "file",
                            bytes,
                            Headers.build {
                                append(HttpHeaders.ContentDisposition, "filename=\"$cleanName\"")
                                append(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                            },
                        )
                    },
                ),
            )
        }
        return statement.execute { response ->
            if (response.status == HttpStatusCode.NoContent) {
                return@execute OpenResult.Ok(instanceId)
            }
            ensureSuccess(response)
            parseOpenNdjsonStream(response, onProgress)
        }
    }

    suspend fun saveProject(
        instanceId: String,
        options: SaveOptions,
        content: ByteArray? = null,
        svgs: Map<String, ByteArray> = emptyMap(),
        onProgress: suspend (SaveProgress) -> Unit = {},
    ): SaveResult {
        val optionsJson = json.encodeToString(SaveOptions.serializer(), options)
        val statement = httpClient.preparePost(config.endpointUrl("/$instanceId/save")) {
            attachAuth()
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("options", optionsJson)
                        if (content != null) {
                            append(
                                "content",
                                content,
                                Headers.build {
                                    append(HttpHeaders.ContentDisposition, "filename=\"index.html\"")
                                    append(HttpHeaders.ContentType, ContentType.Text.Html.toString())
                                },
                            )
                        }
                        for ((part, svgBytes) in svgs) {
                            append(
                                "svg:$part",
                                svgBytes,
                                Headers.build {
                                    append(HttpHeaders.ContentDisposition, "filename=\"$part.svg\"")
                                    append(HttpHeaders.ContentType, ContentType.Image.SVG.toString())
                                },
                            )
                        }
                    },
                ),
            )
        }
        return statement.execute { response ->
            if (response.status == HttpStatusCode.NoContent) {
                return@execute SaveResult.Ok()
            }
            ensureSuccess(response)
            parseSaveNdjsonStream(response, onProgress)
        }
    }

    suspend fun uploadFiles(
        instanceId: String,
        files: List<UploadFilePart>,
    ): List<UploadedFileEntry> {
        val totalBytes = files.sumOf { it.bytes.size.toLong() }
        if (totalBytes > config.maxUploadBytes) {
            throw JamoviHttpException(413, "upload_too_large", "Upload exceeds ${config.maxUploadBytes} byte session limit")
        }
        val response = httpClient.post(config.endpointUrl("/$instanceId/upload")) {
            attachAuth()
            setBody(
                MultiPartFormDataContent(
                    formData {
                        for (file in files) {
                            append(
                                "file",
                                file.bytes,
                                Headers.build {
                                    append(HttpHeaders.ContentDisposition, "filename=\"${file.fileName}\"")
                                    append(HttpHeaders.ContentType, file.contentType.toString())
                                },
                            )
                        }
                    },
                ),
            )
        }
        ensureSuccess(response)
        return response.body()
    }

    suspend fun downloadProjectFile(instanceId: String, relativePath: String): ByteArray {
        val cleanRel = relativePath.trimStart('/')
        val response = httpClient.get(config.endpointUrl("/$instanceId/dl/$cleanRel")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.bodyAsBytes()
    }

    suspend fun downloadTempFile(instanceId: String, fileName: String): ByteArray {
        val cleanName = fileName.trimStart('/')
        val response = httpClient.get(config.endpointUrl("/$instanceId/temp/$cleanName")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.bodyAsBytes()
    }

    /**
     * Fetches server-rendered plot or analysis resource bytes (`/{results_root}/{instance_id}/{analysis_id}/res/{resource_id}`),
     * automatically resolving Caddy/Jamovi `/results` subapp prefix via `/config.js` (`JM-404`).
     */
    suspend fun fetchAnalysisResource(
        instanceId: String,
        analysisId: Int,
        resourcePath: String,
        explicitResultsPrefix: String? = null,
    ): FetchedAnalysisResource {
        val prefix = explicitResultsPrefix
            ?: cachedResultsRootPrefix
            ?: runCatching { fetchConfigRoots() }.map { cachedResultsRootPrefix }.getOrNull()
            ?: "/results"

        val encodedPath = resourcePath.trimStart('/')
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment -> encodeURLPathSegment(segment) }

        val normalizedPrefix = prefix.trimEnd('/')
        val primaryRoute = if (normalizedPrefix.isEmpty()) {
            "/$instanceId/$analysisId/res/$encodedPath"
        } else {
            "$normalizedPrefix/$instanceId/$analysisId/res/$encodedPath"
        }

        val response = httpClient.get(config.endpointUrl(primaryRoute)) {
            attachAuth()
        }
        if (response.status == HttpStatusCode.NotFound && normalizedPrefix.isNotEmpty()) {
            val fallbackResponse = httpClient.get(config.endpointUrl("/$instanceId/$analysisId/res/$encodedPath")) {
                attachAuth()
            }
            if (fallbackResponse.status.isSuccess()) {
                val ct = fallbackResponse.headers[HttpHeaders.ContentType] ?: "application/octet-stream"
                return FetchedAnalysisResource(resourcePath, ct, fallbackResponse.bodyAsBytes())
            }
        }
        ensureSuccess(response)
        val ct = response.headers[HttpHeaders.ContentType] ?: "application/octet-stream"
        return FetchedAnalysisResource(resourcePath, ct, response.bodyAsBytes())
    }

    private fun encodeURLPathSegment(segment: String): String {
        val utf8 = segment.encodeToByteArray()
        return buildString(utf8.size * 2) {
            for (b in utf8) {
                val c = b.toInt() and 0xFF
                val isUnreserved = (c in 'a'.code..'z'.code) ||
                    (c in 'A'.code..'Z'.code) ||
                    (c in '0'.code..'9'.code) ||
                    c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
                if (isUnreserved) {
                    append(c.toChar())
                } else {
                    append('%')
                    val hi = (c ushr 4).toString(16).uppercase()
                    val lo = (c and 0x0F).toString(16).uppercase()
                    append(hi).append(lo)
                }
            }
        }
    }

    suspend fun fetchModuleDescriptor(moduleName: String): ModuleDescriptor {
        val response = httpClient.get(config.endpointUrl("/modules/$moduleName")) {
            attachAuth()
        }
        ensureSuccess(response)
        return ModuleDescriptor.decodeYaml(response.bodyAsText())
    }

    suspend fun fetchAnalysisDescriptor(
        moduleName: String,
        analysisName: String,
        part: String = "a.yaml",
    ): String {
        val response = httpClient.get(config.endpointUrl("/analyses/$moduleName/$analysisName/$part")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.bodyAsText()
    }

    suspend fun fetchModuleI18n(moduleName: String, code: String): I18nCatalog {
        val response = httpClient.get(config.endpointUrl("/modules/$moduleName/i18n/$code")) {
            attachAuth()
        }
        ensureSuccess(response)
        return I18nCatalog.decodeJson(response.bodyAsText(), fallbackCode = code)
    }

    suspend fun fetchAppI18nManifest(): I18nManifest {
        val response = httpClient.get(config.endpointUrl("/i18n/")) {
            attachAuth()
        }
        ensureSuccess(response)
        return response.body()
    }

    suspend fun fetchAppI18n(code: String): I18nCatalog {
        val clean = if (code.endsWith(".json")) code else "$code.json"
        val rawCode = clean.removeSuffix(".json")
        val response = httpClient.get(config.endpointUrl("/i18n/$clean")) {
            attachAuth()
        }
        ensureSuccess(response)
        return I18nCatalog.decodeJson(response.bodyAsText(), fallbackCode = rawCode)
    }

    suspend fun exportPdf(htmlBytes: ByteArray): PdfExportResult {
        val response = httpClient.post(config.endpointUrl("/utils/to-pdf")) {
            attachAuth()
            contentType(ContentType.Text.Html)
            setBody(htmlBytes)
        }
        if (response.status == HttpStatusCode.NotImplemented) {
            val bodyText = response.bodyAsText()
            val obj = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            return PdfExportResult.ClientDelegated(
                code = obj?.stringField("code") ?: "client_pdf_delegated",
                message = obj?.stringField("message") ?: "PDF export is delegated to client",
            )
        }
        ensureSuccess(response)
        return PdfExportResult.PdfBytes(response.bodyAsBytes())
    }

    suspend fun endSession() {
        val response = httpClient.post(config.endpointUrl("/end")) {
            attachAuth()
        }
        ensureSuccess(response)
    }

    override fun close() {
        httpClient.close()
    }

    private suspend fun HttpRequestBuilder.attachAuth() {
        val token = config.bearerTokenProvider()
        if (!token.isNullOrBlank()) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
    }

    private suspend fun ensureSuccess(response: HttpResponse) {
        if (response.status.isSuccess()) return
        val raw = runCatching { response.bodyAsText() }.getOrDefault("")
        val parsed = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val message = parsed?.stringField("message")
            ?: raw.ifBlank { response.status.description }
        val errorCode = parsed?.stringField("code")
        throw JamoviHttpException(response.status.value, errorCode, message)
    }

    private suspend fun parseOpenNdjsonStream(
        response: HttpResponse,
        onProgress: suspend (OpenProgress) -> Unit,
    ): OpenResult {
        val channel = response.bodyAsChannel()
        var lastObj: JsonObject? = null
        while (true) {
            val line = channel.readUTF8Line() ?: break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = json.parseToJsonElement(trimmed).jsonObject
            lastObj = obj
            if (obj.stringField("status") == "in-progress") {
                onProgress(
                    OpenProgress(
                        p = obj.intField("p") ?: 0,
                        n = obj.intField("n") ?: 0,
                        title = obj.stringField("title"),
                    ),
                )
            }
        }
        val finalObj = lastObj
            ?: return OpenResult.Error(status = "error", message = "Empty NDJSON response from /open")
        val status = finalObj.stringField("status") ?: "error"
        return if (status == "OK") {
            OpenResult.Ok(instanceId = finalObj.stringField("instanceId"))
        } else {
            OpenResult.Error(
                status = status,
                message = finalObj.stringField("message") ?: "Open failed",
                title = finalObj.stringField("title"),
            )
        }
    }

    private suspend fun parseSaveNdjsonStream(
        response: HttpResponse,
        onProgress: suspend (SaveProgress) -> Unit,
    ): SaveResult {
        val channel = response.bodyAsChannel()
        var lastObj: JsonObject? = null
        while (true) {
            val line = channel.readUTF8Line() ?: break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = json.parseToJsonElement(trimmed).jsonObject
            lastObj = obj
            if (obj.stringField("status") == "in-progress") {
                onProgress(
                    SaveProgress(
                        p = obj.intField("p") ?: 0,
                        n = obj.intField("n") ?: 0,
                    ),
                )
            }
        }
        val finalObj = lastObj
            ?: return SaveResult.Error(message = "Empty NDJSON response from /save")
        val status = finalObj.stringField("status") ?: "error"
        if (status == "OK") {
            return SaveResult.Ok(
                path = finalObj.stringField("path"),
                title = finalObj.stringField("title"),
                saveFormat = finalObj.stringField("saveFormat"),
                filename = finalObj.stringField("filename"),
                download = (finalObj["download"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        }
        val code = finalObj.stringField("code")
        if (code == "file-exists") {
            return SaveResult.FileExists(finalObj.stringField("message"))
        }
        return SaveResult.Error(
            message = finalObj.stringField("message") ?: "Save failed",
            code = code,
        )
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.intField(key: String): Int? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return prim.intOrNull ?: prim.content.toDoubleOrNull()?.toInt()
    }

    companion object {
        const val MODULE_JMV = "jmv"
        /** Installed module name for `plots/` (`plots/jamovi/0000.yaml` sets `name: scatr`). */
        const val MODULE_PLOTS = "scatr"
    }
}
