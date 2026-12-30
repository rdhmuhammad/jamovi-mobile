package org.jamovi.mobile.shared.results

import jamovi.coms.AnalysisStatus
import jamovi.coms.Authors
import jamovi.coms.Reference
import jamovi.coms.ResultsArray
import jamovi.coms.ResultsCell
import jamovi.coms.ResultsColumn
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsNotice
import jamovi.coms.ResultsTable
import jamovi.coms.Sort
import jamovi.coms.Visible
import org.jamovi.mobile.shared.analysis.ActiveAnalysisItem
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

data class NumberFormatSettings(
    val numberType: String = "sf",
    val numberPrecision: Int = 3,
    val pValueType: String = "dp",
    val pValuePrecision: Int = 3,
    val decimalSeparator: String = ".",
    val minNonScientific: Double = 1e-3,
    val maxNonScientific: Double = 1e6,
)

data class ColumnFormatSpec(
    val dp: Int,
    val expWidth: Int,
    val formats: Set<String>,
    val sf: Int,
    val maxNS: Double,
    val minNS: Double,
    val type: String,
    val leadingZero: Boolean,
    val decimalSeparator: String,
)

object JamoviResultsFormatter {

    val SUPSCRIPTS: List<String> = listOf(
        "\u1D43", "\u1D47", "\u1D48", "\u1D49", "\u1DA0", "\u1D4D", "\u02B0", "\u2071",
        "\u02B2", "\u1D4F", "\u02E1", "\u1D50", "\u207F", "\u1D52", "\u1D56", "\u02B3", "\u02E2",
        "\u1D57", "\u1D58", "\u1D5B", "\u02B7", "\u02E3", "\u02B8", "\u1DBB",
    )

    const val FORMAT_BEGIN_GROUP = 1
    const val FORMAT_END_GROUP = 2
    const val FORMAT_NEGATIVE = 4
    const val FORMAT_INDENTED = 8

    fun footnoteSuperscript(index: Int): String =
        SUPSCRIPTS.getOrElse(index) { "(${index + 1})" }

    /**
     * Port of `determFormat` in `client/common/formatting.ts`.
     */
    fun determineColumnFormat(
        values: List<Double>,
        columnType: String,
        rawFormat: String,
        settings: NumberFormatSettings = NumberFormatSettings(),
    ): ColumnFormatSpec {
        val formats = rawFormat.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        var minNS = settings.minNonScientific
        var maxNS = settings.maxNonScientific
        var minAbsNS = Double.POSITIVE_INFINITY
        var maxAbsExpnt = Double.NEGATIVE_INFINITY

        for (rawVal in values) {
            if (rawVal.isNaN()) continue
            val value = if ("log10" in formats) 10.0.pow(rawVal) else rawVal
            val absValue = abs(value)
            if (absValue in minNS..maxNS) {
                if (absValue != 0.0 && absValue.isFinite() && absValue < minAbsNS) {
                    minAbsNS = absValue
                }
            } else if (absValue != 0.0 && absValue.isFinite()) {
                val exponent = log10(absValue).toInt()
                val absExp = abs(exponent).toDouble()
                if (absExp != 0.0 && absExp.isFinite() && absExp > maxAbsExpnt) {
                    maxAbsExpnt = absExp
                }
            }
        }

        var t = settings.numberType
        var n = settings.numberPrecision
        var lz = true
        if ("pvalue" in formats) {
            t = settings.pValueType
            n = settings.pValuePrecision
            lz = false
        }

        val dp: Int
        val sf: Int
        if (t == "dp" && "pvalue" in formats) {
            dp = n
            sf = n
            maxNS = Double.POSITIVE_INFINITY
            minNS = Double.NEGATIVE_INFINITY
        } else if ("pvalue" !in formats && ("zto" in formats || "pc" in formats)) {
            dp = n
            sf = n
            maxNS = Double.POSITIVE_INFINITY
            minNS = Double.NEGATIVE_INFINITY
        } else if (t == "sf") {
            sf = n
            dp = when {
                columnType == "integer" -> 0
                !minAbsNS.isFinite() || minAbsNS == 0.0 -> max(0, n - 1)
                else -> max(0, n - 1 - floor(log10(minAbsNS)).toInt())
            }
        } else {
            maxNS = Double.POSITIVE_INFINITY
            minNS = Double.NEGATIVE_INFINITY
            dp = if (columnType == "integer") 0 else n
            sf = n + 1
        }

        val expw = if (maxAbsExpnt.isFinite() && maxAbsExpnt > 0.0) {
            log10(maxAbsExpnt).toInt() + 1
        } else {
            0
        }

        return ColumnFormatSpec(
            dp = dp,
            expWidth = expw,
            formats = formats,
            sf = sf,
            maxNS = maxNS,
            minNS = minNS,
            type = t,
            leadingZero = lz,
            decimalSeparator = settings.decimalSeparator,
        )
    }

