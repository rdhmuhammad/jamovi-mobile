package org.jamovi.mobile.shared.offline

import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ColumnType
import jamovi.coms.DataSetSchema
import jamovi.coms.VariableLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import org.jamovi.mobile.shared.datagrid.GridCell
import org.jamovi.mobile.shared.datagrid.GridCellValue
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.files.readZipEntries

data class ParsedOmvArchive(
    val title: String,
    val resultsLanguage: String,
    val schema: DataSetSchema,
    val columns: List<GridColumnMeta>,
    val rowCount: Int,
    val columnCellsByDatasetCol: Map<Int, List<GridCell>>,
    val analyses: List<AnalysisResponse>,
    val resources: Map<String, ByteArray>,
) {
    fun cellAt(datasetRow: Int, datasetCol: Int): GridCell {
        if (datasetRow < 0 || datasetRow >= rowCount) return GridCell()
        val colList = columnCellsByDatasetCol[datasetCol] ?: return GridCell()
        return colList.getOrNull(datasetRow) ?: GridCell()
    }
}

/**
 * Pure Kotlin Multiplatform reader for jamovi `.omv` ZIP archives (`JM-501`).
 *
 * Parses `metadata.json`, `xdata.json`, little-endian column-major `data.bin`, UTF-8
 * null-terminated `strings.bin`, serialized `<analysis>/analysis` Protobuf snapshots, and
 * `<analysis>/resources/<asset>` plot assets so cached documents open cleanly offline.
 */
object OmvArchiveReader {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MISSING_INT32: Int = -2147483648 // INT32_MIN in jamovi C++ / omv.py

