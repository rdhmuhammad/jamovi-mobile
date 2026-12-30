package org.jamovi.mobile.shared.datagrid

import jamovi.coms.DataSetSchema

data class FormulaFunctionInfo(
    val name: String,
    val category: String,
    val signature: String,
    val description: String,
)

data class RecodeConditionRule(
    val condition: String,
    val outputExpr: String,
)

data class GridTransformMeta(
    val id: Int,
    val name: String,
    val description: String = "",
    val suffix: String = "",
    val measureType: DataSetSchema.MeasureType = DataSetSchema.MeasureType.NONE,
    val colourIndex: Int = 0,
    val formula: List<String> = listOf("\$source"),
    val formulaMessage: List<String> = emptyList(),
) {
    val hasError: Boolean
        get() = formulaMessage.any { it.isNotBlank() }

    fun firstErrorMessageOrNull(): String? =
        formulaMessage.firstOrNull { it.isNotBlank() }

    fun toRulesAndElse(): Pair<List<RecodeConditionRule>, String> =
        decodeTransformFormula(formula)
}

data class ComputedVariableRequest(
    val columnId: Int? = null,
    val afterDisplayCol: Int? = null,
    val name: String,
    val description: String = "",
    val formula: String,
    val measureType: DataSetSchema.MeasureType = DataSetSchema.MeasureType.NONE,
)

data class RecodedVariableRequest(
    val columnId: Int? = null,
    val afterDisplayCol: Int? = null,
    val name: String = "",
    val description: String = "",
    val sourceColumnId: Int,
    val transformId: Int? = null,
    val transformName: String = "",
    val transformSuffix: String = "",
    val measureType: DataSetSchema.MeasureType = DataSetSchema.MeasureType.NONE,
    val rules: List<RecodeConditionRule>,
    val elseExpr: String = "\$source",
)

data class FilterRuleRequest(
    val filterColumnId: Int? = null,
    val formula: String,
    val description: String = "",
    val active: Boolean = true,
)

data class DerivedVariableOutcome(
    val column: GridColumnMeta?,
    val transform: GridTransformMeta? = null,
    val formulaError: String? = null,
) {
    val hasFormulaError: Boolean
        get() = !formulaError.isNullOrBlank()
}

private val SPECIAL_VAR_NAME_REGEX = Regex("""[ ~!@#$%^&*+\-=()\[\]{};,<>?/\\]""")

/**
 * Escapes dataset column names containing whitespace or operators with backticks, matching
 * `client/main/vareditor/formulatoolbar.ts` and `server/jamovi/server/compute/parser.py`.
 */
fun escapeFormulaVariableName(variableName: String): String {
    if (variableName == "\$source") return variableName
    val trimmed = variableName.trim()
    if (trimmed.isEmpty()) return trimmed
    if (trimmed.startsWith("`") && trimmed.endsWith("`") && trimmed.length >= 2) {
        return trimmed
    }
    return if (SPECIAL_VAR_NAME_REGEX.containsMatchIn(trimmed)) {
        "`$trimmed`"
    } else {
        trimmed
    }
}

/**
 * Normalizes user-entered formulas for `jamovi.server` execution (`JM-304`).
 *
 * Jamovi's Python compute engine (`server/jamovi/server/compute/functions.py`) defines `LN(x)` and
 * `LOG10(x)` rather than `LOG(x)`. To support both R-style `LOG(x)` / `LOG(x, base)` and native
 * Jamovi `LN(x)` / `LOG10(x)` / `BOXCOX(x)` while preserving server syntax-error reporting for all
 * invalid expressions, standalone `LOG(...)` calls outside string/backtick literals are lowered to
 * `LN(...)` (or `(LN(x) / LN(base))` for 2-argument `LOG`).
 */
fun normalizeJamoviFormula(rawFormula: String): String {
    val trimmed = rawFormula.trim()
    if (trimmed.isEmpty()) return ""
    return rewriteLogCalls(trimmed)
}