    /**
     * Port of `format` in `client/common/formatting.ts` + mathematical minus (`\u2212`) from `table.ts`.
     */
    fun formatNumber(
        rawValue: Double,
        fmt: ColumnFormatSpec,
        useUnicodeMinus: Boolean = true,
    ): String {
        if (rawValue.isNaN()) return "NaN"
        if (!rawValue.isFinite()) {
            val inf = if (rawValue > 0) "Inf" else "-Inf"
            return if (useUnicodeMinus) inf.replace('-', '\u2212') else inf
        }

        val value = if ("log10" in fmt.formats) 10.0.pow(rawValue) else rawValue
        if (!value.isFinite()) {
            val inf = if (value > 0) "Inf" else "-Inf"
            return if (useUnicodeMinus) inf.replace('-', '\u2212') else inf
        }

        val formatted = when {
            fmt.type == "dp" && "pvalue" in fmt.formats && value < 10.0.pow(-fmt.dp) -> {
                val threshold = toFixedDecimal(10.0.pow(-fmt.dp), fmt.dp)
                    .replace(".", fmt.decimalSeparator)
                    .removePrefix("0")
                "<\u2009$threshold"
            }
            "pc" in fmt.formats -> {
                val pct = toFixedDecimal(100.0 * value, max(0, fmt.dp - 2))
                    .replace(".", fmt.decimalSeparator)
                "$pct\u2009%"
            }
            value == 0.0 || (abs(value) >= fmt.minNS && abs(value) <= fmt.maxNS) -> {
                var str = toFixedDecimal(value, fmt.dp)
                if (!fmt.leadingZero && str.startsWith("0.")) {
                    str = str.substring(1)
                } else if (!fmt.leadingZero && str.startsWith("-0.")) {
                    str = "-" + str.substring(2)
                }
                str.replace(".", fmt.decimalSeparator)
            }
            else -> {
                val exponent = floor(log10(abs(value))).toInt()
                val mantissa = value / 10.0.pow(exponent)
                val expSign = if (abs(value) < 1.0) "-" else "+"
                val absExp = abs(exponent)
                val digits = if (absExp == 0) 1 else (floor(log10(absExp.toDouble())).toInt() + 1)
                val padSpaces = max(0, fmt.expWidth - digits)
                val gap = " ".repeat(padSpaces)
                val mantissaStr = toFixedDecimal(mantissa, max(0, fmt.sf - 1))
                    .replace(".", fmt.decimalSeparator)
                "${mantissaStr}e$gap$expSign$absExp"
            }
        }
        return if (useUnicodeMinus) formatted.replace('-', '\u2212') else formatted
    }

