package org.jamovi.mobile.shared.analysis

import jamovi.coms.ColumnType
import jamovi.coms.DataSetSchema
import org.jamovi.mobile.shared.datagrid.GridColumnMeta

/**
 * Evaluates jamovi `.u.yaml` `enable:` expressions (e.g. `(bf)`, `(meanDiff && ci)`,
 * `(box || violin || dot)`, `(postHocES:d)`, `(xAxisRangeType:manual)`, `(nFactorMethod_eigen)`).
 */
object EnableExpressionEvaluator {

    fun isEnabled(
        expression: String,
        options: Map<String, OptionValue>,
        spec: AnalysisSpec? = null,
    ): Boolean {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return true
        return runCatching {
            val tokens = tokenize(trimmed)
            if (tokens.isEmpty()) return true
            val parser = ExprParser(tokens, options, spec)
            val result = parser.parseOr()
            result
        }.getOrDefault(true)
    }

    private sealed interface Token {
        data object LParen : Token
        data object RParen : Token
        data object Not : Token
        data object And : Token
        data object Or : Token
        data object Eq : Token
        data object Neq : Token
        data object Colon : Token
        data class Ident(val text: String) : Token
        data class Str(val text: String) : Token
    }

    private fun tokenize(src: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> {
                    out += Token.LParen
                    i++
                }
                c == ')' -> {
                    out += Token.RParen
                    i++
                }
                c == ':' -> {
                    out += Token.Colon
                    i++
                }
                c == '!' && i + 1 < n && src[i + 1] == '=' -> {
                    out += Token.Neq
                    i += 2
                }
                c == '!' -> {
                    out += Token.Not
                    i++
                }
                c == '&' && i + 1 < n && src[i + 1] == '&' -> {
                    out += Token.And
                    i += 2
                }
                c == '|' && i + 1 < n && src[i + 1] == '|' -> {
                    out += Token.Or
                    i += 2
                }
                c == '=' && i + 1 < n && src[i + 1] == '=' -> {
                    out += Token.Eq
                    i += 2
                }
                c == '\'' || c == '"' -> {
                    val quote = c
                    val start = ++i
                    while (i < n && src[i] != quote) i++
                    out += Token.Str(src.substring(start, i))
                    if (i < n) i++
                }
                else -> {
                    val start = i
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '.')) {
                        i++
                    }
                    if (i == start) {
                        i++
                    } else {
                        out += Token.Ident(src.substring(start, i))
                    }
                }
            }
        }
        return out
    }

    private class ExprParser(
        private val tokens: List<Token>,
        private val options: Map<String, OptionValue>,
        private val spec: AnalysisSpec?,
    ) {
        private var pos = 0

        private fun peek(): Token? = tokens.getOrNull(pos)
        private fun consume(): Token? = tokens.getOrNull(pos++)

        fun parseOr(): Boolean {
            var left = parseAnd()
            while (peek() == Token.Or) {
                consume()
                val right = parseAnd()
                left = left || right
            }
            return left
        }

        private fun parseAnd(): Boolean {
            var left = parseUnary()
            while (peek() == Token.And) {
                consume()
                val right = parseUnary()
                left = left && right
            }
            return left
        }

        private fun parseUnary(): Boolean {
            if (peek() == Token.Not) {
                consume()
                return !parseUnary()
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Boolean {
            val tok = peek() ?: return true
            if (tok == Token.LParen) {
                consume()
                val inner = parseOr()
                if (peek() == Token.RParen) consume()
                return inner
            }
            if (tok is Token.Ident) {
                consume()
                if (tok.text.equals("true", ignoreCase = true)) return true
                if (tok.text.equals("false", ignoreCase = true)) return false

                if (peek() == Token.Colon) {
                    consume()
                    val partTok = consume()
                    val part = when (partTok) {
                        is Token.Ident -> partTok.text
                        is Token.Str -> partTok.text
                        else -> ""
                    }
                    return optionMatchesPart(options[tok.text], part)
                }

                if (peek() == Token.Eq || peek() == Token.Neq) {
                    val isEq = consume() == Token.Eq
                    val rhsTok = consume()
                    val rhs = when (rhsTok) {
                        is Token.Str -> rhsTok.text
                        is Token.Ident -> rhsTok.text
                        else -> ""
                    }
                    val eq = optionEqualsString(options[tok.text], rhs)
                    return if (isEq) eq else !eq
                }

                return resolveIdentifierTruthiness(tok.text)
            }
            consume()
            return true
        }

        private fun resolveIdentifierTruthiness(ident: String): Boolean {
            val direct = options[ident]
            if (direct != null) {
                return isTruthy(direct)
            }
            val uiControl = spec?.let { findUiNodeByName(it.uiNodes, ident) }
            if (uiControl != null && uiControl.optionName.isNotEmpty() && uiControl.optionPart.isNotEmpty()) {
                return optionMatchesPart(options[uiControl.optionName], uiControl.optionPart)
            }
            val underscoreIdx = ident.lastIndexOf('_')
            if (underscoreIdx > 0) {
                val baseName = ident.substring(0, underscoreIdx)
                val part = ident.substring(underscoreIdx + 1)
                if (baseName in options) {
                    return optionMatchesPart(options[baseName], part)
                }
            }
            return true
        }
    }

    private fun findUiNodeByName(nodes: List<UiNodeSpec>, targetName: String): UiNodeSpec? {
        for (node in nodes) {
            if (node.name == targetName) return node
            val childHit = findUiNodeByName(node.children, targetName)
            if (childHit != null) return childHit
            val tmplHit = node.template?.let { findUiNodeByName(listOf(it), targetName) }
            if (tmplHit != null) return tmplHit
        }
        return null
    }

    fun optionMatchesPart(value: OptionValue?, part: String): Boolean = when (value) {
        is OptionValue.StringVal -> value.value == part
        is OptionValue.ListVal -> value.items.any { (it as? OptionValue.StringVal)?.value == part }
        is OptionValue.BoolVal -> value.value && part.equals("true", ignoreCase = true)
        else -> false
    }

    private fun optionEqualsString(value: OptionValue?, rhs: String): Boolean = when (value) {
        is OptionValue.StringVal -> value.value == rhs
        is OptionValue.BoolVal -> value.value.toString().equals(rhs, ignoreCase = true)
        is OptionValue.IntVal -> value.value.toString() == rhs
        is OptionValue.DoubleVal -> value.value.toString() == rhs
        OptionValue.NullVal, null -> rhs.equals("null", ignoreCase = true) || rhs.isEmpty()
        else -> false
    }

    fun isTruthy(value: OptionValue?): Boolean = when (value) {
        null, OptionValue.NullVal -> false
        is OptionValue.BoolVal -> value.value
        is OptionValue.IntVal -> value.value != 0
        is OptionValue.DoubleVal -> value.value != 0.0 && !value.value.isNaN()
        is OptionValue.StringVal -> value.value.isNotBlank()
        is OptionValue.ListVal -> value.items.isNotEmpty()
        is OptionValue.MapVal -> value.entries.isNotEmpty()
    }
}

/**
 * Filters and orders dataset columns for `Variable` and `Variables` option slots according to
 * `.a.yaml` / `.u.yaml` `permitted` and `suggested` constraints.
 */
object VariableFilterHelper {

    fun eligibleColumns(
        datasetColumns: List<GridColumnMeta>,
        optionSpec: AnalysisOptionSpec?,
        uiNode: UiNodeSpec? = null,
    ): List<GridColumnMeta> {
        val permitted = (uiNode?.permitted?.takeIf { it.isNotEmpty() } ?: optionSpec?.permitted.orEmpty())
            .map { it.lowercase() }
            .toSet()
        val suggested = optionSpec?.suggested.orEmpty()
            .map { it.lowercase() }
            .toSet()

        val filtered = datasetColumns.filter { col ->
            if (col.columnType == ColumnType.FILTER || col.hidden) return@filter false
            if (permitted.isEmpty()) return@filter true
            matchesAnyConstraint(col, permitted)
        }

        if (suggested.isEmpty()) return filtered
        return filtered.sortedByDescending { col -> matchesAnyConstraint(col, suggested) }
    }

    fun matchesAnyConstraint(col: GridColumnMeta, constraints: Set<String>): Boolean {
        for (rule in constraints) {
            val match = when (rule) {
                "numeric" -> col.dataType != DataSetSchema.ColumnSchema.DataType.TEXT ||
                    col.measureType == DataSetSchema.MeasureType.CONTINUOUS
                "factor" -> col.measureType == DataSetSchema.MeasureType.NOMINAL ||
                    col.measureType == DataSetSchema.MeasureType.ORDINAL
                "continuous" -> col.measureType == DataSetSchema.MeasureType.CONTINUOUS
                "ordinal" -> col.measureType == DataSetSchema.MeasureType.ORDINAL
                "nominal" -> col.measureType == DataSetSchema.MeasureType.NOMINAL
                "id" -> true
                else -> true
            }
            if (match) return true
        }
        return false
    }
}

/**
 * Ports desktop jamovi's `.events.js` automatic model-term, block, RM-cell, contrast, and
 * reference-level synchronization (`anova.js`, `anovarm.js`, `linreg.events.js`, `cfa.events.js`)
 * into pure Kotlin Multiplatform (`JM-402`).
 */
object AnalysisOptionSynchronizer {

    fun initializeOptions(
        spec: AnalysisSpec,
        overrides: Map<String, OptionValue> = emptyMap(),
        datasetColumns: List<GridColumnMeta> = emptyList(),
    ): Map<String, OptionValue> {
        val base = LinkedHashMap<String, OptionValue>(spec.defaultOptionValues())
        val syncedDefaults = syncAll(spec, emptyMap(), base, datasetColumns)
        if (overrides.isEmpty()) return syncedDefaults
        val withOverrides = LinkedHashMap(syncedDefaults)
        withOverrides.putAll(overrides)
        return syncAll(spec, syncedDefaults, withOverrides, datasetColumns, explicitOverrideKeys = overrides.keys)
    }

    fun applyUpdates(
        spec: AnalysisSpec,
        currentOptions: Map<String, OptionValue>,
        updates: Map<String, OptionValue>,
        datasetColumns: List<GridColumnMeta> = emptyList(),
    ): Pair<Map<String, OptionValue>, List<String>> {
        val next = LinkedHashMap(currentOptions)
        next.putAll(updates)
        val synced = syncAll(spec, currentOptions, next, datasetColumns, explicitOverrideKeys = updates.keys)
        val changedKeys = synced.keys.filter { key -> currentOptions[key] != synced[key] }
        return synced to changedKeys
    }

    private fun syncAll(
        spec: AnalysisSpec,
        previous: Map<String, OptionValue>,
        current: LinkedHashMap<String, OptionValue>,
        datasetColumns: List<GridColumnMeta>,
        explicitOverrideKeys: Set<String> = emptySet(),
    ): Map<String, OptionValue> {
        val out = LinkedHashMap(current)
        val optNames = spec.options.map { it.name }.toSet()

        // 1. Factorial ANOVA / ANCOVA / MANCOVA: sync `modelTerms` and `contrasts` from `factors` (+ `covs`)
        if ("factors" in optNames && "modelTerms" in optNames && spec.name != "cfa") {
            val prevFactors = extractStringList(previous["factors"])
            val curFactors = extractStringList(out["factors"])
            val prevCovs = extractStringList(previous["covs"])
            val curCovs = extractStringList(out["covs"])

            if ("modelTerms" !in explicitOverrideKeys) {
                val existingTerms = extractTermList(out["modelTerms"])
                val updatedTerms = updateFactorialTerms(
                    existingTerms = existingTerms,
                    prevFactors = prevFactors,
                    curFactors = curFactors,
                    prevCovs = prevCovs,
                    curCovs = curCovs,
                )
                out["modelTerms"] = encodeTermList(updatedTerms)
            }

            if ("contrasts" in optNames && "contrasts" !in explicitOverrideKeys) {
                out["contrasts"] = syncContrasts(out["contrasts"], curFactors)
            }
        }

        // 2. Repeated Measures ANOVA (`anovaRM`): sync `rmCells`, `rmTerms`, `bsTerms`, `contrasts`
        if (spec.name == "anovaRM") {
            val rmFactors = extractRmFactors(out["rm"])
            val rmLabels = rmFactors.map { it.first }
            val cartesianCells = computeRmCartesianCells(rmFactors.map { it.second })

            if ("rmCells" !in explicitOverrideKeys) {
                val prevCells = (out["rmCells"] as? OptionValue.ListVal)?.items.orEmpty()
                val syncedCells = cartesianCells.mapIndexed { idx, cellLevels ->
                    val existingMap = (prevCells.getOrNull(idx) as? OptionValue.MapVal)?.entries.orEmpty()
                    val measureVal = existingMap["measure"] ?: OptionValue.NullVal
                    OptionValue.MapVal(
                        linkedMapOf(
                            "measure" to measureVal,
                            "cell" to OptionValue.ListVal(cellLevels.map { OptionValue.StringVal(it) }),
                        ),
                    )
                }
                out["rmCells"] = OptionValue.ListVal(syncedCells)
            }

            if ("rmTerms" !in explicitOverrideKeys) {
                val prevRmLabels = extractRmFactors(previous["rm"]).map { it.first }
                val existingRmTerms = extractTermList(out["rmTerms"])
                val updatedRmTerms = if (existingRmTerms.isEmpty() && rmLabels.isNotEmpty()) {
                    fullFactorialCombinations(rmLabels)
                } else {
                    updateFactorialTerms(existingRmTerms, prevRmLabels, rmLabels, emptyList(), emptyList())
                }
                out["rmTerms"] = encodeTermList(updatedRmTerms)
            }

            val prevBs = extractStringList(previous["bs"])
            val curBs = extractStringList(out["bs"])
            val prevCov = extractStringList(previous["cov"])
            val curCov = extractStringList(out["cov"])
            if ("bsTerms" !in explicitOverrideKeys) {
                val existingBsTerms = extractTermList(out["bsTerms"])
                out["bsTerms"] = encodeTermList(
                    updateFactorialTerms(existingBsTerms, prevBs, curBs, prevCov, curCov),
                )
            }

            if ("contrasts" !in explicitOverrideKeys) {
                out["contrasts"] = syncContrasts(out["contrasts"], rmLabels + curBs)
            }
        }

        // 3. Linear / Logistic / Log-Linear Regression: sync `blocks` and `refLevels`
        if ("blocks" in optNames) {
            val prevPredictors = extractStringList(previous["covs"]) + extractStringList(previous["factors"])
            val curPredictors = extractStringList(out["covs"]) + extractStringList(out["factors"])

            if ("blocks" !in explicitOverrideKeys) {
                val existingBlocks = extractBlockTerms(out["blocks"])
                val blocks = if (existingBlocks.isEmpty()) mutableListOf(mutableListOf<List<String>>()) else existingBlocks.map { it.toMutableList() }.toMutableList()
                val removed = prevPredictors.toSet() - curPredictors.toSet()
                val existingVarsInBlocks = blocks.flatten().flatten().toSet()
                val added = curPredictors.filter { it !in prevPredictors && it !in existingVarsInBlocks }

                if (removed.isNotEmpty()) {
                    for (b in blocks) {
                        b.removeAll { term -> term.any { it in removed } }
                    }
                }
                if (added.isNotEmpty()) {
                    for (v in added) {
                        blocks[0].add(listOf(v))
                    }
                }
                out["blocks"] = OptionValue.ListVal(
                    blocks.map { block -> encodeTermList(block) },
                )
            }
        }

        if ("refLevels" in optNames && "refLevels" !in explicitOverrideKeys) {
            val factorVars = buildList {
                if (spec.name in setOf("logRegBin", "logRegOrd", "logRegMulti")) {
                    val dep = (out["dep"] as? OptionValue.StringVal)?.value?.takeIf { it.isNotBlank() }
                    if (dep != null) add(dep)
                }
                addAll(extractStringList(out["factors"]))
            }.distinct()
            out["refLevels"] = syncRefLevels(out["refLevels"], factorVars, datasetColumns)
        }

        // 4. CFA (`cfa`): normalize factor labels and prune invalid `resCov` pairs
        if (spec.name == "cfa") {
            val factorsList = (out["factors"] as? OptionValue.ListVal)?.items.orEmpty()
            val normalizedFactors = factorsList.mapIndexed { idx, item ->
                val entries = (item as? OptionValue.MapVal)?.entries.orEmpty()
                val rawLbl = (entries["label"] as? OptionValue.StringVal)?.value?.trim().orEmpty()
                val vars = entries["vars"] ?: OptionValue.ListVal(emptyList())
                OptionValue.MapVal(
                    linkedMapOf(
                        "label" to OptionValue.StringVal(rawLbl.ifEmpty { "Factor ${idx + 1}" }),
                        "vars" to vars,
                    ),
                )
            }
            out["factors"] = OptionValue.ListVal(normalizedFactors)

            if ("resCov" in optNames) {
                val activeIndicators = normalizedFactors.flatMap { f ->
                    extractStringList(f.entries["vars"])
                }.toSet()
                val curPairs = (out["resCov"] as? OptionValue.ListVal)?.items.orEmpty()
                val validPairs = curPairs.filter { pairVal ->
                    val pairVars = extractPairStrings(pairVal)
                    pairVars != null && pairVars.first in activeIndicators && pairVars.second in activeIndicators
                }
                out["resCov"] = OptionValue.ListVal(validPairs)
            }
        }

        return out
    }

    fun extractPairStrings(pairVal: OptionValue?): Pair<String, String>? {
        return when (pairVal) {
            is OptionValue.MapVal -> {
                val a = (pairVal.entries["i1"] as? OptionValue.StringVal)?.value
                val b = (pairVal.entries["i2"] as? OptionValue.StringVal)?.value
                if (!a.isNullOrBlank() && !b.isNullOrBlank()) a to b else null
            }
            is OptionValue.ListVal -> {
                val list = extractStringList(pairVal)
                if (list.size == 2) list[0] to list[1] else null
            }
            else -> null
        }
    }

    fun extractStringList(value: OptionValue?): List<String> = when (value) {
        is OptionValue.ListVal -> value.items.mapNotNull { (it as? OptionValue.StringVal)?.value?.takeIf { s -> s.isNotBlank() } }
        is OptionValue.StringVal -> listOfNotNull(value.value.takeIf { it.isNotBlank() })
        else -> emptyList()
    }

    fun extractTermList(value: OptionValue?): List<List<String>> {
        val outer = (value as? OptionValue.ListVal)?.items ?: return emptyList()
        return outer.mapNotNull { item ->
            when (item) {
                is OptionValue.ListVal -> item.items.mapNotNull { (it as? OptionValue.StringVal)?.value }.takeIf { it.isNotEmpty() }
                is OptionValue.StringVal -> item.value.takeIf { it.isNotBlank() }?.let { listOf(it) }
                else -> null
            }
        }
    }

    fun encodeTermList(terms: List<List<String>>): OptionValue.ListVal =
        OptionValue.ListVal(
            terms.map { term ->
                OptionValue.ListVal(term.map { OptionValue.StringVal(it) })
            },
        )

    private fun extractBlockTerms(value: OptionValue?): List<List<List<String>>> {
        val blocks = (value as? OptionValue.ListVal)?.items ?: return emptyList()
        return blocks.map { blockVal -> extractTermList(blockVal) }
    }

    fun extractRmFactors(value: OptionValue?): List<Pair<String, List<String>>> {
        val items = (value as? OptionValue.ListVal)?.items ?: return emptyList()
        return items.mapIndexedNotNull { idx, item ->
            val map = (item as? OptionValue.MapVal)?.entries ?: return@mapIndexedNotNull null
            val label = (map["label"] as? OptionValue.StringVal)?.value?.trim().orEmpty().ifEmpty { "RM Factor ${idx + 1}" }
            val levels = extractStringList(map["levels"]).ifEmpty { listOf("Level 1", "Level 2") }
            label to levels
        }
    }

    fun computeRmCartesianCells(factorLevels: List<List<String>>): List<List<String>> {
        if (factorLevels.isEmpty() || factorLevels.any { it.isEmpty() }) return emptyList()
        var acc = listOf(emptyList<String>())
        for (levels in factorLevels) {
            val next = ArrayList<List<String>>(acc.size * levels.size)
            for (prefix in acc) {
                for (lvl in levels) {
                    next += (prefix + lvl)
                }
            }
            acc = next
        }
        return acc
    }

    fun fullFactorialCombinations(variables: List<String>): List<List<String>> {
        val terms = mutableListOf<List<String>>()
        for (v in variables) {
            val snapshot = terms.toList()
            terms += listOf(v)
            for (existing in snapshot) {
                if (v !in existing) {
                    terms += (existing + v)
                }
            }
        }
        return terms.sortedBy { it.size }
    }

    private fun updateFactorialTerms(
        existingTerms: List<List<String>>,
        prevFactors: List<String>,
        curFactors: List<String>,
        prevCovs: List<String>,
        curCovs: List<String>,
    ): List<List<String>> {
        val removed = (prevFactors.toSet() - curFactors.toSet()) + (prevCovs.toSet() - curCovs.toSet())
        val terms = existingTerms
            .filter { term -> term.none { it in removed } }
            .toMutableList()

        val covSet = curCovs.toSet()
        val addedFactors = curFactors.filter { it !in prevFactors }
        for (factor in addedFactors) {
            val snapshot = terms.toList()
            if (terms.none { it == listOf(factor) }) {
                terms += listOf(factor)
            }
            for (existing in snapshot) {
                if (existing.none { it in covSet } && factor !in existing) {
                    val candidate = existing + factor
                    if (terms.none { it == candidate }) {
                        terms += candidate
                    }
                }
            }
        }

        val addedCovs = curCovs.filter { it !in prevCovs }
        for (cov in addedCovs) {
            if (terms.none { it == listOf(cov) }) {
                terms += listOf(cov)
            }
        }

        return terms.sortedBy { it.size }
    }

    private fun syncContrasts(existing: OptionValue?, variables: List<String>): OptionValue.ListVal {
        val currentMap = LinkedHashMap<String, String>()
        val items = (existing as? OptionValue.ListVal)?.items.orEmpty()
        for (item in items) {
            val map = (item as? OptionValue.MapVal)?.entries ?: continue
            val v = (map["var"] as? OptionValue.StringVal)?.value ?: continue
            val t = (map["type"] as? OptionValue.StringVal)?.value ?: "none"
            currentMap[v] = t
        }
        return OptionValue.ListVal(
            variables.map { v ->
                OptionValue.MapVal(
                    linkedMapOf(
                        "var" to OptionValue.StringVal(v),
                        "type" to OptionValue.StringVal(currentMap[v] ?: "none"),
                    ),
                )
            },
        )
    }

    private fun syncRefLevels(
        existing: OptionValue?,
        factorVars: List<String>,
        datasetColumns: List<GridColumnMeta>,
    ): OptionValue.ListVal {
        val existingByVar = LinkedHashMap<String, OptionValue>()
        val items = (existing as? OptionValue.ListVal)?.items.orEmpty()
        for (item in items) {
            val map = (item as? OptionValue.MapVal)?.entries ?: continue
            val v = (map["var"] as? OptionValue.StringVal)?.value ?: continue
            val ref = map["ref"] ?: OptionValue.NullVal
            existingByVar[v] = ref
        }
        val colsByName = datasetColumns.associateBy { it.name }
        return OptionValue.ListVal(
            factorVars.map { varName ->
                val col = colsByName[varName]
                val validLabels = col?.orderedLevels?.map { it.label }.orEmpty()
                val prevRef = (existingByVar[varName] as? OptionValue.StringVal)?.value
                val resolvedRef: OptionValue = when {
                    prevRef != null && (validLabels.isEmpty() || prevRef in validLabels) -> OptionValue.StringVal(prevRef)
                    validLabels.isNotEmpty() -> OptionValue.StringVal(validLabels.first())
                    else -> OptionValue.NullVal
                }
                OptionValue.MapVal(
                    linkedMapOf(
                        "var" to OptionValue.StringVal(varName),
                        "ref" to resolvedRef,
                    ),
                )
            },
        )
    }
}