    fun parse(
        omvBytes: ByteArray,
        fallbackTitle: String = "Cached Workbook",
    ): ParsedOmvArchive {
        val entries = readZipEntries(omvBytes)
        if (entries.isEmpty()) {
            throw IllegalArgumentException("Invalid or empty .omv archive")
        }

        val metadataRaw = entries.findEntry("metadata.json")?.decodeToString()
            ?: throw IllegalArgumentException(".omv archive does not contain metadata.json")
        val metadataObj = json.parseToJsonElement(metadataRaw) as? JsonObject
            ?: throw IllegalArgumentException("Malformed metadata.json inside .omv archive")

        val xdataObj = entries.findEntry("xdata.json")
            ?.decodeToString()
            ?.let { raw -> runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() }

        val dataSetObj = (metadataObj["dataSet"] as? JsonObject) ?: metadataObj
        val rowCount = dataSetObj.int("rowCount") ?: 0
        val title = dataSetObj.string("title")?.takeIf { it.isNotBlank() }
            ?: metadataObj.string("title")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val resultsLanguage = metadataObj.string("resultsLanguage")
            ?: dataSetObj.string("resultsLanguage")
            ?: "en"

        val fieldsArray = (dataSetObj["fields"] as? JsonArray).orEmpty()
        val columnMetas = mutableListOf<GridColumnMeta>()
        val schemaColumns = mutableListOf<DataSetSchema.ColumnSchema>()
        val stringBackedCols = hashSetOf<Int>()

        fieldsArray.forEachIndexed { idx, elem ->
            val fieldObj = elem as? JsonObject ?: return@forEachIndexed
            val colName = fieldObj.string("name")?.takeIf { it.isNotBlank() } ?: "Var ${idx + 1}"
            val id = fieldObj.int("id") ?: (idx + 1)
            val rawMeasure = fieldObj.string("measureType")
            val dataType = parseDataType(fieldObj.string("dataType"), rawMeasure)
            val measureType = parseMeasureType(rawMeasure)
            if (rawMeasure?.trim()?.equals("id", ignoreCase = true) == true) {
                stringBackedCols += idx
            }
            val colType = parseColumnType(fieldObj.string("columnType"))
            val dps = fieldObj.int("dps") ?: if (dataType == DataSetSchema.ColumnSchema.DataType.DECIMAL) 2 else 0
            val width = (fieldObj.int("width") ?: 108).coerceIn(72, 320)
            val trimLevels = fieldObj.boolean("trimLevels") ?: false
            val hidden = fieldObj.boolean("hidden") ?: false
            val active = fieldObj.boolean("active") ?: true
            val autoMeasure = fieldObj.boolean("autoMeasure") ?: true
            val filterNo = fieldObj.int("filterNo") ?: 0
            val parentId = fieldObj.int("parentId") ?: 0
            val transformId = fieldObj.int("transform") ?: 0
            val description = fieldObj.string("description").orEmpty()
            val importName = fieldObj.string("importName").orEmpty()
            val formula = fieldObj.string("formula").orEmpty()
            val formulaMessage = fieldObj.string("formulaMessage").orEmpty()

            val levels = extractLevels(fieldObj, xdataObj?.get(colName) as? JsonObject)
            val hasLevels = (fieldObj.boolean("hasLevels") ?: false) || levels.isNotEmpty()
            val levelsMap = levels.associateBy { it.value_ }

            schemaColumns += DataSetSchema.ColumnSchema(
                id = id,
                index = idx,
                name = colName,
                columnType = colType,
                dataType = dataType,
                measureType = measureType,
                width = width,
                dps = dps,
                hidden = hidden,
                active = active,
                autoMeasure = autoMeasure,
                filterNo = filterNo,
                description = description,
                trimLevels = trimLevels,
                hasLevels = hasLevels,
                levels = levels,
                formula = formula,
                formulaMessage = formulaMessage,
                importName = importName,
                transform = transformId,
                parentId = parentId,
            )

            columnMetas += GridColumnMeta(
                id = id,
                datasetIndex = idx,
                displayIndex = if (hidden) -1 else idx,
                name = colName,
                columnType = colType,
                dataType = dataType,
                measureType = measureType,
                widthDp = width,
                dps = dps,
                hidden = hidden,
                active = active,
                autoMeasure = autoMeasure,
                filterNo = filterNo,
                description = description,
                trimLevels = trimLevels,
                hasLevels = hasLevels,
                orderedLevels = levels,
                levelsByValue = levelsMap,
                formula = formula,
                formulaMessage = formulaMessage,
                importName = importName,
                transform = transformId,
                parentId = parentId,
            )
        }

        val dataBin = entries.findEntry("data.bin") ?: ByteArray(0)
        val stringsBin = entries.findEntry("strings.bin") ?: ByteArray(0)
        val columnCells = decodeDataBin(
            rowCount = rowCount,
            columns = columnMetas,
            stringBackedCols = stringBackedCols,
            dataBin = dataBin,
            stringsBin = stringsBin,
        )

        val schema = DataSetSchema(
            rowCount = rowCount,
            vRowCount = rowCount,
            rowCountExFiltered = rowCount,
            columnCount = columnMetas.size,
            filtersVisible = true,
            columns = schemaColumns,
        )

        val analyses = entries.entries
            .filter { (path, bytes) ->
                val clean = path.replace('\\', '/').trimStart('/')
                bytes.isNotEmpty() &&
                    !clean.startsWith("__MACOSX") &&
                    (clean == "analysis" || clean.endsWith("/analysis"))
            }
            .sortedBy { (path, _) -> path }
            .mapNotNull { (path, bytes) ->
                runCatching { AnalysisResponse.ADAPTER.decode(bytes) }
                    .getOrNull()
                    ?.takeIf { !(it.ns == "jmv" && (it.name == "empty" || it.name == "weights")) }
                    ?.let { resp ->
                        val cleanDir = path.replace('\\', '/').substringBeforeLast('/', "")
                        val inferredId = if (resp.analysisId > 0) resp.analysisId else parseLeadingInt(cleanDir)
                        resp.copy(
                            analysisId = if (inferredId > 0) inferredId else resp.analysisId,
                            status = if (resp.status == AnalysisStatus.ANALYSIS_NONE && resp.results != null) {
                                AnalysisStatus.ANALYSIS_COMPLETE
                            } else {
                                resp.status
                            },
                        )
                    }
            }

        val resources = linkedMapOf<String, ByteArray>()
        for ((rawPath, bytes) in entries) {
            if (bytes.isEmpty()) continue
            val clean = rawPath.replace('\\', '/').trimStart('/')
            if (clean.startsWith("__MACOSX")) continue
            val idx = clean.indexOf("/resources/")
            val rel = when {
                idx >= 0 -> clean.substring(idx + "/resources/".length)
                clean.startsWith("resources/") -> clean.removePrefix("resources/")
                else -> null
            }
            if (!rel.isNullOrBlank()) {
                resources[rel] = bytes
            }
        }

        return ParsedOmvArchive(
            title = title,
            resultsLanguage = resultsLanguage,
            schema = schema,
            columns = columnMetas,
            rowCount = rowCount,
            columnCellsByDatasetCol = columnCells,
            analyses = analyses,
            resources = resources,
        )
    }