    fun stripRichMarkup(raw: String): String {
        if (raw.isEmpty()) return ""
        return raw
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>\\s*<p>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", "\u00A0")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&mdash;", "\u2014")
            .replace("&ndash;", "\u2013")
            .replace("&minus;", "\u2212")
            .trim()
    }

    private fun toFixedDecimal(value: Double, dp: Int): String {
        val clampedDp = dp.coerceIn(0, 12)
        val scale = 10.0.pow(clampedDp)
        if (abs(value) * scale >= 4.5e18) return value.toString()
        val scaled = (value * scale).roundToLong()
        val sign = if (scaled < 0L) "-" else ""
        val absScaled = abs(scaled)
        if (clampedDp == 0) return "$sign$absScaled"
        val factor = scale.toLong()
        val whole = absScaled / factor
        val frac = (absScaled % factor).toString().padStart(clampedDp, '0')
        return "$sign$whole.$frac"
    }
}

data class HydratedSuperHeaderCell(
    val title: String,
    val colSpan: Int,
)

data class HydratedHeaderCell(
    val name: String,
    val title: String,
    val columnType: String,
    val isNarrow: Boolean,
    val isNumeric: Boolean,
    val sortable: Boolean,
)

data class HydratedBodyCell(
    val text: String,
    val superscripts: String = "",
    val isNumeric: Boolean = false,
    val isRowHeader: Boolean = false,
    val isNegativeHighlight: Boolean = false,
    val isIndented: Boolean = false,
    val beginGroup: Boolean = false,
    val endGroup: Boolean = false,
    val combineBelow: Boolean = false,
) {
    val fullDisplayText: String
        get() = if (superscripts.isNotEmpty() && text.isNotEmpty()) "$text $superscripts" else "$text$superscripts"
}

data class HydratedTableFootnote(
    val symbol: String,
    val text: String,
)

data class HydratedResultsTable(
    val name: String,
    val title: String,
    val status: AnalysisStatus,
    val superHeaders: List<HydratedSuperHeaderCell>,
    val headers: List<HydratedHeaderCell>,
    val rows: List<List<HydratedBodyCell>>,
    val columnWidthsDp: List<Int>,
    val notes: List<String>,
    val footnotes: List<HydratedTableFootnote>,
    val citationNumbers: List<Int>,
    val sortSelected: Sort? = null,
)

data class HydratedReferenceEntry(
    val number: Int,
    val key: String,
    val moduleNs: String,
    val formattedApaText: String,
    val url: String = "",
)

/**
 * Resolves APA references and `[1]`, `[2]` citation numbers matching `client/main/references.ts`.
 */
object ApaReferenceRegistry {

    val JAMOVI_REF = Reference(
        name = "jamovi",
        type = "software",
        authors = Authors(complete = "The jamovi project"),
        year = 2026,
        title = "jamovi",
        publisher = "(Version 28) [Computer Software]. Retrieved from https://www.jamovi.org",
        url = "https://www.jamovi.org",
    )

    val R_REF = Reference(
        name = "R",
        type = "software",
        authors = Authors(complete = "R Core Team"),
        year = 2026,
        title = "R: A Language and environment for statistical computing",
        publisher = "(Version 4.6) [Computer software]. Retrieved from https://cran.r-project.org",
        url = "https://cran.r-project.org",
    )

    fun formatApaReference(ref: Reference): String {
        val authors = ref.authors?.complete?.trim().orEmpty().ifEmpty { ref.name }
        val year = ref.year2.ifBlank { if (ref.year > 0) ref.year.toString() else "n.d." }
        val title = JamoviResultsFormatter.stripRichMarkup(ref.title)
        var pub = JamoviResultsFormatter.stripRichMarkup(ref.publisher).trimEnd('.')
        if (ref.url.isNotBlank() && !pub.contains(ref.url)) {
            pub = if (pub.isEmpty()) ref.url else "$pub. ${ref.url}"
        }

        return if (ref.type == "article") {
            val vol = if (ref.volume.isNotBlank()) ", ${ref.volume}" else ""
            val iss = if (ref.issue.isNotBlank()) "(${ref.issue})" else ""
            val pgs = if (ref.pages.isNotBlank()) ", ${ref.pages}" else ""
            "$authors ($year). $title. $pub$vol$iss$pgs."
        } else {
            val pubPart = if (pub.isNotEmpty()) " $pub." else ""
            "$authors ($year). $title.$pubPart"
        }
    }

