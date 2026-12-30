package org.jamovi.mobile.shared.datagrid

import jamovi.coms.ColumnType
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.SpecialValues
import jamovi.coms.VariableLevel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

data class GridTileKey(
    val tileRow: Int,
    val tileCol: Int,
)

data class GridViewport(
    val firstRow: Int,
    val lastRow: Int,
    val firstCol: Int,
    val lastCol: Int,
)

data class GridCellCoord(
    val displayRow: Int,
    val displayCol: Int,
)

data class GridSelectionRange(
    val anchorRow: Int,
    val anchorCol: Int,
    val focusRow: Int = anchorRow,
    val focusCol: Int = anchorCol,
) {
    val minRow: Int get() = min(anchorRow, focusRow)
    val maxRow: Int get() = max(anchorRow, focusRow)
    val minCol: Int get() = min(anchorCol, focusCol)
    val maxCol: Int get() = max(anchorCol, focusCol)
    val rowCount: Int get() = maxRow - minRow + 1
    val colCount: Int get() = maxCol - minCol + 1
    val isSingleCell: Boolean get() = anchorRow == focusRow && anchorCol == focusCol

    fun contains(displayRow: Int, displayCol: Int): Boolean =
        displayRow in minRow..maxRow && displayCol in minCol..maxCol

    fun expandTo(displayRow: Int, displayCol: Int): GridSelectionRange =
        copy(focusRow = displayRow, focusCol = displayCol)
}

sealed interface GridCellValue {
    data class IntVal(val value: Int, val levelLabel: String? = null) : GridCellValue
    data class DecimalVal(val value: Double, val dps: Int = 2) : GridCellValue
    data class TextVal(val value: String) : GridCellValue
    data class Special(val special: SpecialValues) : GridCellValue
    data object Empty : GridCellValue

    fun formatForDisplay(): String = when (this) {
        is IntVal -> levelLabel ?: value.toString()
        is DecimalVal -> formatDecimal(value, dps)
        is TextVal -> value
        is Special -> when (special) {
            SpecialValues.MISSING -> ""
            SpecialValues.NOT_A_NUMBER -> "NaN"
        }
        Empty -> ""
    }

    fun formatForEdit(): String = when (this) {
        is IntVal -> levelLabel ?: value.toString()
        is DecimalVal -> value.toString()
        is TextVal -> value
        is Special -> when (special) {
            SpecialValues.MISSING -> ""
            SpecialValues.NOT_A_NUMBER -> "NaN"
        }
        Empty -> ""
    }

    val isNumericAlignment: Boolean
        get() = when (this) {
            is IntVal -> levelLabel == null
            is DecimalVal -> true
            is TextVal, is Special, Empty -> false
        }
}

internal fun formatDecimal(value: Double, dps: Int): String {
    if (value.isNaN()) return "NaN"
    if (value.isInfinite()) return if (value > 0) "Inf" else "-Inf"
    val clampedDps = dps.coerceIn(0, 8)
    val scale = 10.0.pow(clampedDps)
    if (abs(value) * scale >= 4.5e18) {
        return value.toString()
    }
    val scaled = (value * scale).roundToLong()
    val sign = if (scaled < 0L) "-" else ""
    val absScaled = abs(scaled)
    if (clampedDps == 0) {
        return "$sign$absScaled"
    }
    val factor = scale.toLong()
    val whole = absScaled / factor
    val frac = (absScaled % factor).toString().padStart(clampedDps, '0')
    return "$sign$whole.$frac"
}

data class GridCell(
    val value: GridCellValue = GridCellValue.Empty,
    val isTreatAsMissing: Boolean = false,
    val isLoaded: Boolean = false,
)

data class GridColumnMeta(
    val id: Int,
    val datasetIndex: Int,
    val displayIndex: Int,
    val name: String,
    val columnType: ColumnType,
    val dataType: DataSetSchema.ColumnSchema.DataType,
    val measureType: DataSetSchema.MeasureType,
    val widthDp: Int,
    val dps: Int,
    val hidden: Boolean,
    val active: Boolean,
    val autoMeasure: Boolean = false,
    val filterNo: Int = 0,
    val description: String = "",
    val trimLevels: Boolean = true,
    val hasLevels: Boolean = false,
    val orderedLevels: List<VariableLevel> = emptyList(),
    val levelsByValue: Map<Int, VariableLevel> = emptyMap(),
    val missingValues: List<String> = emptyList(),
    val formula: String = "",
    val formulaMessage: String = "",
    val importName: String = "",
    val transform: Int = 0,
    val parentId: Int = 0,
) {
    val isComputedOrFilter: Boolean
        get() = columnType == ColumnType.COMPUTED ||
            columnType == ColumnType.RECODED ||
            columnType == ColumnType.FILTER ||
            columnType == ColumnType.OUTPUT

    val hasFormulaError: Boolean
        get() = formulaMessage.isNotBlank()
}