    private fun decodeDataBin(
        rowCount: Int,
        columns: List<GridColumnMeta>,
        stringBackedCols: Set<Int>,
        dataBin: ByteArray,
        stringsBin: ByteArray,
    ): Map<Int, List<GridCell>> {
        val result = linkedMapOf<Int, List<GridCell>>()
        if (rowCount <= 0 || columns.isEmpty() || dataBin.isEmpty()) {
            return result
        }

        var cursor = 0
        for (col in columns) {
            val cells = ArrayList<GridCell>(rowCount)
            val usesStrings = col.datasetIndex in stringBackedCols

            when {
                col.dataType == DataSetSchema.ColumnSchema.DataType.DECIMAL -> {
                    for (r in 0 until rowCount) {
                        if (cursor + 8 <= dataBin.size) {
                            val d = readLittleEndianDouble(dataBin, cursor)
                            cursor += 8
                            val cellValue = if (d.isNaN()) {
                                GridCellValue.Empty
                            } else {
                                GridCellValue.DecimalVal(d, dps = col.dps)
                            }
                            cells += GridCell(value = cellValue, isLoaded = true)
                        } else {
                            cells += GridCell(value = GridCellValue.Empty, isLoaded = true)
                        }
                    }
                }

                usesStrings -> {
                    for (r in 0 until rowCount) {
                        if (cursor + 4 <= dataBin.size) {
                            val strOffset = readLittleEndianInt(dataBin, cursor)
                            cursor += 4
                            val cellValue = if (strOffset == MISSING_INT32 || strOffset < 0 || strOffset >= stringsBin.size) {
                                GridCellValue.Empty
                            } else {
                                GridCellValue.TextVal(readNullTerminatedUtf8(stringsBin, strOffset))
                            }
                            cells += GridCell(value = cellValue, isLoaded = true)
                        } else {
                            cells += GridCell(value = GridCellValue.Empty, isLoaded = true)
                        }
                    }
                }

                else -> {
                    for (r in 0 until rowCount) {
                        if (cursor + 4 <= dataBin.size) {
                            val v = readLittleEndianInt(dataBin, cursor)
                            cursor += 4
                            val cellValue = if (v == MISSING_INT32) {
                                GridCellValue.Empty
                            } else {
                                val label = col.levelsByValue[v]?.label
                                GridCellValue.IntVal(v, levelLabel = label)
                            }
                            cells += GridCell(value = cellValue, isLoaded = true)
                        } else {
                            cells += GridCell(value = GridCellValue.Empty, isLoaded = true)
                        }
                    }
                }
            }
            result[col.datasetIndex] = cells
        }
        return result
    }