    data class ReferenceLookup(
        val entries: List<HydratedReferenceEntry>,
        private val numbersByNsAndName: Map<Pair<String, String>, Int>,
        private val numbersByNameFallback: Map<String, Int>,
    ) {
        fun resolveCitationNumbers(moduleNs: String, refKeys: List<String>): List<Int> {
            return refKeys.mapNotNull { key ->
                numbersByNsAndName[moduleNs to key]
                    ?: numbersByNameFallback[key]
            }.distinct().sorted()
        }
    }

    fun buildForAnalyses(analyses: List<ActiveAnalysisItem>): ReferenceLookup {
        data class Acc(
            val key: String,
            val firstNs: String,
            val text: String,
            val url: String,
            val addresses: MutableSet<Pair<String, String>>,
        )

        val ordered = mutableListOf<Acc>()
        fun register(ns: String, ref: Reference) {
            val effectiveRef = if (ref.name == "R") R_REF else ref
            val apa = formatApaReference(effectiveRef)
            val existing = ordered.firstOrNull { it.text == apa }
            if (existing != null) {
                existing.addresses += (ns to ref.name)
            } else {
                ordered += Acc(
                    key = effectiveRef.name,
                    firstNs = ns,
                    text = apa,
                    url = effectiveRef.url,
                    addresses = linkedSetOf(ns to ref.name, effectiveRef.name to effectiveRef.name),
                )
            }
        }

        register("jmv", JAMOVI_REF)
        register("R", R_REF)
        for (analysis in analyses) {
            for (ref in analysis.references) {
                register(analysis.ns, ref)
            }
        }

        val byNsAndName = HashMap<Pair<String, String>, Int>()
        val byName = HashMap<String, Int>()
        val entries = ordered.mapIndexed { idx, acc ->
            val num = idx + 1
            for ((ns, name) in acc.addresses) {
                byNsAndName[ns to name] = num
                byName.putIfAbsent(name, num)
            }
            HydratedReferenceEntry(
                number = num,
                key = acc.key,
                moduleNs = acc.firstNs,
                formattedApaText = acc.text,
                url = acc.url,
            )
        }
        return ReferenceLookup(entries, byNsAndName, byName)
    }
}

/**
 * Pure Kotlin Multiplatform port of `client/resultsview/table.ts` & `create.ts` (`JM-403`).
 */
object ResultsTableHydrator {

    fun isVisibleFlag(visible: Visible): Boolean =
        visible == Visible.DEFAULT_YES || visible == Visible.YES

    fun isElementVisible(element: ResultsElement, syntaxMode: Boolean): Boolean {
        if (element.name == "syntax" || element.syntax != null) {
            return syntaxMode && (element.syntax?.isNotBlank() == true || element.preformatted?.isNotBlank() == true)
        }
        if (element.visible == Visible.NO || element.visible == Visible.DEFAULT_NO) {
            return false
        }
        return when {
            element.group != null -> {
                element.visible == Visible.YES ||
                    element.group.elements.any { isElementVisible(it, syntaxMode) }
            }
            element.array != null -> {
                (element.array.hasHeader && element.array.header_ != null && isElementVisible(element.array.header_, syntaxMode)) ||
                    element.array.elements.any { isElementVisible(it, syntaxMode) }
            }
            element.preformatted != null -> element.preformatted.isNotBlank()
            element.text != null -> element.text.isNotBlank()
            else -> true
        }
    }

