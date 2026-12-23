package org.jamovi.mobile.shared.analysis

import jamovi.coms.AnalysisOption
import jamovi.coms.AnalysisOptions
import org.jamovi.mobile.shared.analysis.generated.JamoviGeneratedCatalog
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvDescriptivesSpec
import org.jamovi.mobile.shared.analysis.generated.JmvTtestISSpec
import org.jamovi.mobile.shared.analysis.generated.ScatrJmvbarSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AnalysisYamlCodegenTest {

    @Test
    fun generatesAll28JmvAnd6PlotsSpecsWithoutManualEdits() {
        val jmv = JamoviGeneratedCatalog.modules.firstOrNull { it.name == "jmv" }
        val scatr = JamoviGeneratedCatalog.modules.firstOrNull { it.name == "scatr" }
        assertNotNull(jmv)
        assertNotNull(scatr)

        assertEquals(28, jmv.analyses.size, "Expected 28 jmv analyses, got ${jmv.analyses.map { it.name }}")
        assertEquals(6, scatr.analyses.size, "Expected 6 plots/scatr analyses, got ${scatr.analyses.map { it.name }}")
        assertEquals(34, JamoviGeneratedCatalog.allAnalyses.size)

        for (spec in JamoviGeneratedCatalog.allAnalyses) {
            assertTrue(spec.name.isNotBlank(), "Analysis name must not be blank")
            assertTrue(spec.ns.isNotBlank(), "Analysis ns must not be blank for ${spec.name}")
            assertTrue(spec.title.isNotBlank(), "Analysis title must not be blank for ${spec.name}")
            val pb = AnalysisOptionsCodec.toPB(spec.defaultOptionValues())
            assertTrue(pb.hasNames)
            assertEquals(pb.names.size, pb.options.size)
        }

        assertNotNull(JamoviGeneratedCatalog.findAnalysis("jmv", "descriptives"))
        assertNotNull(JamoviGeneratedCatalog.findAnalysis("jmv", "ttestIS"))
        assertNotNull(JamoviGeneratedCatalog.findAnalysis("jmv", "anova"))
        assertNotNull(JamoviGeneratedCatalog.findAnalysis("scatr", "jmvbar"))
        assertNotNull(JamoviGeneratedCatalog.findAnalysis("scatr", "scat"))

        // Verify UI nodes and i18n catalog parsing
        assertTrue(JmvDescriptivesSpec.spec.uiNodes.isNotEmpty())
        assertTrue(JmvAnovaSpec.spec.uiNodes.isNotEmpty())
        assertTrue(ScatrJmvbarSpec.spec.uiNodes.isNotEmpty())
        assertTrue(jmv.translations.isNotEmpty(), "Expected jmv i18n .po catalogs")
        assertTrue(scatr.translations.isNotEmpty(), "Expected scatr i18n .po catalogs")
    }

    @Test
    fun generatedAnalysisOptionsSerializeIdenticallyToClientOptionsPb() {
        // Build expected AnalysisOptions manually matching client/main/optionspb.ts for a nested arrayify + map case:
        // { vars: ["len"], group: "supp", students: true, ciWidth: 95.0, postHoc: [["dose", "supp"], "len"], flags: { a: 1, b: null } }
        val input = linkedMapOf<String, OptionValue>(
            "vars" to OptionValue.ListVal(listOf(OptionValue.StringVal("len"))),
            "group" to OptionValue.StringVal("supp"),
            "students" to OptionValue.BoolVal(true),
            "ciWidth" to OptionValue.DoubleVal(95.0),
            "postHoc" to OptionValue.ListVal(
                listOf(
                    OptionValue.ListVal(listOf(OptionValue.StringVal("dose"), OptionValue.StringVal("supp"))),
                    OptionValue.StringVal("len"),
                ),
            ),
            "flags" to OptionValue.MapVal(
                linkedMapOf(
                    "a" to OptionValue.IntVal(1),
                    "b" to OptionValue.NullVal,
                ),
            ),
        )

        val expectedPB = AnalysisOptions(
            hasNames = true,
            names = listOf("vars", "group", "students", "ciWidth", "postHoc", "flags"),
            options = listOf(
                AnalysisOption(
                    c = AnalysisOptions(
                        hasNames = false,
                        options = listOf(AnalysisOption(s = "len")),
                    ),
                ),
                AnalysisOption(s = "supp"),
                AnalysisOption(o = AnalysisOption.Other.TRUE),
                AnalysisOption(d = 95.0),
                AnalysisOption(
                    c = AnalysisOptions(
                        hasNames = false,
                        options = listOf(
                            AnalysisOption(
                                c = AnalysisOptions(
                                    hasNames = false,
                                    options = listOf(AnalysisOption(s = "dose"), AnalysisOption(s = "supp")),
                                ),
                            ),
                            AnalysisOption(
                                c = AnalysisOptions(
                                    hasNames = false,
                                    options = listOf(AnalysisOption(s = "len")),
                                ),
                            ),
                        ),
                    ),
                ),
                AnalysisOption(
                    c = AnalysisOptions(
                        hasNames = true,
                        names = listOf("a", "b"),
                        options = listOf(
                            AnalysisOption(i = 1),
                            AnalysisOption(o = AnalysisOption.Other.NONE),
                        ),
                    ),
                ),
            ),
        )

        val actualPB = AnalysisOptionsCodec.toPB(input)
        assertContentEquals(
            AnalysisOptions.ADAPTER.encode(expectedPB),
            AnalysisOptions.ADAPTER.encode(actualPB),
        )
        val expectedDecoded = LinkedHashMap(input).apply {
            this["postHoc"] = OptionValue.ListVal(
                listOf(
                    OptionValue.ListVal(listOf(OptionValue.StringVal("dose"), OptionValue.StringVal("supp"))),
                    OptionValue.ListVal(listOf(OptionValue.StringVal("len"))),
                ),
            )
        }
        assertEquals(expectedDecoded, AnalysisOptionsCodec.fromPB(actualPB))

        // Verify generated typed spec builder produces valid PB matching defaults + overrides
        val ttestPB = JmvTtestISSpec.buildAnalysisOptionsPB(
            mapOf(
                JmvTtestISSpec.Options.VARS to OptionValue.ListVal(listOf(OptionValue.StringVal("len"))),
                JmvTtestISSpec.Options.GROUP to OptionValue.StringVal("supp"),
                JmvTtestISSpec.Options.WELCHS to OptionValue.BoolVal(true),
            ),
        )
        val decoded = AnalysisOptionsCodec.fromPB(ttestPB)
        assertEquals(OptionValue.ListVal(listOf(OptionValue.StringVal("len"))), decoded["vars"])
        assertEquals(OptionValue.StringVal("supp"), decoded["group"])
        assertEquals(OptionValue.BoolVal(true), decoded["welchs"])
        assertEquals(OptionValue.BoolVal(true), decoded["students"])
    }
}