private fun rewriteLogCalls(expr: String): String {
    val sb = StringBuilder(expr.length + 8)
    var i = 0
    val n = expr.length
    while (i < n) {
        val ch = expr[i]
        if (ch == '\'' || ch == '"' || ch == '`') {
            val quote = ch
            sb.append(ch)
            i++
            while (i < n) {
                val c = expr[i]
                sb.append(c)
                i++
                if (c == quote) break
            }
            continue
        }

        if (isLogIdentifierAt(expr, i)) {
            var cursor = i + 3
            while (cursor < n && expr[cursor].isWhitespace()) cursor++
            if (cursor < n && expr[cursor] == '(') {
                val closeIdx = findMatchingCloseParen(expr, cursor)
                if (closeIdx > cursor) {
                    val innerRaw = expr.substring(cursor + 1, closeIdx)
                    val args = splitTopLevelArgs(innerRaw).map { rewriteLogCalls(it.trim()) }
                    if (args.size == 2 && args[0].isNotEmpty() && args[1].isNotEmpty()) {
                        sb.append("(LN(").append(args[0]).append(") / LN(").append(args[1]).append("))")
                    } else {
                        sb.append("LN(").append(args.joinToString(", ")).append(")")
                    }
                    i = closeIdx + 1
                    continue
                }
            }
        }

        sb.append(ch)
        i++
    }
    return sb.toString()
}

private fun isLogIdentifierAt(text: String, index: Int): Boolean {
    if (index + 3 > text.length) return false
    if (!text.regionMatches(index, "LOG", 0, 3, ignoreCase = true)) return false
    if (index > 0) {
        val prev = text[index - 1]
        if (prev.isLetterOrDigit() || prev == '_' || prev == '$') return false
    }
    if (index + 3 < text.length) {
        val next = text[index + 3]
        if (next.isLetterOrDigit() || next == '_') return false
    }
    return true
}

private fun findMatchingCloseParen(text: String, openParenIndex: Int): Int {
    var depth = 0
    var i = openParenIndex
    var quote: Char? = null
    while (i < text.length) {
        val c = text[i]
        if (quote != null) {
            if (c == quote) quote = null
        } else {
            when (c) {
                '\'', '"', '`' -> quote = c
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        i++
    }
    return -1
}

private fun splitTopLevelArgs(inner: String): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    var quote: Char? = null
    var start = 0
    for (i in inner.indices) {
        val c = inner[i]
        if (quote != null) {
            if (c == quote) quote = null
        } else {
            when (c) {
                '\'', '"', '`' -> quote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth > 0) depth--
                ',' -> if (depth == 0) {
                    parts += inner.substring(start, i)
                    start = i + 1
                }
            }
        }
    }
    parts += inner.substring(start)
    return parts
}

/**
 * Strips an optional leading `$source` prefix from a recode condition because
 * `server/jamovi/server/transform.py` (`_parse_cond`) automatically prepends `$source `.
 */
fun normalizeRecodeCondition(rawCondition: String): String {
    val trimmed = rawCondition.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("\$source", ignoreCase = true)) {
        trimmed.substring("\$source".length).trim()
    } else {
        trimmed
    }
}

/**
 * Encodes recode `if/use` rules + `else` expression into Jamovi `TransformSchema.formula`
 * (`[cond_0, then_0, cond_1, then_1, ..., else_expr]`).
 */
fun encodeTransformFormula(
    rules: List<RecodeConditionRule>,
    elseExpr: String = "\$source",
): List<String> {
    val out = ArrayList<String>(rules.size * 2 + 1)
    for (rule in rules) {
        val cond = normalizeRecodeCondition(rule.condition)
        val thenVal = normalizeJamoviFormula(rule.outputExpr)
        if (cond.isEmpty() && thenVal.isEmpty()) continue
        out += cond
        out += thenVal
    }
    out += normalizeJamoviFormula(elseExpr).ifEmpty { "NA" }
    return out
}

fun decodeTransformFormula(formula: List<String>): Pair<List<RecodeConditionRule>, String> {
    if (formula.isEmpty()) {
        return emptyList<RecodeConditionRule>() to "\$source"
    }
    val rules = mutableListOf<RecodeConditionRule>()
    var i = 0
    while (i + 1 < formula.size - 1) {
        rules += RecodeConditionRule(
            condition = formula[i],
            outputExpr = formula[i + 1],
        )
        i += 2
    }
    val elseExpr = formula.lastOrNull()?.ifBlank { "\$source" } ?: "\$source"
    return rules to elseExpr
}

/**
 * Catalog of Jamovi server-evaluated compute functions (`server/jamovi/server/compute/functions.py`
 * and `transfudgifier.py`).
 */