    private fun extractLevels(
        fieldObj: JsonObject,
        xdataColObj: JsonObject?,
    ): List<VariableLevel> {
        val out = mutableListOf<VariableLevel>()
        val labelsArray = (xdataColObj?.get("labels") as? JsonArray)
            ?: (fieldObj["levels"] as? JsonArray)
            ?: return emptyList()

        for (item in labelsArray) {
            when (item) {
                is JsonArray -> {
                    val v = (item.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: continue
                    val label = (item.getOrNull(1) as? JsonPrimitive)?.content
                        ?: (item.getOrNull(2) as? JsonPrimitive)?.content
                        ?: v.toString()
                    val treatAsMissing = (item.getOrNull(3) as? JsonPrimitive)?.booleanOrNull ?: false
                    out += VariableLevel(value_ = v, label = label, treatAsMissing = treatAsMissing)
                }
                is JsonObject -> {
                    val v = item.int("value") ?: item.int("value_") ?: continue
                    val label = item.string("label") ?: v.toString()
                    val treatAsMissing = item.boolean("treatAsMissing") ?: false
                    out += VariableLevel(value_ = v, label = label, treatAsMissing = treatAsMissing)
                }
                else -> Unit
            }
        }
        return out
    }

    private fun parseDataType(
        raw: String?,
        rawMeasure: String? = null,
    ): DataSetSchema.ColumnSchema.DataType =
        when (raw?.trim()?.lowercase()) {
            "decimal", "numeric", "real", "double" -> DataSetSchema.ColumnSchema.DataType.DECIMAL
            "text", "string", "character" -> DataSetSchema.ColumnSchema.DataType.TEXT
            "integer", "int" -> DataSetSchema.ColumnSchema.DataType.INTEGER
            else -> when (rawMeasure?.trim()?.lowercase()) {
                "nominaltext", "id" -> DataSetSchema.ColumnSchema.DataType.TEXT
                "continuous" -> DataSetSchema.ColumnSchema.DataType.DECIMAL
                "nominal", "ordinal", "none", "misc" -> DataSetSchema.ColumnSchema.DataType.INTEGER
                else -> DataSetSchema.ColumnSchema.DataType.DECIMAL
            }
        }

    private fun parseMeasureType(raw: String?): DataSetSchema.MeasureType =
        when (raw?.trim()?.lowercase()) {
            "nominal" -> DataSetSchema.MeasureType.NOMINAL
            "ordinal" -> DataSetSchema.MeasureType.ORDINAL
            "continuous" -> DataSetSchema.MeasureType.CONTINUOUS
            "id", "misc", "none" -> DataSetSchema.MeasureType.NONE
            else -> DataSetSchema.MeasureType.CONTINUOUS
        }

    private fun parseColumnType(raw: String?): ColumnType =
        when (raw?.trim()?.lowercase()) {
            "computed" -> ColumnType.COMPUTED
            "recoded" -> ColumnType.RECODED
            "filter" -> ColumnType.FILTER
            "data" -> ColumnType.DATA
            else -> ColumnType.DATA
        }

    private fun readLittleEndianInt(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun readLittleEndianDouble(bytes: ByteArray, offset: Int): Double {
        var bits = 0L
        for (i in 0 until 8) {
            bits = bits or ((bytes[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return Double.fromBits(bits)
    }

    private fun readNullTerminatedUtf8(bytes: ByteArray, startOffset: Int): String {
        var end = startOffset
        while (end < bytes.size && bytes[end] != 0.toByte()) {
            end++
        }
        return if (end <= startOffset) "" else bytes.decodeToString(startOffset, end)
    }

    private fun parseLeadingInt(segment: String): Int {
        val tail = segment.substringAfterLast('/')
        val digits = tail.takeWhile { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun Map<String, ByteArray>.findEntry(exactName: String): ByteArray? =
        entries.firstOrNull { (k, _) ->
            val normalized = k.replace('\\', '/').trimStart('/')
            normalized == exactName || normalized.substringAfterLast('/') == exactName
        }?.value

    private fun JsonObject.string(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        return if (p.isString) p.content else p.doubleOrNull?.toString() ?: p.content
    }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
