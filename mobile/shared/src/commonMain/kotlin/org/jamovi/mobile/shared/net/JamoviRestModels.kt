package org.jamovi.mobile.shared.net

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class JamoviHttpException(
    val statusCode: Int,
    val errorCode: String? = null,
    override val message: String,
) : Exception(message)

@Serializable
data class UploadedFileEntry(
    val id: String,
    val filename: String,
)

@Serializable
data class DatasetSummary(
    val id: String,
    val title: String,
    val buffer: String = "",
    val rowCount: Int = 0,
    val columnCount: Int = 0,
)

@Serializable
data class WorkspaceProject(
    val filename: String,
    val path: String,
    val sizeBytes: Long = 0L,
    val modifiedEpoch: Double = 0.0,
)

@Serializable
data class ProjectsResponse(
    val projects: List<WorkspaceProject> = emptyList(),
)

@Serializable
data class OpenOptions(
    val path: String? = null,
    val title: String? = null,
    val temp: Boolean? = null,
    val ext: String? = null,
)

data class OpenProgress(
    val p: Int,
    val n: Int,
    val title: String? = null,
)

sealed interface OpenResult {
    data class Ok(val instanceId: String?) : OpenResult
    data class Error(
        val status: String,
        val message: String,
        val title: String? = null,
    ) : OpenResult
}

@Serializable
data class SaveOptions(
    val path: String? = null,
    val overwrite: Boolean = false,
    val export: Boolean = false,
    val part: String? = null,
    val format: String? = null,
)

data class SaveProgress(
    val p: Int,
    val n: Int,
)

sealed interface SaveResult {
    data class Ok(
        val path: String? = null,
        val title: String? = null,
        val saveFormat: String? = null,
        val filename: String? = null,
        val download: Boolean = false,
    ) : SaveResult

    data class FileExists(val message: String? = null) : SaveResult

    data class Error(
        val message: String,
        val code: String? = null,
    ) : SaveResult
}

@Serializable
data class I18nManifest(
    val current: String = "",
    val available: List<String> = emptyList(),
)