    fun hydrateTable(
        element: ResultsElement,
        table: ResultsTable,
        moduleNs: String = "jmv",
        referenceLookup: ApaReferenceRegistry.ReferenceLookup? = null,
        sortOverride: Sort? = null,
        formatSettings: NumberFormatSettings = NumberFormatSettings(),
    ): HydratedResultsTable {
        val visibleColumns = table.columns.filter { isVisibleFlag(it.visible) }
        val rawRowCount = visibleColumns.firstOrNull()?.cells?.size ?: 0
        val activeSort = sortOverride ?: table.sortSelected

        val sortPermutation: IntArray = computeSortPermutation(visibleColumns, rawRowCount, activeSort)

        val columnFormats = visibleColumns.map { col ->
            val dblValues = col.cells.mapNotNull { it.d }
            JamoviResultsFormatter.determineColumnFormat(
                values = dblValues,
                columnType = col.type,
                rawFormat = col.format,
                settings = formatSettings,
            )
        }

        val footnoteIndexMap = LinkedHashMap<String, Int>()
        val collectedFootnotes = mutableListOf<String>()

        var headers = visibleColumns.map { col ->
            val fmtTokens = col.format.split(',').map { it.trim() }
            HydratedHeaderCell(
                name = col.name,
                title = JamoviResultsFormatter.stripRichMarkup(col.title),
                columnType = col.type,
                isNarrow = "narrow" in fmtTokens,
                isNumeric = col.type != "text",
                sortable = col.sortable,
            )
        }
        var superTitles = visibleColumns.map { JamoviResultsFormatter.stripRichMarkup(it.superTitle) }

        var bodyGrid: MutableList<MutableList<HydratedBodyCell>> = MutableList(rawRowCount) { rOut ->
            val sourceRowIdx = sortPermutation[rOut]
            MutableList(visibleColumns.size) { cIdx ->
                val col = visibleColumns[cIdx]
                val cell = col.cells.getOrNull(sourceRowIdx) ?: ResultsCell()
                val supsBuilder = StringBuilder()
                for (sym in cell.symbols) {
                    supsBuilder.append(JamoviResultsFormatter.stripRichMarkup(sym))
                }
                for (fn in cell.footnotes) {
                    val cleanFn = JamoviResultsFormatter.stripRichMarkup(fn)
                    if (cleanFn.isNotEmpty()) {
                        val fnIdx = footnoteIndexMap.getOrPut(cleanFn) {
                            val next = collectedFootnotes.size
                            collectedFootnotes += cleanFn
                            next
                        }
                        supsBuilder.append(JamoviResultsFormatter.footnoteSuperscript(fnIdx))
                    }
                }

                val textValue = when {
                    cell.i != null -> cell.i.toString()
                    cell.d != null -> JamoviResultsFormatter.formatNumber(cell.d, columnFormats[cIdx])
                    cell.s != null -> JamoviResultsFormatter.stripRichMarkup(cell.s)
                    cell.o != null -> when (cell.o) {
                        ResultsCell.Other.MISSING -> if (col.type == "text") "" else "."
                        ResultsCell.Other.NOT_A_NUMBER -> "NaN"
                    }
                    else -> ""
                }

                HydratedBodyCell(
                    text = textValue,
                    superscripts = supsBuilder.toString(),
                    isNumeric = col.type != "text",
                    isNegativeHighlight = (cell.format and JamoviResultsFormatter.FORMAT_NEGATIVE) != 0,
                    isIndented = (cell.format and JamoviResultsFormatter.FORMAT_INDENTED) != 0,
                    beginGroup = (cell.format and JamoviResultsFormatter.FORMAT_BEGIN_GROUP) != 0,
                    endGroup = (cell.format and JamoviResultsFormatter.FORMAT_END_GROUP) != 0,
                    combineBelow = col.combineBelow,
                )
            }
        }

        // Apply `[...]` column folding matching `table.ts` lines 529-608 (e.g. `stat[stud]` + `stat[welch]`)
        val rowPlan = LinkedHashMap<String, MutableList<Int>>()
        var nFolds = 1
        visibleColumns.forEachIndexed { colNo, col ->
            val bracketIdx = col.name.indexOf('[')
            val foldedName = if (bracketIdx != -1) col.name.substring(0, bracketIdx) else col.name
            val folds = rowPlan.getOrPut(foldedName) { mutableListOf() }
            folds += colNo
            nFolds = max(nFolds, folds.size)
        }

        if (nFolds > 1 && rowPlan.isNotEmpty()) {
            val foldedNames = rowPlan.keys.toList()
            val newColCount = foldedNames.size
            val newRowCount = rawRowCount * nFolds

            val foldedHeaders = foldedNames.map { fName ->
                val firstColIdx = rowPlan.getValue(fName).first()
                headers[firstColIdx]
            }
            val foldedSuper = foldedNames.map { fName ->
                val firstColIdx = rowPlan.getValue(fName).first()
                superTitles[firstColIdx]
            }
            val foldedBody = MutableList(newRowCount) {
                MutableList(newColCount) { HydratedBodyCell(text = "") }
            }

            for (r in 0 until rawRowCount) {
                for (c in 0 until newColCount) {
                    val indices = rowPlan.getValue(foldedNames[c])
                    for (fold in indices.indices) {
                        val origCol = indices[fold]
                        val origCell = bodyGrid[r][origCol]
                        foldedBody[r * nFolds + fold][c] = if (fold == 0) {
                            origCell.copy(beginGroup = true)
                        } else {
                            origCell
                        }
                    }
                }
            }
            headers = foldedHeaders
            superTitles = foldedSuper
            bodyGrid = foldedBody
        }

        // Propagate first-column `beginGroup` across the entire row (`table.ts` lines 610-620)
        for (r in bodyGrid.indices) {
            val row = bodyGrid[r]
            if (row.firstOrNull()?.beginGroup == true) {
                for (c in 1 until row.size) {
                    row[c] = row[c].copy(beginGroup = true)
                }
            }
        }

        // Suppress repeated values down `combineBelow` columns (`table.ts` lines 622-644)
        if (bodyGrid.size > 1 && headers.isNotEmpty()) {
            for (c in headers.indices) {
                val isCombine = bodyGrid.firstOrNull()?.getOrNull(c)?.combineBelow == true
                if (!isCombine) continue
                var lastVal: String? = null
                for (r in bodyGrid.indices) {
                    val cell = bodyGrid[r][c]
                    if (cell.text == lastVal) {
                        bodyGrid[r][c] = cell.copy(text = "", superscripts = "")
                    } else {
                        lastVal = cell.text
                    }
                }
            }
        }

        // Optional row/column transpose (`swapRowsColumns`, `table.ts` lines 646-672)
        if (table.swapRowsColumns && headers.isNotEmpty() && bodyGrid.isNotEmpty()) {
            val swappedHeaders = buildList {
                add(headers[0])
                for (r in bodyGrid.indices) {
                    val firstCell = bodyGrid[r][0]
                    add(
                        HydratedHeaderCell(
                            name = "row_$r",
                            title = firstCell.text,
                            columnType = "number",
                            isNarrow = false,
                            isNumeric = true,
                            sortable = false,
                        ),
                    )
                }
            }
            val swappedBody = MutableList(headers.size - 1) { r ->
                val oldHeader = headers[r + 1]
                MutableList(bodyGrid.size + 1) { c ->
                    if (c == 0) {
                        HydratedBodyCell(
                            text = oldHeader.title,
                            isNumeric = false,
                            isRowHeader = true,
                        )
                    } else {
                        bodyGrid[c - 1][r + 1]
                    }
                }
            }
            headers = swappedHeaders
            superTitles = List(swappedHeaders.size) { "" }
            bodyGrid = swappedBody
        }

        // Mark leading row-heading columns (`determineRowHeaderCount`)
        val rowHeaderCols = headers.takeWhile { !it.isNumeric && (it.title.isEmpty() || bodyGrid.firstOrNull()?.firstOrNull()?.combineBelow == true) }.size
        if (rowHeaderCols > 0) {
            for (r in bodyGrid.indices) {
                for (c in 0 until minOf(rowHeaderCols, bodyGrid[r].size)) {
                    bodyGrid[r][c] = bodyGrid[r][c].copy(isRowHeader = true, isNumeric = false)
                }
            }
        }

        // Span consecutive superHeaders (`table.ts` lines 674-706)
        val superHeaderSpans = if (superTitles.any { it.isNotEmpty() }) {
            val spans = mutableListOf<HydratedSuperHeaderCell>()
            var span = 1
            for (i in superTitles.indices) {
                val cur = superTitles[i]
                val next = superTitles.getOrNull(i + 1)
                if (next != null && cur == next) {
                    span++
                } else {
                    spans += HydratedSuperHeaderCell(title = cur, colSpan = span)
                    span = 1
                }
            }
            spans
        } else {
            emptyList()
        }

        // Compute responsive column widths (dp) so wide tables scroll cleanly without clipping
        val colWidthsDp = headers.indices.map { c ->
            val headerLen = headers[c].title.length + (if (headers[c].sortable) 2 else 0)
            val maxBodyLen = bodyGrid.maxOfOrNull { row ->
                val cell = row.getOrNull(c) ?: return@maxOfOrNull 0
                cell.fullDisplayText.length + (if (cell.isIndented) 2 else 0)
            } ?: 0
            val maxChars = max(headerLen, maxBodyLen)
            val baseDp = if (headers[c].isNarrow) 62 else 76
            (maxChars * 8 + 24).coerceIn(baseDp, 260)
        }

        val notes = table.notes
            .map { JamoviResultsFormatter.stripRichMarkup(it.note) }
            .filter { it.isNotEmpty() }

        val footnotes = collectedFootnotes.mapIndexed { idx, fn ->
            HydratedTableFootnote(
                symbol = JamoviResultsFormatter.footnoteSuperscript(idx),
                text = fn,
            )
        }

        val citations = referenceLookup?.resolveCitationNumbers(moduleNs, element.refs).orEmpty()

        return HydratedResultsTable(
            name = element.name,
            title = JamoviResultsFormatter.stripRichMarkup(element.title),
            status = element.status,
            superHeaders = superHeaderSpans,
            headers = headers,
            rows = bodyGrid,
            columnWidthsDp = colWidthsDp,
            notes = notes,
            footnotes = footnotes,
            citationNumbers = citations,
            sortSelected = activeSort,
        )
    }

