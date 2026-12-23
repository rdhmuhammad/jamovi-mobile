package org.jamovi.mobile.codegen

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File

abstract class JamoviYamlCodegenExtension {
    abstract val moduleDirs: ConfigurableFileCollection
    abstract val outputDir: DirectoryProperty
}

class JamoviYamlCodegenPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val ext = project.extensions.create("jamoviYamlCodegen", JamoviYamlCodegenExtension::class.java)
        ext.outputDir.convention(project.layout.buildDirectory.dir("generated/source/jamoviYaml/commonMain/kotlin"))

        project.tasks.register("generateJamoviYaml", GenerateJamoviYamlTask::class.java) {
            moduleDirs.from(ext.moduleDirs)
            outputDir.set(ext.outputDir)
        }
    }
}

@CacheableTask
abstract class GenerateJamoviYamlTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val moduleDirs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val outRoot = outputDir.get().asFile
        if (outRoot.exists()) outRoot.deleteRecursively()
        val pkgDir = File(outRoot, "org/jamovi/mobile/shared/analysis/generated")
        pkgDir.mkdirs()

        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val moduleEntries = mutableListOf<ParsedModule>()

        for (dir in moduleDirs.files.sortedBy { it.name }) {
            if (!dir.isDirectory) continue
            val manifestFile = File(dir, "0000.yaml")
            if (!manifestFile.exists()) continue

            val manifest = loadYamlMap(yaml, manifestFile)
            val moduleName = manifest["name"]?.toString() ?: dir.name
            val moduleTitle = manifest["title"]?.toString() ?: moduleName
            val moduleVersion = manifest["version"]?.toString() ?: "1.0.0"

            @Suppress("UNCHECKED_CAST")
            val manifestAnalyses = (manifest["analyses"] as? List<Map<String, Any?>>).orEmpty()
            val manifestByName = manifestAnalyses.associateBy { it["name"]?.toString().orEmpty() }

            val aFiles = dir.listFiles { _, name -> name.endsWith(".a.yaml") }
                ?.sortedBy { it.name }
                .orEmpty()

            val parsedAnalyses = mutableListOf<ParsedAnalysis>()
            for (aFile in aFiles) {
                val base = aFile.name.removeSuffix(".a.yaml")
                val uFile = File(dir, "$base.u.yaml")
                val aMap = loadYamlMap(yaml, aFile)
                val uMap = if (uFile.exists()) loadYamlMap(yaml, uFile) else emptyMap()

                val name = aMap["name"]?.toString()?.trim().orEmpty().ifEmpty { base }
                val meta = manifestByName[name] ?: manifestByName.values.firstOrNull {
                    it["name"]?.toString()?.equals(name, ignoreCase = true) == true
                } ?: emptyMap()

                parsedAnalyses += ParsedAnalysis(
                    moduleName = moduleName,
                    name = name,
                    ns = meta["ns"]?.toString() ?: moduleName,
                    title = aMap["title"]?.toString() ?: meta["title"]?.toString() ?: name,
                    menuGroup = aMap["menuGroup"]?.toString() ?: meta["menuGroup"]?.toString() ?: "",
                    menuTitle = meta["menuTitle"]?.toString() ?: aMap["title"]?.toString() ?: name,
                    menuSubgroup = meta["menuSubgroup"]?.toString() ?: "",
                    category = aMap["category"]?.toString() ?: meta["category"]?.toString() ?: "analyses",
                    description = extractMainDescription(aMap["description"]) ?: meta["description"]?.toString() ?: "",
                    completeWhenFilled = (aMap["completeWhenFilled"] as? Boolean) ?: false,
                    options = asMapList(aMap["options"]),
                    uiChildren = asMapList(uMap["children"]),
                )
            }

            // Parse i18n/*.po catalogs (keyed by locale code, e.g. "id", "de", "es")
            val i18nDir = File(dir, "i18n")
            val translations = LinkedHashMap<String, Map<String, String>>()
            if (i18nDir.isDirectory) {
                val poFiles = i18nDir.listFiles { _, n -> n.endsWith(".po") }?.sortedBy { it.name }.orEmpty()
                for (po in poFiles) {
                    val locale = po.name.removeSuffix(".po")
                    val parsed = JamoviPoParser.parsePoFile(po)
                    if (parsed.isNotEmpty()) {
                        translations[locale] = parsed
                    }
                }
            }

            moduleEntries += ParsedModule(
                name = moduleName,
                title = moduleTitle,
                version = moduleVersion,
                analyses = parsedAnalyses,
                translations = translations,
            )
        }

        // Emit per-analysis generated spec + typed option constants + Wire PB builder
        for (mod in moduleEntries) {
            for (analysis in mod.analyses) {
                val className = toPascalIdentifier("${mod.name}_${analysis.name}_Spec")
                val file = File(pkgDir, "$className.kt")
                file.writeText(emitAnalysisFile(className, analysis), Charsets.UTF_8)
            }
            val i18nClass = toPascalIdentifier("${mod.name}_I18nCatalog")
            File(pkgDir, "$i18nClass.kt").writeText(emitModuleI18nFile(i18nClass, mod), Charsets.UTF_8)
        }

        // Emit master registry
        File(pkgDir, "JamoviGeneratedCatalog.kt").writeText(
            emitCatalogFile(moduleEntries),
            Charsets.UTF_8,
        )
    }

    private fun loadYamlMap(yaml: Yaml, file: File): Map<String, Any?> {
        val loaded = file.inputStream().use { yaml.load<Any?>(it) }
        @Suppress("UNCHECKED_CAST")
        return (loaded as? Map<String, Any?>) ?: emptyMap()
    }

    private fun extractMainDescription(raw: Any?): String? {
        if (raw is String) return raw.trim()
        if (raw is Map<*, *>) return raw["main"]?.toString()?.trim()
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun asMapList(raw: Any?): List<Map<String, Any?>> =
        (raw as? List<*>)?.mapNotNull { it as? Map<String, Any?> }.orEmpty()

    private fun emitAnalysisFile(className: String, analysis: ParsedAnalysis): String = buildString {
        appendLine("package org.jamovi.mobile.shared.analysis.generated")
        appendLine()
        appendLine("import jamovi.coms.AnalysisOptions")
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisOptionChoice")
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisOptionSpec")
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisOptionsCodec")
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisSpec")
        appendLine("import org.jamovi.mobile.shared.analysis.OptionValue")
        appendLine("import org.jamovi.mobile.shared.analysis.UiColumnSpec")
        appendLine("import org.jamovi.mobile.shared.analysis.UiNodeSpec")
        appendLine()
        appendLine("object $className {")
        appendLine("    object Options {")
        val seenConst = HashSet<String>()
        for (opt in analysis.options) {
            val optName = opt["name"]?.toString().orEmpty()
            if (optName.isEmpty() || opt["type"]?.toString() == "Data") continue
            val constName = toConstantName(optName, seenConst)
            appendLine("        const val $constName: String = ${kotlinString(optName)}")
        }
        appendLine("    }")
        appendLine()
        appendLine("    val spec: AnalysisSpec by lazy {")
        appendLine("        AnalysisSpec(")
        appendLine("            name = ${kotlinString(analysis.name)},")
        appendLine("            ns = ${kotlinString(analysis.ns)},")
        appendLine("            title = ${kotlinString(analysis.title)},")
        appendLine("            menuGroup = ${kotlinString(analysis.menuGroup)},")
        appendLine("            menuTitle = ${kotlinString(analysis.menuTitle)},")
        appendLine("            menuSubgroup = ${kotlinString(analysis.menuSubgroup)},")
        appendLine("            category = ${kotlinString(analysis.category)},")
        appendLine("            description = ${kotlinString(analysis.description)},")
        appendLine("            completeWhenFilled = ${analysis.completeWhenFilled},")
        appendLine("            options = buildOptions(),")
        appendLine("            uiNodes = buildUiNodes(),")
        appendLine("        )")
        appendLine("    }")
        appendLine()
        appendLine("    fun defaultOptions(): Map<String, OptionValue> = spec.defaultOptionValues()")
        appendLine()
        appendLine("    fun buildAnalysisOptionsPB(overrides: Map<String, OptionValue> = emptyMap()): AnalysisOptions {")
        appendLine("        val merged = LinkedHashMap<String, OptionValue>(defaultOptions())")
        appendLine("        merged.putAll(overrides)")
        appendLine("        return AnalysisOptionsCodec.toPB(merged)")
        appendLine("    }")
        appendLine()
        appendLine("    private fun buildOptions(): List<AnalysisOptionSpec> = listOf(")
        for (opt in analysis.options) {
            appendOptionSpec(this, opt, indent = "        ")
        }
        appendLine("    )")
        appendLine()
        appendLine("    private fun buildUiNodes(): List<UiNodeSpec> = listOf(")
        for (node in analysis.uiChildren) {
            appendUiNode(this, node, indent = "        ")
        }
        appendLine("    )")
        appendLine("}")
    }

    private fun appendOptionSpec(sb: StringBuilder, opt: Map<String, Any?>, indent: String) {
        val name = opt["name"]?.toString().orEmpty()
        val title = opt["title"]?.toString() ?: name
        val type = opt["type"]?.toString() ?: "String"
        val required = (opt["required"] as? Boolean) ?: false
        val minVal = (opt["min"] as? Number)?.toDouble()
        val maxVal = (opt["max"] as? Number)?.toDouble()
        val suggested = (opt["suggested"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val permitted = (opt["permitted"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val choicesRaw = opt["options"] as? List<*>
        val subOpts = asMapList(opt["template"]?.let { (it as? Map<*, *>)?.get("options") })

        val defaultExpr = emitOptionValueExpr(opt["default"], type)

        sb.appendLine("${indent}AnalysisOptionSpec(")
        sb.appendLine("$indent    name = ${kotlinString(name)},")
        sb.appendLine("$indent    title = ${kotlinString(title)},")
        sb.appendLine("$indent    type = ${kotlinString(type)},")
        sb.appendLine("$indent    defaultValue = $defaultExpr,")
        if (required) sb.appendLine("$indent    required = true,")
        if (minVal != null) sb.appendLine("$indent    min = $minVal,")
        if (maxVal != null) sb.appendLine("$indent    max = $maxVal,")
        if (suggested.isNotEmpty()) {
            sb.appendLine("$indent    suggested = listOf(${suggested.joinToString { kotlinString(it) }}),")
        }
        if (permitted.isNotEmpty()) {
            sb.appendLine("$indent    permitted = listOf(${permitted.joinToString { kotlinString(it) }}),")
        }
        if (!choicesRaw.isNullOrEmpty()) {
            sb.appendLine("$indent    choices = listOf(")
            for (c in choicesRaw) {
                when (c) {
                    is Map<*, *> -> {
                        val cName = c["name"]?.toString().orEmpty()
                        val cTitle = c["title"]?.toString() ?: cName
                        sb.appendLine("$indent        AnalysisOptionChoice(${kotlinString(cName)}, ${kotlinString(cTitle)}),")
                    }
                    else -> {
                        val s = c?.toString().orEmpty()
                        sb.appendLine("$indent        AnalysisOptionChoice(${kotlinString(s)}, ${kotlinString(s)}),")
                    }
                }
            }
            sb.appendLine("$indent    ),")
        }
        if (subOpts.isNotEmpty()) {
            sb.appendLine("$indent    subOptions = listOf(")
            for (sub in subOpts) {
                appendOptionSpec(sb, sub, "$indent        ")
            }
            sb.appendLine("$indent    ),")
        }
        sb.appendLine("${indent}),")
    }

    private fun emitOptionValueExpr(raw: Any?, optType: String): String {
        if (raw == null) {
            return when (optType) {
                "Variables", "NMXList", "Array", "Pairs", "Terms" -> "OptionValue.ListVal(emptyList())"
                else -> "OptionValue.NullVal"
            }
        }
        return when (raw) {
            is Boolean -> "OptionValue.BoolVal($raw)"
            is Int -> if (optType == "Number") "OptionValue.DoubleVal(${raw.toDouble()})" else "OptionValue.IntVal($raw)"
            is Long -> if (optType == "Number") "OptionValue.DoubleVal(${raw.toDouble()})" else "OptionValue.IntVal(${raw.toInt()})"
            is Float -> "OptionValue.DoubleVal(${raw.toDouble()})"
            is Double -> "OptionValue.DoubleVal($raw)"
            is String -> "OptionValue.StringVal(${kotlinString(raw)})"
            is List<*> -> {
                val items = raw.joinToString { emitOptionValueExpr(it, "Any") }
                "OptionValue.ListVal(listOf($items))"
            }
            is Map<*, *> -> {
                val entries = raw.entries.joinToString { (k, v) ->
                    "${kotlinString(k.toString())} to ${emitOptionValueExpr(v, "Any")}"
                }
                "OptionValue.MapVal(mapOf($entries))"
            }
            else -> "OptionValue.StringVal(${kotlinString(raw.toString())})"
        }
    }

    private fun appendUiNode(sb: StringBuilder, node: Map<String, Any?>, indent: String) {
        val type = node["type"]?.toString() ?: "Control"
        val name = node["name"]?.toString().orEmpty()
        val label = node["label"]?.toString().orEmpty()
        val optionName = node["optionName"]?.toString().orEmpty()
        val optionPart = node["optionPart"]?.toString().orEmpty()
        val style = node["style"]?.toString().orEmpty()
        val format = node["format"]?.toString().orEmpty()
        val enable = node["enable"]?.toString().orEmpty()
        val collapsed = (node["collapsed"] as? Boolean) ?: false
        val isTarget = (node["isTarget"] as? Boolean) ?: false
        val maxItemCount = (node["maxItemCount"] as? Number)?.toInt()
        val suffix = node["suffix"]?.toString().orEmpty()
        val persistentItems = (node["persistentItems"] as? Boolean) ?: false
        val permitted = (node["permitted"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val children = asMapList(node["children"])
        @Suppress("UNCHECKED_CAST")
        val template = node["template"] as? Map<String, Any?>
        val columns = asMapList(node["columns"])

        sb.appendLine("${indent}UiNodeSpec(")
        sb.appendLine("$indent    type = ${kotlinString(type)},")
        if (name.isNotEmpty()) sb.appendLine("$indent    name = ${kotlinString(name)},")
        if (label.isNotEmpty()) sb.appendLine("$indent    label = ${kotlinString(label)},")
        if (optionName.isNotEmpty()) sb.appendLine("$indent    optionName = ${kotlinString(optionName)},")
        if (optionPart.isNotEmpty()) sb.appendLine("$indent    optionPart = ${kotlinString(optionPart)},")
        if (style.isNotEmpty()) sb.appendLine("$indent    style = ${kotlinString(style)},")
        if (format.isNotEmpty()) sb.appendLine("$indent    format = ${kotlinString(format)},")
        if (enable.isNotEmpty()) sb.appendLine("$indent    enable = ${kotlinString(enable)},")
        if (collapsed) sb.appendLine("$indent    collapsed = true,")
        if (isTarget) sb.appendLine("$indent    isTarget = true,")
        if (maxItemCount != null) sb.appendLine("$indent    maxItemCount = $maxItemCount,")
        if (suffix.isNotEmpty()) sb.appendLine("$indent    suffix = ${kotlinString(suffix)},")
        if (persistentItems) sb.appendLine("$indent    persistentItems = true,")
        if (permitted.isNotEmpty()) {
            sb.appendLine("$indent    permitted = listOf(${permitted.joinToString { kotlinString(it) }}),")
        }
        if (children.isNotEmpty()) {
            sb.appendLine("$indent    children = listOf(")
            for (ch in children) {
                appendUiNode(sb, ch, "$indent        ")
            }
            sb.appendLine("$indent    ),")
        }
        if (template != null) {
            sb.appendLine("$indent    template = ")
            appendUiNode(sb, template, "$indent        ")
        }
        if (columns.isNotEmpty()) {
            sb.appendLine("$indent    columns = listOf(")
            for (col in columns) {
                val cName = col["name"]?.toString().orEmpty()
                val cLabel = col["label"]?.toString().orEmpty()
                val cSel = (col["selectable"] as? Boolean) ?: false
                @Suppress("UNCHECKED_CAST")
                val cTmpl = col["template"] as? Map<String, Any?>
                sb.appendLine("$indent        UiColumnSpec(")
                sb.appendLine("$indent            name = ${kotlinString(cName)},")
                if (cLabel.isNotEmpty()) sb.appendLine("$indent            label = ${kotlinString(cLabel)},")
                if (cSel) sb.appendLine("$indent            selectable = true,")
                if (cTmpl != null) {
                    sb.appendLine("$indent            template = ")
                    appendUiNode(sb, cTmpl, "$indent                ")
                }
                sb.appendLine("$indent        ),")
            }
            sb.appendLine("$indent    ),")
        }
        sb.appendLine("${indent}),")
    }

    private fun emitModuleI18nFile(className: String, mod: ParsedModule): String = buildString {
        appendLine("package org.jamovi.mobile.shared.analysis.generated")
        appendLine()
        appendLine("internal object $className {")
        val localeFns = mutableListOf<Pair<String, String>>()
        for ((locale, map) in mod.translations) {
            val fnName = "locale_" + locale.replace(Regex("[^A-Za-z0-9_]"), "_")
            localeFns += locale to fnName
            appendLine("    private fun $fnName(): Map<String, String> {")
            appendLine("        val m = HashMap<String, String>(${map.size})")
            for ((k, v) in map) {
                appendLine("        m[${kotlinString(k)}] = ${kotlinString(v)}")
            }
            appendLine("        return m")
            appendLine("    }")
        }
        appendLine("    val catalogs: Map<String, Map<String, String>> by lazy {")
        if (localeFns.isEmpty()) {
            appendLine("        emptyMap()")
        } else {
            appendLine("        mapOf(")
            for ((locale, fn) in localeFns) {
                appendLine("            ${kotlinString(locale)} to $fn(),")
            }
            appendLine("        )")
        }
        appendLine("    }")
        appendLine("}")
    }

    private fun emitCatalogFile(modules: List<ParsedModule>): String = buildString {
        appendLine("package org.jamovi.mobile.shared.analysis.generated")
        appendLine()
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisModuleSpec")
        appendLine("import org.jamovi.mobile.shared.analysis.AnalysisSpec")
        appendLine()
        appendLine("object JamoviGeneratedCatalog {")
        appendLine("    val modules: List<AnalysisModuleSpec> by lazy {")
        appendLine("        listOf(")
        for (mod in modules) {
            val i18nClass = toPascalIdentifier("${mod.name}_I18nCatalog")
            appendLine("            AnalysisModuleSpec(")
            appendLine("                name = ${kotlinString(mod.name)},")
            appendLine("                title = ${kotlinString(mod.title)},")
            appendLine("                version = ${kotlinString(mod.version)},")
            appendLine("                analyses = listOf(")
            for (a in mod.analyses) {
                val cls = toPascalIdentifier("${mod.name}_${a.name}_Spec")
                appendLine("                    $cls.spec,")
            }
            appendLine("                ),")
            appendLine("                translations = $i18nClass.catalogs,")
            appendLine("            ),")
        }
        appendLine("        )")
        appendLine("    }")
        appendLine()
        appendLine("    val allAnalyses: List<AnalysisSpec> by lazy {")
        appendLine("        modules.flatMap { it.analyses }")
        appendLine("    }")
        appendLine()
        appendLine("    fun findAnalysis(ns: String, name: String): AnalysisSpec? =")
        appendLine("        allAnalyses.firstOrNull { it.ns == ns && it.name == name }")
        appendLine()
        appendLine("    fun translate(ns: String, lang: String, key: String): String {")
        appendLine("        val mod = modules.firstOrNull { it.name == ns } ?: return key")
        appendLine("        val exact = mod.translations[lang]?.get(key)")
        appendLine("        if (!exact.isNullOrEmpty()) return exact")
        appendLine("        val baseLang = lang.substringBefore('_').substringBefore('-')")
        appendLine("        val fallback = mod.translations[baseLang]?.get(key)")
        appendLine("        return if (!fallback.isNullOrEmpty()) fallback else key")
        appendLine("    }")
        appendLine("}")
    }

    private fun toPascalIdentifier(raw: String): String =
        raw.split(Regex("[^A-Za-z0-9]+"))
            .filter { it.isNotEmpty() }
            .joinToString("") { part ->
                part.replaceFirstChar { it.uppercaseChar() }
            }

    private fun toConstantName(raw: String, used: MutableSet<String>): String {
        val base = raw
            .replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .uppercase()
            .replace(Regex("[^A-Z0-9_]"), "_")
            .let { if (it.firstOrNull()?.isDigit() == true) "_$it" else it }
        var candidate = base
        var idx = 2
        while (!used.add(candidate)) {
            candidate = "${base}_${idx++}"
        }
        return candidate
    }

    private fun kotlinString(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '$' -> sb.append("\\$")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private data class ParsedModule(
        val name: String,
        val title: String,
        val version: String,
        val analyses: List<ParsedAnalysis>,
        val translations: Map<String, Map<String, String>>,
    )

    private data class ParsedAnalysis(
        val moduleName: String,
        val name: String,
        val ns: String,
        val title: String,
        val menuGroup: String,
        val menuTitle: String,
        val menuSubgroup: String,
        val category: String,
        val description: String,
        val completeWhenFilled: Boolean,
        val options: List<Map<String, Any?>>,
        val uiChildren: List<Map<String, Any?>>,
    )
}