data class VariableUpdateRequest(
    val columnId: Int,
    val name: String,
    val description: String = "",
    val dataType: DataSetSchema.ColumnSchema.DataType,
    val measureType: DataSetSchema.MeasureType,
    val autoMeasure: Boolean = false,
    val trimLevels: Boolean = true,
    val orderedLevels: List<VariableLevel> = emptyList(),
    val missingValues: List<String> = emptyList(),
    val dps: Int = 2,
)

fun normalizeMissingValueRule(
    rawInput: String,
    dataType: DataSetSchema.ColumnSchema.DataType,
): String? {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return null
    val ops = listOf("==", "!=", "<=", ">=", "<", ">", "=")
    for (op in ops) {
        if (trimmed.startsWith(op)) {
            return if (trimmed.length > op.length) trimmed else null
        }
    }
    if (dataType == DataSetSchema.ColumnSchema.DataType.TEXT) {
        val unquoted = trimmed.removeSurrounding("'").removeSurrounding("\"")
        return "== '$unquoted'"
    }
    val numeric = parseFiniteDoubleOrNull(trimmed)
    return if (numeric != null) {
        "== $trimmed"
    } else {
        val unquoted = trimmed.removeSurrounding("'").removeSurrounding("\"")
        "== '$unquoted'"
    }
}

fun validateVariableUpdate(
    update: VariableUpdateRequest,
    existingColumns: List<GridColumnMeta>,
): String? {
    val cleanName = update.name.trim()
    if (cleanName.isEmpty()) return "Variable name cannot be blank"
    if (existingColumns.any { it.id != update.columnId && it.name == cleanName }) {
        return "A variable named '$cleanName' already exists"
    }
    if (update.dataType == DataSetSchema.ColumnSchema.DataType.TEXT &&
        update.measureType == DataSetSchema.MeasureType.CONTINUOUS
    ) {
        return "Text variables cannot be Continuous; choose Nominal or Ordinal, or change Data Type to Decimal/Integer"
    }
    return null
}

data class GridRowMeta(
    val displayRowIndex: Int,
    val datasetRowNum: Int,
    val isFilteredOut: Boolean = false,
    val isLoaded: Boolean = false,
)

data class DataGridSnapshotState(
    val instanceId: String = "",
    val title: String = "",
    val totalRows: Int = 0,
    val rawRowCount: Int = 0,
    val rowCountExFiltered: Int = 0,
    val filtersVisible: Boolean = true,
    val visibleColumns: List<GridColumnMeta> = emptyList(),
    val allColumns: List<GridColumnMeta> = emptyList(),
    val transforms: List<GridTransformMeta> = emptyList(),
    val changesCount: Int = 0,
    val changesPosition: Int = -1,
    val selection: GridSelectionRange? = null,
    val revision: Long = 0L,
    val cachedTileCount: Int = 0,
    val pendingTileFetches: Int = 0,
    val fetchedBlockCount: Int = 0,
    val isSyncing: Boolean = false,
    val lastError: String? = null,
) {
    val canUndo: Boolean get() = changesPosition > 0
    val canRedo: Boolean get() = changesPosition < (changesCount - 1)
    val filterColumns: List<GridColumnMeta>
        get() = allColumns.filter { it.columnType == ColumnType.FILTER }
    val activeFilterCount: Int
        get() = allColumns.count { it.columnType == ColumnType.FILTER && it.active }
    val dataAndDerivedColumns: List<GridColumnMeta>
        get() = (allColumns.ifEmpty { visibleColumns }).filter { it.columnType != ColumnType.FILTER && !it.hidden }
}

fun parseFiniteDoubleOrNull(raw: String): Double? {
    val direct = raw.toDoubleOrNull()
    if (direct != null && direct.isFinite()) return direct
    if (',' in raw && '.' !in raw && raw.count { it == ',' } == 1) {
        val normalized = raw.replace(',', '.').toDoubleOrNull()
        if (normalized != null && normalized.isFinite()) return normalized
    }
    return null
}

