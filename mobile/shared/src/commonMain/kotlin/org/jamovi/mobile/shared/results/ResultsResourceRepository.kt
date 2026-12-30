package org.jamovi.mobile.shared.results

import org.jamovi.mobile.shared.files.SessionCacheStore
import org.jamovi.mobile.shared.net.JamoviHttpClient

enum class PlotAssetFormat(
    val extension: String,
    val mimeType: String,
) {
    PNG("png", "image/png"),
    SVG("svg", "image/svg+xml"),
    JPEG("jpg", "image/jpeg"),
    WEBP("webp", "image/webp"),
    UNKNOWN("bin", "application/octet-stream"),
}

sealed interface PlotAssetState {
    data class Ready(
        val bytes: ByteArray,
        val format: PlotAssetFormat,
        val fromCache: Boolean,
    ) : PlotAssetState {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is Ready &&
                    bytes.contentEquals(other.bytes) &&
                    format == other.format &&
                    fromCache == other.fromCache
                )

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + format.hashCode()
            result = 31 * result + fromCache.hashCode()
            return result
        }
    }

    data class Unavailable(val reason: String) : PlotAssetState
}

/**
 * Loads, caches, and sanitizes jamovi `ResultsImage` and `ResultsSvg` assets (`JM-404`).
 *
 * Resolution order:
 * 1. Persistent `SessionCacheStore` resource cache (populated from prior HTTPS fetches or `.omv` ZIP archives).
 * 2. Live authenticated HTTPS fetch via [JamoviHttpClient.fetchAnalysisResource] when online, immediately
 *    persisting the downloaded bytes to `SessionCacheStore` for offline viewing and SAF export.
 */
