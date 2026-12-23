package org.jamovi.mobile.shared.analysis

/**
 * Runtime metadata models emitted by `JM-401` Gradle YAML-to-Kotlin codegen from
 * `.a.yaml`, `.u.yaml`, `0000.yaml`, and `i18n` `.po` catalogs.
 */
data class AnalysisModuleSpec(
    val name: String,
    val title: String,
    val version: String,
    val analyses: List<AnalysisSpec>,
    val translations: Map<String, Map<String, String>> = emptyMap(),
)

data class AnalysisSpec(
    val name: String,
    val ns: String,
    val title: String,
    val menuGroup: String,
    val menuTitle: String,
    val menuSubgroup: String = "",
    val category: String = "analyses",
    val description: String = "",
    val completeWhenFilled: Boolean = false,
    val options: List<AnalysisOptionSpec>,
    val uiNodes: List<UiNodeSpec>,
) {
    fun defaultOptionValues(): Map<String, OptionValue> {
        val defaults = LinkedHashMap<String, OptionValue>()
        for (opt in options) {
            if (opt.type == "Data") continue
            defaults[opt.name] = opt.defaultValue
        }
        return defaults
    }
}

data class AnalysisOptionChoice(
    val name: String,
    val title: String,
)

data class AnalysisOptionSpec(
    val name: String,
    val title: String,
    val type: String,
    val defaultValue: OptionValue,
    val required: Boolean = false,
    val min: Double? = null,
    val max: Double? = null,
    val suggested: List<String> = emptyList(),
    val permitted: List<String> = emptyList(),
    val choices: List<AnalysisOptionChoice> = emptyList(),
    val subOptions: List<AnalysisOptionSpec> = emptyList(),
)

data class UiNodeSpec(
    val type: String,
    val name: String = "",
    val label: String = "",
    val optionName: String = "",
    val optionPart: String = "",
    val style: String = "",
    val format: String = "",
    val enable: String = "",
    val collapsed: Boolean = false,
    val isTarget: Boolean = false,
    val maxItemCount: Int? = null,
    val suffix: String = "",
    val persistentItems: Boolean = false,
    val permitted: List<String> = emptyList(),
    val children: List<UiNodeSpec> = emptyList(),
    val template: UiNodeSpec? = null,
    val columns: List<UiColumnSpec> = emptyList(),
)

data class UiColumnSpec(
    val name: String,
    val label: String = "",
    val selectable: Boolean = false,
    val template: UiNodeSpec? = null,
)