private const val JAMOVI_MISSING_INT = Int.MIN_VALUE

/**
 * Encodes user-entered cell text into a `DataSetRR.DataBlock.CellValue` honoring jamovi server
 * column typing rules (`server/jamovi/server/datasetcontroller.py`).
 */
fun parseCellValueForColumn(
    rawText: String,
    column: GridColumnMeta,
): DataSetRR.DataBlock.CellValue {
    if (column.isComputedOrFilter) {
        throw IllegalArgumentException("Cannot edit derived/filter column '${column.name}' directly")
    }
    if (rawText.isEmpty()) {
        return DataSetRR.DataBlock.CellValue(o = SpecialValues.MISSING)
    }
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) {
        return DataSetRR.DataBlock.CellValue(o = SpecialValues.MISSING)
    }

    if (column.autoMeasure) {
        val intVal = trimmed.toIntOrNull()
        if (intVal != null && intVal != JAMOVI_MISSING_INT) {
            return DataSetRR.DataBlock.CellValue(i = intVal)
        }
        val dblVal = parseFiniteDoubleOrNull(trimmed)
        if (dblVal != null) {
            return DataSetRR.DataBlock.CellValue(d = dblVal)
        }
        return DataSetRR.DataBlock.CellValue(s = rawText)
    }

    return when (column.dataType) {
        DataSetSchema.ColumnSchema.DataType.DECIMAL -> {
            val dblVal = parseFiniteDoubleOrNull(trimmed)
                ?: throw IllegalArgumentException("Enter a numeric value for decimal column '${column.name}'")
            DataSetRR.DataBlock.CellValue(d = dblVal)
        }

        DataSetSchema.ColumnSchema.DataType.INTEGER -> {
            val matchingLevel = column.levelsByValue.values.firstOrNull { it.label == rawText }
                ?: column.levelsByValue.values.firstOrNull { it.label == trimmed }
            if (matchingLevel != null) {
                return DataSetRR.DataBlock.CellValue(i = matchingLevel.value_)
            }
            val intVal = trimmed.toIntOrNull()
            if (intVal != null && intVal != JAMOVI_MISSING_INT) {
                return DataSetRR.DataBlock.CellValue(i = intVal)
            }
            if (column.measureType == DataSetSchema.MeasureType.CONTINUOUS ||
                column.measureType == DataSetSchema.MeasureType.NONE
            ) {
                throw IllegalArgumentException("Enter an integer for column '${column.name}'")
            }
            DataSetRR.DataBlock.CellValue(s = rawText)
        }

        DataSetSchema.ColumnSchema.DataType.TEXT -> DataSetRR.DataBlock.CellValue(s = rawText)

        DataSetSchema.ColumnSchema.DataType.NO_DATA_TYPE -> {
            val intVal = trimmed.toIntOrNull()
            if (intVal != null && intVal != JAMOVI_MISSING_INT) {
                return DataSetRR.DataBlock.CellValue(i = intVal)
            }
            val dblVal = parseFiniteDoubleOrNull(trimmed)
            if (dblVal != null) {
                return DataSetRR.DataBlock.CellValue(d = dblVal)
            }
            DataSetRR.DataBlock.CellValue(s = rawText)
        }
    }
}

fun normalizeClipboardTsv(clipboardText: String): String {
    val lf = clipboardText.replace("\r\n", "\n").replace('\r', '\n')
    return if (lf.endsWith("\n")) lf.dropLast(1) else lf
}

fun computeVisibleColumnWindow(
    colOffsetsDp: IntArray,
    visibleLeftDp: Float,
    visibleRightDp: Float,
    colCount: Int,
    bufferDp: Float = 120f,
): IntRange {
    if (colCount <= 0) return 0..-1
    val targetLeft = (visibleLeftDp - bufferDp).coerceAtLeast(0f)
    val targetRight = visibleRightDp + bufferDp

    var first = 0
    while (first < colCount - 1 && colOffsetsDp[first + 1].toFloat() < targetLeft) {
        first++
    }
    var last = first
    while (last < colCount - 1 && colOffsetsDp[last + 1].toFloat() < targetRight) {
        last++
    }
    return first..last
}
