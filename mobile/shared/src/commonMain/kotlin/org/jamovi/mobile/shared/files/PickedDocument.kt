package org.jamovi.mobile.shared.files

enum class JamoviDocumentFormat(
    val extension: String,
    val mimeTypes: List<String>,
    val isWorkspaceArchive: Boolean,
) {
    OMV("omv", listOf("application/octet-stream", "application/zip", "application/x-jamovi"), true),
    CSV("csv", listOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain"), false),
    TSV("tsv", listOf("text/tab-separated-values"), false),
    SAV("sav", listOf("application/x-spss-sav", "application/octet-stream"), false),
    ZSAV("zsav", listOf("application/octet-stream"), false),
    DTA("dta", listOf("application/x-stata-dta", "application/octet-stream"), false),
    XLSX("xlsx", listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"), false),
    XLS("xls", listOf("application/vnd.ms-excel"), false),
    ODS("ods", listOf("application/vnd.oasis.opendocument.spreadsheet"), false),
    ;

    companion object {
        /** Android SAF filter allowing custom statistical extensions (.omv/.sav/.dta) alongside CSV/XLSX. */
        val SAF_OPEN_MIME_TYPES: Array<String> = arrayOf("*/*")
        const val SAF_EXPORT_OMV_MIME_TYPE: String = "application/octet-stream"

        fun fromFileName(fileName: String): JamoviDocumentFormat? {
            val clean = fileName.substringAfterLast('/').substringAfterLast('\\')
            val ext = clean.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { it.extension == ext }
        }

        fun isSupportedFileName(fileName: String): Boolean =
            fromFileName(fileName) != null

        fun ensureOmvFileName(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "jamovi-project" }
            return if (base.lowercase().endsWith(".omv")) base else "$base.omv"
        }

        fun stripExtension(fileName: String): String {
            val clean = fileName.substringAfterLast('/').substringAfterLast('\\')
            val dot = clean.lastIndexOf('.')
            return if (dot > 0) clean.substring(0, dot) else clean
        }
    }
}

data class PickedDocument(
    val fileName: String,
    val bytes: ByteArray,
    val mimeType: String? = null,
    val sourceUriString: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PickedDocument &&
                fileName == other.fileName &&
                mimeType == other.mimeType &&
                sourceUriString == other.sourceUriString &&
                bytes.contentEquals(other.bytes)
            )

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + (mimeType?.hashCode() ?: 0)
        result = 31 * result + (sourceUriString?.hashCode() ?: 0)
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}