class ResultsResourceRepository(
    private val httpClientProvider: () -> JamoviHttpClient?,
    private val cacheStore: SessionCacheStore?,
    private val offlineModeProvider: () -> Boolean = { false },
) {
    suspend fun getCachedBytes(instanceId: String, resourcePath: String): ByteArray? {
        val cleanPath = normalizeResourcePath(resourcePath)
        if (cleanPath.isEmpty() || instanceId.isBlank()) return null
        return cacheStore?.loadAnalysisResource(instanceId, cleanPath)
    }

    suspend fun preloadOmvResources(instanceId: String, resources: Map<String, ByteArray>) {
        val store = cacheStore ?: return
        if (instanceId.isBlank() || resources.isEmpty()) return
        for ((path, bytes) in resources) {
            val cleanPath = normalizeResourcePath(path)
            if (cleanPath.isNotEmpty() && bytes.isNotEmpty()) {
                store.saveAnalysisResource(instanceId, cleanPath, bytes)
            }
        }
    }

    suspend fun loadResource(
        instanceId: String,
        analysisId: Int,
        resourcePath: String,
        inlineSvgContent: String = "",
    ): PlotAssetState {
        val rawPath = resourcePath.trim().replace('\\', '/').trimStart('/')
        val cleanPath = normalizeResourcePath(resourcePath)

        if (rawPath.isEmpty() && inlineSvgContent.isNotBlank()) {
            val bytes = inlineSvgContent.encodeToByteArray()
            return PlotAssetState.Ready(
                bytes = bytes,
                format = PlotAssetFormat.SVG,
                fromCache = false,
            )
        }

        if (instanceId.isBlank() || (rawPath.isEmpty() && cleanPath.isEmpty())) {
            return PlotAssetState.Unavailable("Plot resource path is empty.")
        }

        val cached = (if (cleanPath.isNotEmpty()) cacheStore?.loadAnalysisResource(instanceId, cleanPath) else null)
            ?: (if (rawPath.isNotEmpty() && rawPath != cleanPath) cacheStore?.loadAnalysisResource(instanceId, rawPath) else null)
        if (cached != null && cached.isNotEmpty()) {
            return PlotAssetState.Ready(
                bytes = cached,
                format = detectPlotAssetFormat(rawPath.ifBlank { cleanPath }, "", cached),
                fromCache = true,
            )
        }

        if (offlineModeProvider()) {
            if (inlineSvgContent.isNotBlank()) {
                return PlotAssetState.Ready(
                    bytes = inlineSvgContent.encodeToByteArray(),
                    format = PlotAssetFormat.SVG,
                    fromCache = true,
                )
            }
            return PlotAssetState.Unavailable("Offline: plot '$rawPath' was not cached in this snapshot.")
        }

        val client = httpClientProvider()
        if (client == null) {
            if (inlineSvgContent.isNotBlank()) {
                return PlotAssetState.Ready(
                    bytes = inlineSvgContent.encodeToByteArray(),
                    format = PlotAssetFormat.SVG,
                    fromCache = false,
                )
            }
            return PlotAssetState.Unavailable("Server client unavailable to fetch plot '$rawPath'.")
        }

        return runCatching {
            val fetched = runCatching {
                client.fetchAnalysisResource(
                    instanceId = instanceId,
                    analysisId = analysisId,
                    resourcePath = rawPath,
                )
            }.getOrElse { firstErr ->
                if (cleanPath.isNotEmpty() && cleanPath != rawPath) {
                    client.fetchAnalysisResource(
                        instanceId = instanceId,
                        analysisId = analysisId,
                        resourcePath = cleanPath,
                    )
                } else {
                    throw firstErr
                }
            }
            if (fetched.bytes.isNotEmpty()) {
                val cacheKey = cleanPath.ifBlank { rawPath }
                cacheStore?.saveAnalysisResource(instanceId, cacheKey, fetched.bytes)
                PlotAssetState.Ready(
                    bytes = fetched.bytes,
                    format = detectPlotAssetFormat(rawPath, fetched.contentType, fetched.bytes),
                    fromCache = false,
                )
            } else {
                PlotAssetState.Unavailable("Server returned empty plot asset for '$rawPath'.")
            }
        }.getOrElse { err ->
            if (inlineSvgContent.isNotBlank()) {
                PlotAssetState.Ready(
                    bytes = inlineSvgContent.encodeToByteArray(),
                    format = PlotAssetFormat.SVG,
                    fromCache = false,
                )
            } else {
                PlotAssetState.Unavailable(err.message ?: "Failed to load plot asset.")
            }
        }
    }

    companion object {
        fun normalizeResourcePath(raw: String): String {
            val trimmed = raw.trim().replace('\\', '/').trimStart('/')
            val resMarker = "/resources/"
            val idx = trimmed.indexOf(resMarker)
            return if (idx >= 0) {
                trimmed.substring(idx + resMarker.length)
            } else if (trimmed.startsWith("resources/")) {
                trimmed.removePrefix("resources/")
            } else {
                trimmed
            }
        }

        fun detectPlotAssetFormat(
            path: String,
            contentType: String = "",
            bytes: ByteArray = byteArrayOf(),
        ): PlotAssetFormat {
            if (bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() &&
                bytes[3] == 0x47.toByte()
            ) {
                return PlotAssetFormat.PNG
            }
            if (bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xD8.toByte() &&
                bytes[2] == 0xFF.toByte()
            ) {
                return PlotAssetFormat.JPEG
            }
            if (bytes.size >= 12 &&
                bytes.decodeToString(0, 4) == "RIFF" &&
                bytes.decodeToString(8, 12) == "WEBP"
            ) {
                return PlotAssetFormat.WEBP
            }
            if (bytes.isNotEmpty()) {
                val head = bytes.decodeToString(0, minOf(bytes.size, 256)).trimStart()
                if (head.startsWith("<svg", ignoreCase = true) ||
                    (head.startsWith("<?xml", ignoreCase = true) && head.contains("<svg", ignoreCase = true))
                ) {
                    return PlotAssetFormat.SVG
                }
            }
            val lowerCt = contentType.lowercase()
            if (lowerCt.contains("image/png")) return PlotAssetFormat.PNG
            if (lowerCt.contains("svg")) return PlotAssetFormat.SVG
            if (lowerCt.contains("jpeg") || lowerCt.contains("jpg")) return PlotAssetFormat.JPEG
            if (lowerCt.contains("webp")) return PlotAssetFormat.WEBP

            val lowerPath = path.lowercase()
            return when {
                lowerPath.endsWith(".png") -> PlotAssetFormat.PNG
                lowerPath.endsWith(".svg") -> PlotAssetFormat.SVG
                lowerPath.endsWith(".jpg") || lowerPath.endsWith(".jpeg") -> PlotAssetFormat.JPEG
                lowerPath.endsWith(".webp") -> PlotAssetFormat.WEBP
                else -> PlotAssetFormat.UNKNOWN
            }
        }

        fun suggestPlotExportFileName(
            title: String,
            resourcePath: String,
            format: PlotAssetFormat,
        ): String {
            val baseFromTitle = title
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
            val baseFromPath = resourcePath.substringAfterLast('/').substringBeforeLast('.')
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
            val stem = baseFromTitle.ifBlank { baseFromPath }.ifBlank { "jamovi-plot" }
            val ext = if (format == PlotAssetFormat.UNKNOWN) "png" else format.extension
            return "$stem.$ext"
        }
    }
}