    private fun computeSortPermutation(
        visibleColumns: List<ResultsColumn>,
        rowCount: Int,
        sort: Sort?,
    ): IntArray {
        val identity = IntArray(rowCount) { it }
        if (sort == null || sort.sortBy.isBlank() || rowCount <= 1) return identity
        val targetCol = visibleColumns.firstOrNull { it.name == sort.sortBy } ?: return identity

        val indices = (0 until rowCount).toMutableList()
        indices.sortWith { a, b ->
            val cellA = targetCol.cells.getOrNull(a)
            val cellB = targetCol.cells.getOrNull(b)
            if (targetCol.hasSortKeys) {
                (cellA?.sortKey ?: 0).compareTo(cellB?.sortKey ?: 0)
            } else {
                compareCells(cellA, cellB)
            }
        }
        if (sort.sortDesc) {
            indices.reverse()
        }
        return indices.toIntArray()
    }

    private fun compareCells(a: ResultsCell?, b: ResultsCell?): Int {
        val numA = a?.d ?: a?.i?.toDouble()
        val numB = b?.d ?: b?.i?.toDouble()
        if (numA != null && numB != null) {
            return numA.compareTo(numB)
        }
        val strA = a?.s ?: numA?.toString().orEmpty()
        val strB = b?.s ?: numB?.toString().orEmpty()
        return strA.compareTo(strB)
    }
}
