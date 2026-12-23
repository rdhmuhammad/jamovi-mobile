package org.jamovi.mobile.shared.analysis

import jamovi.coms.AnalysisOption
import jamovi.coms.AnalysisOptions

/**
 * Typed representation of jamovi option values matching `client/main/optionspb.ts`.
 */
sealed interface OptionValue {
    data class BoolVal(val value: Boolean) : OptionValue
    data object NullVal : OptionValue
    data class IntVal(val value: Int) : OptionValue
    data class DoubleVal(val value: Double) : OptionValue
    data class StringVal(val value: String) : OptionValue
    data class ListVal(val items: List<OptionValue>) : OptionValue
    data class MapVal(val entries: Map<String, OptionValue>) : OptionValue
}

/**
 * Exact Kotlin Multiplatform port of `client/main/optionspb.ts` (`optionPB.toPB` / `optionPB.fromPB`).
 */
object AnalysisOptionsCodec {

    fun toPB(
        options: Map<String, OptionValue>,
        extra: Map<String, OptionValue> = emptyMap(),
    ): AnalysisOptions {
        val names = ArrayList<String>(options.size + extra.size)
        val values = ArrayList<AnalysisOption>(options.size + extra.size)
        for ((k, v) in options) {
            names += k
            values += valueToPB(v)
        }
        for ((k, v) in extra) {
            names += k
            values += valueToPB(v)
        }
        return AnalysisOptions(
            hasNames = true,
            names = names,
            options = values,
        )
    }

    fun valueToPB(value: OptionValue): AnalysisOption = when (value) {
        is OptionValue.BoolVal -> AnalysisOption(
            o = if (value.value) AnalysisOption.Other.TRUE else AnalysisOption.Other.FALSE,
        )
        OptionValue.NullVal -> AnalysisOption(o = AnalysisOption.Other.NONE)
        is OptionValue.IntVal -> AnalysisOption(i = value.value)
        is OptionValue.DoubleVal -> AnalysisOption(d = value.value)
        is OptionValue.StringVal -> AnalysisOption(s = value.value)
        is OptionValue.ListVal -> {
            val arrayify = value.items.any { it is OptionValue.ListVal }
            val encodedItems = value.items.map { item ->
                val normalized = if (arrayify && item !is OptionValue.ListVal) {
                    OptionValue.ListVal(listOf(item))
                } else {
                    item
                }
                valueToPB(normalized)
            }
            AnalysisOption(
                c = AnalysisOptions(
                    hasNames = false,
                    options = encodedItems,
                ),
            )
        }
        is OptionValue.MapVal -> {
            val names = ArrayList<String>(value.entries.size)
            val opts = ArrayList<AnalysisOption>(value.entries.size)
            for ((k, v) in value.entries) {
                names += k
                opts += valueToPB(v)
            }
            AnalysisOption(
                c = AnalysisOptions(
                    hasNames = true,
                    names = names,
                    options = opts,
                ),
            )
        }
    }

    fun fromPB(optionsPB: AnalysisOptions): Map<String, OptionValue> {
        val result = LinkedHashMap<String, OptionValue>(optionsPB.names.size)
        val count = minOf(optionsPB.names.size, optionsPB.options.size)
        for (i in 0 until count) {
            result[optionsPB.names[i]] = optionFromPB(optionsPB.options[i])
        }
        return result
    }

    fun optionFromPB(option: AnalysisOption): OptionValue {
        return when {
            option.c != null -> {
                val child = option.c
                if (child.hasNames) {
                    OptionValue.MapVal(fromPB(child))
                } else {
                    OptionValue.ListVal(child.options.map { optionFromPB(it) })
                }
            }
            option.o != null -> when (option.o) {
                AnalysisOption.Other.TRUE -> OptionValue.BoolVal(true)
                AnalysisOption.Other.FALSE -> OptionValue.BoolVal(false)
                AnalysisOption.Other.NONE -> OptionValue.NullVal
            }
            option.i != null -> OptionValue.IntVal(option.i)
            option.d != null -> OptionValue.DoubleVal(option.d)
            option.s != null -> OptionValue.StringVal(option.s)
            else -> OptionValue.NullVal
        }
    }
}