/**
 * Strips executable markup (`<script>`, `<iframe>`, `<object>`, `<embed>`, `<foreignObject>` scripts,
 * inline `on*` event handlers, and `javascript:`/`vbscript:` URIs) and builds self-contained HTML
 * wrappers with strict Content-Security-Policy for sandboxed WebView rendering (`JM-404`).
 */
object SanitizedHtmlBuilder {
    private val DANGEROUS_BLOCK_REGEX = Regex(
        pattern = "<(script|iframe|frame|frameset|object|embed|applet|base|meta)\\b[^>]*>.*?</\\1\\s*>|<(script|iframe|frame|frameset|object|embed|applet|base|meta)\\b[^>]*/?>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val EVENT_HANDLER_QUOTED_REGEX = Regex(
        pattern = "\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        options = setOf(RegexOption.IGNORE_CASE),
    )
    private val JS_URI_REGEX = Regex(
        pattern = "(href|src|xlink:href|action|formaction)\\s*=\\s*(?:\"\\s*(?:javascript|vbscript|data:text/html):[^\"]*\"|'\\s*(?:javascript|vbscript|data:text/html):[^']*'|\\s*(?:javascript|vbscript|data:text/html):[^\\s>]+)",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    fun sanitizeHtmlBody(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = DANGEROUS_BLOCK_REGEX.replace(raw, "")
        cleaned = EVENT_HANDLER_QUOTED_REGEX.replace(cleaned, "")
        cleaned = JS_URI_REGEX.replace(cleaned) { match ->
            val attr = match.groupValues[1]
            "$attr=\"#\""
        }
        return cleaned.trim()
    }

    fun wrapSandboxedHtmlDocument(
        rawBodyHtml: String,
        title: String = "",
        darkSurface: Boolean = false,
    ): String {
        val safeTitle = escapeHtml(title)
        val safeBody = sanitizeHtmlBody(rawBodyHtml)
        val bg = if (darkSurface) "#14181F" else "#FFFFFF"
        val fg = if (darkSurface) "#E6E8EC" else "#1E2430"
        val border = if (darkSurface) "#2C3545" else "#D6DCE5"
        return buildString {
            append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"/>")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0,maximum-scale=4.0,user-scalable=yes\"/>")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:;\"/>")
            if (safeTitle.isNotEmpty()) {
                append("<title>").append(safeTitle).append("</title>")
            }
            append("<style>")
            append("html,body{margin:0;padding:8px;background:").append(bg).append(";color:").append(fg)
            append(";font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;font-size:13px;line-height:1.45;overflow-x:auto;}")
            append("table{border-collapse:collapse;max-width:100%;margin:4px 0;}th,td{border:1px solid ").append(border)
            append(";padding:4px 8px;text-align:left;}h1,h2,h3,h4{margin:6px 0 4px 0;}pre,code{white-space:pre-wrap;word-break:break-word;}")
            append("</style></head><body>")
            append(safeBody)
            append("</body></html>")
        }
    }

    fun wrapSandboxedSvgDocument(svgXml: String): String {
        val safeSvg = sanitizeHtmlBody(svgXml)
        return buildString {
            append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"/>")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0,maximum-scale=5.0,user-scalable=yes\"/>")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline';\"/>")
            append("<style>html,body{margin:0;padding:0;background:#FFFFFF;display:flex;align-items:center;justify-content:center;width:100%;height:100%;}")
            append("svg{max-width:100%;height:auto;display:block;}</style></head><body>")
            append(safeSvg)
            append("</body></html>")
        }
    }

    private fun escapeHtml(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