@Serializable
data class I18nCatalog(
    val code: String,
    val domain: String = "messages",
    val localeHeaders: Map<String, String> = emptyMap(),
    val messages: Map<String, List<String>> = emptyMap(),
) {
    /**
     * Translates a key mirroring `client/main/modules.ts` and `client/common/i18n.ts`.
     */
    fun translate(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return key
        val contextMatch = CONTEXT_REGEX.matchEntire(trimmed)
        val lookupKey = if (contextMatch != null) {
            val base = contextMatch.groupValues[1]
            val ctx = contextMatch.groupValues[2]
            "$ctx\u0004$base"
        } else {
            trimmed
        }
        val entry = messages[lookupKey] ?: messages[trimmed] ?: return key
        val first = entry.firstOrNull().orEmpty()
        return if (first.isEmpty()) key else first
    }

    companion object {
        private val CONTEXT_REGEX = Regex("^(.+) \\[([a-z]+)]$")
        private val json = Json { ignoreUnknownKeys = true }

        fun decodeJson(rawJson: String, fallbackCode: String = "en"): I18nCatalog {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val domain = (root["domain"] as? JsonPrimitive)?.content ?: "messages"
            val localeData = root["locale_data"]?.jsonObject
            val domainObj = (localeData?.get(domain) ?: localeData?.get("messages"))?.jsonObject
                ?: JsonObject(emptyMap())

            val headers = mutableMapOf<String, String>()
            val msgs = mutableMapOf<String, List<String>>()

            for ((k, v) in domainObj) {
                if (k == "" && v is JsonObject) {
                    for ((hk, hv) in v) {
                        if (hv is JsonPrimitive) {
                            headers[hk] = hv.content
                        }
                    }
                } else if (v is JsonArray) {
                    msgs[k] = v.mapNotNull { (it as? JsonPrimitive)?.content }
                }
            }

            val topCode = (root["code"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            val headerLang = headers["lang"]?.takeIf { it.isNotBlank() }
            val resolvedCode = topCode ?: headerLang ?: fallbackCode

            return I18nCatalog(
                code = resolvedCode,
                domain = domain,
                localeHeaders = headers,
                messages = msgs,
            )
        }
    }
}

sealed interface PdfExportResult {
    data class PdfBytes(val bytes: ByteArray) : PdfExportResult {
        override fun equals(other: Any?): Boolean =
            this === other || (other is PdfBytes && bytes.contentEquals(other.bytes))

        override fun hashCode(): Int = bytes.contentHashCode()
    }

    data class ClientDelegated(
        val code: String,
        val message: String,
    ) : PdfExportResult
}

data class FetchedAnalysisResource(
    val resourcePath: String,
    val contentType: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is FetchedAnalysisResource &&
                resourcePath == other.resourcePath &&
                contentType == other.contentType &&
                bytes.contentEquals(other.bytes)
            )

    override fun hashCode(): Int {
        var r = resourcePath.hashCode()
        r = 31 * r + contentType.hashCode()
        r = 31 * r + bytes.contentHashCode()
        return r
    }
}

@Serializable
data class OptionChoice(
    val name: String,
    val title: String = name,
)

@Serializable
data class AnalysisOptionDescriptor(
    val name: String,
    val type: String,
    val title: String? = null,
    val defaultValue: String? = null,
    val suggested: List<String> = emptyList(),
    val permitted: List<String> = emptyList(),
    val choices: List<OptionChoice> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
data class AnalysisSummary(
    val name: String,
    val ns: String,
    val title: String,
    val menuGroup: String = "",
    val menuSubgroup: String = "",
    val menuTitle: String = title,
    val menuSubtitle: String = "",
    val category: String = "analyses",
    val description: String = "",
    val options: List<AnalysisOptionDescriptor> = emptyList(),
)

@Serializable
data class DatasetAsset(
    val name: String,
    val path: String,
    val description: String = "",
)

@Serializable
data class ModuleDescriptor(
    val name: String,
    val title: String,
    val version: String,
    val jms: String = "",
    val category: String = "analyses",
    val description: String = "",
    val authors: List<String> = emptyList(),
    val maintainer: String = "",
    val analyses: List<AnalysisSummary> = emptyList(),
    val datasets: List<DatasetAsset> = emptyList(),
    val languages: List<String> = emptyList(),
    val usesNative: Boolean = false,
    val minApp: String = "",
    val rVersion: String = "",
) {
    companion object {
        fun decodeYaml(yamlText: String): ModuleDescriptor {
            val root = Yaml.default.parseToYamlNode(yamlText).asYamlMap()
            val name = root.stringValue("name")
            val analysesList = root.listValue("analyses").mapNotNull { item ->
                val map = item as? YamlMap ?: return@mapNotNull null
                val aName = map.stringValue("name")
                val aTitle = map.stringValue("title").ifEmpty { aName }
                val aNs = map.stringValue("ns").ifEmpty { name }
                AnalysisSummary(
                    name = aName,
                    ns = aNs,
                    title = aTitle,
                    menuGroup = map.stringValue("menuGroup"),
                    menuSubgroup = map.stringValue("menuSubgroup"),
                    menuTitle = map.stringValue("menuTitle").ifEmpty { aTitle },
                    menuSubtitle = map.stringValue("menuSubtitle"),
                    category = map.stringValue("category").ifEmpty { "analyses" },
                    description = map.stringValue("description"),
                    options = map.listValue("options").mapNotNull { optNode ->
                        parseOption(optNode as? YamlMap)
                    },
                )
            }
            val datasetAssets = root.listValue("datasets").mapNotNull { item ->
                val map = item as? YamlMap ?: return@mapNotNull null
                DatasetAsset(
                    name = map.stringValue("name"),
                    path = map.stringValue("path"),
                    description = map.stringValue("description"),
                )
            }
            return ModuleDescriptor(
                name = name,
                title = root.stringValue("title").ifEmpty { name },
                version = root.stringValue("version"),
                jms = root.stringValue("jms"),
                category = root.stringValue("category").ifEmpty { "analyses" },
                description = root.stringValue("description"),
                authors = root.stringList("authors"),
                maintainer = root.stringValue("maintainer"),
                analyses = analysesList,
                datasets = datasetAssets,
                languages = root.stringList("languages"),
                usesNative = root.booleanValue("usesNative") ?: false,
                minApp = root.stringValue("minApp"),
                rVersion = root.stringValue("rVersion"),
            )
        }

        private fun parseOption(map: YamlMap?): AnalysisOptionDescriptor? {
            if (map == null) return null
            val optName = map.stringValue("name")
            val optType = map.stringValue("type")
            if (optName.isEmpty() || optType.isEmpty()) return null

            val choices = map.listValue("options").mapNotNull { choiceNode ->
                when (choiceNode) {
                    is YamlScalar -> OptionChoice(name = choiceNode.content, title = choiceNode.content)
                    is YamlMap -> {
                        val cName = choiceNode.stringValue("name")
                        if (cName.isEmpty()) null else OptionChoice(
                            name = cName,
                            title = choiceNode.stringValue("title").ifEmpty { cName },
                        )
                    }
                    else -> null
                }
            }

            return AnalysisOptionDescriptor(
                name = optName,
                type = optType,
                title = map.stringValue("title").takeIf { it.isNotEmpty() },
                defaultValue = map.scalarOrNull("default"),
                suggested = map.stringList("suggested"),
                permitted = map.stringList("permitted"),
                choices = choices,
                min = map.doubleValue("min"),
                max = map.doubleValue("max"),
            )
        }

        private fun YamlNode.asYamlMap(): YamlMap =
            this as? YamlMap ?: error("Expected YAML mapping at module root")

        private fun YamlMap.getNode(key: String): YamlNode? =
            entries.entries.firstOrNull { it.key.content == key }?.value

        private fun YamlMap.stringValue(key: String): String =
            when (val node = getNode(key)) {
                is YamlScalar -> node.content.trim()
                else -> ""
            }

        private fun YamlMap.scalarOrNull(key: String): String? =
            when (val node = getNode(key)) {
                is YamlScalar -> if (node.content == "null") null else node.content
                is YamlNull -> null
                else -> null
            }

        private fun YamlMap.booleanValue(key: String): Boolean? =
            when (val node = getNode(key)) {
                is YamlScalar -> node.content.toBooleanStrictOrNull()
                else -> null
            }

        private fun YamlMap.doubleValue(key: String): Double? =
            when (val node = getNode(key)) {
                is YamlScalar -> node.content.toDoubleOrNull()
                else -> null
            }

        private fun YamlMap.listValue(key: String): List<YamlNode> =
            (getNode(key) as? YamlList)?.items ?: emptyList()

        private fun YamlMap.stringList(key: String): List<String> =
            listValue(key).mapNotNull { (it as? YamlScalar)?.content }
    }
}