object JamoviFormulaCatalog {
    val categories: List<String> = listOf(
        "Math",
        "Statistical",
        "Logical",
        "Text",
        "Date / Time",
        "Reference",
        "Misc",
        "Simulation",
    )

    val functions: List<FormulaFunctionInfo> = listOf(
        // Math
        FormulaFunctionInfo("ABS", "Math", "ABS(number)", "Absolute value of a number."),
        FormulaFunctionInfo("EXP", "Math", "EXP(number)", "Exponential e^x."),
        FormulaFunctionInfo("LN", "Math", "LN(number)", "Natural logarithm (base e)."),
        FormulaFunctionInfo("LOG", "Math", "LOG(number[, base])", "Natural log (or log with base; lowered to LN)."),
        FormulaFunctionInfo("LOG10", "Math", "LOG10(number)", "Base-10 logarithm."),
        FormulaFunctionInfo("SQRT", "Math", "SQRT(number)", "Square root of a number."),
        // Statistical
        FormulaFunctionInfo("BOXCOX", "Statistical", "BOXCOX(variable[, lambda])", "Box-Cox power transformation (auto-estimates MLE lambda by default)."),
        FormulaFunctionInfo("Z", "Statistical", "Z(variable[, group_by])", "Standardized Z-score (x - VMEAN) / VSTDEV."),
        FormulaFunctionInfo("SCALE", "Statistical", "SCALE(variable[, group_by])", "Normalized Z-score alias."),
        FormulaFunctionInfo("ABSZ", "Statistical", "ABSZ(variable[, group_by])", "Absolute Z-score ABS(Z(variable))."),
        FormulaFunctionInfo("MAXABSZ", "Statistical", "MAXABSZ(var1, var2, ...)", "Maximum absolute Z-score across variables."),
        FormulaFunctionInfo("IQR", "Statistical", "IQR(variable)", "Outlier distance outside [Q1, Q3] in IQR units (0 inside box)."),
        FormulaFunctionInfo("ABSIQR", "Statistical", "ABSIQR(variable)", "Absolute IQR outlier score."),
        FormulaFunctionInfo("MAXABSIQR", "Statistical", "MAXABSIQR(var1, var2, ...)", "Maximum absolute IQR outlier score across variables."),
        FormulaFunctionInfo("MEAN", "Statistical", "MEAN(x1, x2, ...[, ignore_missing=1])", "Row-wise mean across values."),
        FormulaFunctionInfo("SUM", "Statistical", "SUM(x1, x2, ...[, ignore_missing=1])", "Row-wise sum across values."),
        FormulaFunctionInfo("STDEV", "Statistical", "STDEV(x1, x2, ...[, ignore_missing=1])", "Row-wise sample standard deviation."),
        FormulaFunctionInfo("VAR", "Statistical", "VAR(x1, x2, ...[, ignore_missing=1])", "Row-wise sample variance."),
        FormulaFunctionInfo("MIN", "Statistical", "MIN(x1, x2, ...)", "Row-wise minimum across non-missing values."),
        FormulaFunctionInfo("MAX", "Statistical", "MAX(x1, x2, ...)", "Row-wise maximum across non-missing values."),
        FormulaFunctionInfo("ROUND", "Statistical", "ROUND(value[, digits=0])", "Round number to specified decimal digits."),
        FormulaFunctionInfo("FLOOR", "Statistical", "FLOOR(value)", "Round down to integer."),
        FormulaFunctionInfo("CEILING", "Statistical", "CEILING(value)", "Round up to integer."),
        FormulaFunctionInfo("RANK", "Statistical", "RANK(variable[, group_by])", "Rank observations within column."),
        FormulaFunctionInfo("Q1", "Statistical", "Q1(variable[, group_by])", "Column 25th percentile."),
        FormulaFunctionInfo("Q3", "Statistical", "Q3(variable[, group_by])", "Column 75th percentile."),
        FormulaFunctionInfo("VMEAN", "Statistical", "VMEAN(variable[, group_by])", "Column mean."),
        FormulaFunctionInfo("VMED", "Statistical", "VMED(variable[, group_by])", "Column median."),
        FormulaFunctionInfo("VMODE", "Statistical", "VMODE(variable[, group_by])", "Column mode."),
        FormulaFunctionInfo("VSUM", "Statistical", "VSUM(variable[, group_by])", "Column sum."),
        FormulaFunctionInfo("VSTDEV", "Statistical", "VSTDEV(variable[, group_by])", "Column standard deviation."),
        FormulaFunctionInfo("VVAR", "Statistical", "VVAR(variable[, group_by])", "Column variance."),
        FormulaFunctionInfo("VSE", "Statistical", "VSE(variable[, group_by])", "Column standard error of the mean."),
        FormulaFunctionInfo("VMAD", "Statistical", "VMAD(variable[, group_by])", "Column median absolute deviation."),
        FormulaFunctionInfo("VMADR", "Statistical", "VMADR(variable[, group_by])", "Scaled MAD (1.4826 * VMAD)."),
        FormulaFunctionInfo("VMIN", "Statistical", "VMIN(variable[, group_by])", "Column minimum."),
        FormulaFunctionInfo("VMAX", "Statistical", "VMAX(variable[, group_by])", "Column maximum."),
        FormulaFunctionInfo("VN", "Statistical", "VN(variable[, group_by])", "Count of non-missing cases in column."),
        // Logical
        FormulaFunctionInfo("IF", "Logical", "IF(condition, true_val, false_val)", "Conditional value selection."),
        FormulaFunctionInfo("IFMISS", "Logical", "IFMISS(variable, if_missing, else_val)", "Fallback value when variable is missing."),
        FormulaFunctionInfo("NOT", "Logical", "NOT(value)", "Logical negation (1 if false, 0 if true)."),
        // Text
        FormulaFunctionInfo("CONTAINS", "Text", "CONTAINS(needle, haystack)", "Returns 1 if needle substring is in haystack."),
        FormulaFunctionInfo("SPLIT", "Text", "SPLIT(text[, sep=',', piece])", "Split text by delimiter and extract piece."),
        FormulaFunctionInfo("TEXT", "Text", "TEXT(value)", "Convert value to text."),
        FormulaFunctionInfo("VALUE", "Text", "VALUE(text)", "Parse numeric value from text."),
        // Date / Time
        FormulaFunctionInfo("DATEVALUE", "Date / Time", "DATEVALUE(text[, fmt='%Y-%m-%d'])", "Days since 1970-01-01 from formatted date."),
        FormulaFunctionInfo("DATE", "Date / Time", "DATE(days[, fmt='%Y-%m-%d'])", "Format days since 1970-01-01 as date string."),
        // Reference
        FormulaFunctionInfo("HLOOKUP", "Reference", "HLOOKUP(index, v1, v2, ...)", "1-based lookup among argument values."),
        FormulaFunctionInfo("MATCH", "Reference", "MATCH(needle, v1, v2, ...)", "1-based index of needle among values."),
        // Misc
        FormulaFunctionInfo("COUNT", "Misc", "COUNT(v1, v2, ...)", "Count non-missing values in row."),
        FormulaFunctionInfo("FILTER", "Misc", "FILTER(variable, condition)", "Return variable value when condition holds, else missing."),
        FormulaFunctionInfo("INT", "Misc", "INT(value)", "Truncate numeric/text value to integer."),
        FormulaFunctionInfo("OFFSET", "Misc", "OFFSET(variable, row_offset)", "Lead/lag value shifted by row_offset."),
        FormulaFunctionInfo("ROW", "Misc", "ROW()", "1-based row number."),
        FormulaFunctionInfo("NOTROW", "Misc", "NOTROW(r1, r2, ...)", "1 except on specified 1-based row numbers."),
        FormulaFunctionInfo("SAMPLE", "Misc", "SAMPLE(variable, n[, otherwise])", "Random sample of n rows from column."),
        FormulaFunctionInfo("VROWS", "Misc", "VROWS(variable[, group_by])", "Total number of rows in column."),
        // Simulation
        FormulaFunctionInfo("NORM", "Simulation", "NORM([mu=0, sd=1])", "Draw normal random variate."),
        FormulaFunctionInfo("UNIF", "Simulation", "UNIF([low=0, high=1])", "Draw uniform random variate."),
        FormulaFunctionInfo("BETA", "Simulation", "BETA([alpha=1, beta=1])", "Draw Beta random variate."),
        FormulaFunctionInfo("GAMMA", "Simulation", "GAMMA([alpha=1, beta=1])", "Draw Gamma random variate."),
    )

    fun byCategory(category: String): List<FormulaFunctionInfo> =
        functions.filter { it.category == category }
}
