package org.jamovi.mobile.shared.analysis

import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.Authors
import jamovi.coms.ColumnType
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetSchema
import jamovi.coms.Reference
import jamovi.coms.ResultsArray
import jamovi.coms.ResultsCell
import jamovi.coms.ResultsColumn
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsGroup
import jamovi.coms.ResultsTable
import jamovi.coms.ResultsTableNote
import jamovi.coms.Sort
import jamovi.coms.Status
import jamovi.coms.VariableLevel
import jamovi.coms.Visible
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.analysis.generated.JamoviGeneratedCatalog
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaRMSpec
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvCfaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvEfaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvLinRegSpec
import org.jamovi.mobile.shared.coms.ComsCloseInfo
import org.jamovi.mobile.shared.coms.ComsWebSocketConnector
import org.jamovi.mobile.shared.coms.ComsWebSocketSession
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.net.AnalysisSummary
import org.jamovi.mobile.shared.net.ModuleDescriptor
import org.jamovi.mobile.shared.results.ApaReferenceRegistry
import org.jamovi.mobile.shared.results.JamoviResultsFormatter
import org.jamovi.mobile.shared.results.ResultsTableHydrator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnalysisFormAndResultsHydrationTest {

    @Test
    fun evaluatesEnableExpressionsAcrossAllYamlIdioms() {
        val opts = mapOf(
            "meanDiff" to OptionValue.BoolVal(true),
            "ci" to OptionValue.BoolVal(false),
            "box" to OptionValue.BoolVal(false),
            "violin" to OptionValue.BoolVal(true),
            "postHocES" to OptionValue.ListVal(listOf(OptionValue.StringVal("d"))),
            "xAxisRangeType" to OptionValue.StringVal("manual"),
            "nFactorMethod" to OptionValue.StringVal("eigen"),
        )
        assertTrue(EnableExpressionEvaluator.isEnabled("(meanDiff)", opts))
        assertFalse(EnableExpressionEvaluator.isEnabled("(meanDiff && ci)", opts))
        assertTrue(EnableExpressionEvaluator.isEnabled("(box || violin || dot)", opts))
        assertTrue(EnableExpressionEvaluator.isEnabled("(postHocES:d)", opts))
        assertFalse(EnableExpressionEvaluator.isEnabled("(postHocES:hedges)", opts))
        assertTrue(EnableExpressionEvaluator.isEnabled("(xAxisRangeType:manual)", opts))
        assertTrue(EnableExpressionEvaluator.isEnabled("(nFactorMethod_eigen)", opts, JmvEfaSpec.spec))
        assertFalse(
            EnableExpressionEvaluator.isEnabled(
                "(nFactorMethod_eigen)",
                opts + ("nFactorMethod" to OptionValue.StringVal("parallel")),
                JmvEfaSpec.spec,
            ),
        )
    }

    @Test
    fun synchronizesAnovaRmLinRegAndCfaDerivedModelOptions() {
        // 1. Factorial ANOVA: factors -> full factorial modelTerms & contrasts
        val anovaInit = AnalysisOptionSynchronizer.initializeOptions(
            spec = JmvAnovaSpec.spec,
            overrides = mapOf(
                "dep" to OptionValue.StringVal("len"),
                "factors" to OptionValue.ListVal(listOf(OptionValue.StringVal("supp"), OptionValue.StringVal("dose"))),
            ),
        )
        val anovaTerms = AnalysisOptionSynchronizer.extractTermList(anovaInit["modelTerms"])
        assertEquals(listOf(listOf("supp"), listOf("dose"), listOf("supp", "dose")), anovaTerms)

        // 2. Repeated Measures ANOVA: 2x2 rm -> 4 Cartesian rmCells + rmTerms
        val rmInit = AnalysisOptionSynchronizer.initializeOptions(
            spec = JmvAnovaRMSpec.spec,
            overrides = mapOf(
                "rm" to OptionValue.ListVal(
                    listOf(
                        OptionValue.MapVal(
                            mapOf(
                                "label" to OptionValue.StringVal("Time"),
                                "levels" to OptionValue.ListVal(listOf(OptionValue.StringVal("Pre"), OptionValue.StringVal("Post"))),
                            ),
                        ),
                        OptionValue.MapVal(
                            mapOf(
                                "label" to OptionValue.StringVal("Cue"),
                                "levels" to OptionValue.ListVal(listOf(OptionValue.StringVal("Valid"), OptionValue.StringVal("Invalid"))),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val rmCells = (rmInit["rmCells"] as OptionValue.ListVal).items
        assertEquals(4, rmCells.size)
        val rmTerms = AnalysisOptionSynchronizer.extractTermList(rmInit["rmTerms"])
        assertEquals(listOf(listOf("Time"), listOf("Cue"), listOf("Time", "Cue")), rmTerms)

        // 3. Linear Regression: covs + factors -> blocks & refLevels
        val suppCol = GridColumnMeta(
            id = 2,
            datasetIndex = 1,
            displayIndex = 1,
            name = "supp",
            columnType = ColumnType.DATA,
            dataType = DataSetSchema.ColumnSchema.DataType.INTEGER,
            measureType = DataSetSchema.MeasureType.NOMINAL,
            widthDp = 100,
            dps = 0,
            hidden = false,
            active = true,
            orderedLevels = listOf(
                VariableLevel(value_ = 1, label = "OJ"),
                VariableLevel(value_ = 2, label = "VC"),
            ),
        )
        val linRegOpts = AnalysisOptionSynchronizer.initializeOptions(
            spec = JmvLinRegSpec.spec,
            overrides = mapOf(
                "dep" to OptionValue.StringVal("len"),
                "covs" to OptionValue.ListVal(listOf(OptionValue.StringVal("dose"))),
                "factors" to OptionValue.ListVal(listOf(OptionValue.StringVal("supp"))),
            ),
            datasetColumns = listOf(suppCol),
        )
        val block0 = AnalysisOptionSynchronizer.extractTermList((linRegOpts["blocks"] as OptionValue.ListVal).items.first())
        assertEquals(listOf(listOf("dose"), listOf("supp")), block0)
        val ref0 = ((linRegOpts["refLevels"] as OptionValue.ListVal).items.first() as OptionValue.MapVal).entries
        assertEquals(OptionValue.StringVal("supp"), ref0["var"])
        assertEquals(OptionValue.StringVal("OJ"), ref0["ref"])

        // 4. CFA: prunes invalid resCov pairs when indicator variable is removed
        val cfaOpts = AnalysisOptionSynchronizer.initializeOptions(
            spec = JmvCfaSpec.spec,
            overrides = mapOf(
                "factors" to OptionValue.ListVal(
                    listOf(
                        OptionValue.MapVal(
                            mapOf(
                                "label" to OptionValue.StringVal(""),
                                "vars" to OptionValue.ListVal(listOf(OptionValue.StringVal("x1"), OptionValue.StringVal("x2"))),
                            ),
                        ),
                    ),
                ),
                "resCov" to OptionValue.ListVal(
                    listOf(
                        OptionValue.MapVal(mapOf("i1" to OptionValue.StringVal("x1"), "i2" to OptionValue.StringVal("x2"))),
                        OptionValue.MapVal(mapOf("i1" to OptionValue.StringVal("x1"), "i2" to OptionValue.StringVal("x9_removed"))),
                    ),
                ),
            ),
        )
        val firstFactor = ((cfaOpts["factors"] as OptionValue.ListVal).items.first() as OptionValue.MapVal).entries
        assertEquals(OptionValue.StringVal("Factor 1"), firstFactor["label"])
        assertEquals(1, (cfaOpts["resCov"] as OptionValue.ListVal).items.size)
    }

    @Test
    fun hydratesMultiRowHeadersFoldedColumnsFootnotesSyntaxAndApaCitations() {
        val lavaanRef = Reference(
            name = "lavaan",
            type = "article",
            authors = Authors(complete = "Rosseel, Y."),
            year = 2012,
            title = "lavaan: An R Package for Structural Equation Modeling",
            publisher = "Journal of Statistical Software",
            volume = "48",
            issue = "2",
            pages = "1-36",
        )
        val dummyAnalysis = ActiveAnalysisItem(
            analysisId = 2,
            name = "ttestIS",
            ns = "jmv",
            title = "Independent Samples T-Test",
            spec = JamoviGeneratedCatalog.findAnalysis("jmv", "ttestIS"),
            options = emptyMap(),
            references = listOf(lavaanRef),
        )
        val refLookup = ApaReferenceRegistry.buildForAnalyses(listOf(dummyAnalysis))
        assertEquals(3, refLookup.entries.size) // [1] jamovi, [2] R, [3] lavaan
        assertTrue(refLookup.entries[2].formattedApaText.contains("Rosseel, Y. (2012)"))

        val tablePb = ResultsTable(
            notes = listOf(ResultsTableNote(key = "ha", note = "Hₐ μ₁ ≠ μ₂")),
            columns = listOf(
                ResultsColumn(
                    name = "var",
                    title = "",
                    type = "text",
                    combineBelow = true,
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(s = "len")),
                ),
                ResultsColumn(
                    name = "type[stud]",
                    title = "",
                    type = "text",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(s = "Student's t")),
                ),
                ResultsColumn(
                    name = "type[welch]",
                    title = "",
                    type = "text",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(s = "Welch's t")),
                ),
                ResultsColumn(
                    name = "stat[stud]",
                    title = "Statistic",
                    type = "number",
                    sortable = true,
                    hasSortKeys = true,
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = -1.915268, sortKey = 1)),
                ),
                ResultsColumn(
                    name = "stat[welch]",
                    title = "Statistic",
                    type = "number",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = -1.915268, format = JamoviResultsFormatter.FORMAT_NEGATIVE)),
                ),
                ResultsColumn(
                    name = "p[stud]",
                    title = "p",
                    type = "number",
                    format = "zto,pvalue",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = 0.00012, footnotes = listOf("Levene's test is significant (p < .05)"))),
                ),
                ResultsColumn(
                    name = "p[welch]",
                    title = "p",
                    type = "number",
                    format = "zto,pvalue",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = 0.06063)),
                ),
                ResultsColumn(
                    name = "cilow[stud]",
                    title = "Lower",
                    superTitle = "95% Confidence Interval",
                    type = "number",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = -7.57)),
                ),
                ResultsColumn(
                    name = "cilow[welch]",
                    title = "Lower",
                    superTitle = "95% Confidence Interval",
                    type = "number",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = -7.59)),
                ),
                ResultsColumn(
                    name = "cihigh[stud]",
                    title = "Upper",
                    superTitle = "95% Confidence Interval",
                    type = "number",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = 0.17)),
                ),
                ResultsColumn(
                    name = "cihigh[welch]",
                    title = "Upper",
                    superTitle = "95% Confidence Interval",
                    type = "number",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = 0.19)),
                ),
            ),
        )

        val elem = ResultsElement(
            name = "ttest",
            title = "Independent Samples T-Test",
            status = AnalysisStatus.ANALYSIS_COMPLETE,
            table = tablePb,
            refs = listOf("jamovi", "lavaan"),
        )

        val hydrated = ResultsTableHydrator.hydrateTable(
            element = elem,
            table = tablePb,
            moduleNs = "jmv",
            referenceLookup = refLookup,
        )

        // 11 raw `[stud]`/`[welch]` columns fold into 6 physical columns and 2 stacked rows!
        assertEquals(6, hydrated.headers.size)
        assertEquals(2, hydrated.rows.size)
        // Super-header spans empty(4) + "95% Confidence Interval"(colSpan = 2)
        assertEquals(2, hydrated.superHeaders.size)
        assertEquals("95% Confidence Interval", hydrated.superHeaders[1].title)
        assertEquals(2, hydrated.superHeaders[1].colSpan)

        // combineBelow suppresses repeated "len" on folded row 1
        assertEquals("len", hydrated.rows[0][0].text)
        assertEquals("", hydrated.rows[1][0].text)

        // Unicode minus and p-value `< .001` + `.061` + footnote `ᵃ`
        assertEquals("\u22121.92", hydrated.rows[0][2].text)
        assertTrue(hydrated.rows[1][2].isNegativeHighlight)
        assertEquals("<\u2009.001", hydrated.rows[0][3].text)
        assertEquals("\u1D43", hydrated.rows[0][3].superscripts)
        assertEquals(".061", hydrated.rows[1][3].text)
        assertEquals(1, hydrated.footnotes.size)
        assertEquals("Levene's test is significant (p < .05)", hydrated.footnotes[0].text)
        assertEquals(listOf(1, 3), hydrated.citationNumbers)

        // R Syntax element visibility toggles with syntaxMode
        val syntaxElem = ResultsElement(
            name = "syntax",
            preformatted = "jmv::ttestIS(data = data, vars = len, group = supp)",
            visible = Visible.DEFAULT_NO,
        )
        assertFalse(ResultsTableHydrator.isElementVisible(syntaxElem, syntaxMode = false))
        assertTrue(ResultsTableHydrator.isElementVisible(syntaxElem, syntaxMode = true))

        // Sortable column check
        val sortTable = ResultsTable(
            columns = listOf(
                ResultsColumn(
                    name = "item",
                    title = "Item",
                    type = "text",
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(s = "B"), ResultsCell(s = "A")),
                ),
                ResultsColumn(
                    name = "score",
                    title = "Score",
                    type = "number",
                    sortable = true,
                    hasSortKeys = true,
                    visible = Visible.YES,
                    cells = listOf(ResultsCell(d = 20.0, sortKey = 2), ResultsCell(d = 10.0, sortKey = 1)),
                ),
            ),
        )
        val sortedHydrated = ResultsTableHydrator.hydrateTable(
            element = ResultsElement(name = "s", table = sortTable),
            table = sortTable,
            sortOverride = Sort(sortBy = "score", sortDesc = false),
        )
        assertEquals("A", sortedHydrated.rows[0][0].text)
        assertEquals("B", sortedHydrated.rows[1][0].text)
    }

    @Test
    fun guardsThirdPartyCustomJsModulesWithoutCrashing() = runTest {
        val serverMods = listOf(
            ModuleDescriptor(
                name = "jmv",
                title = "Base",
                version = "2.5.0",
                analyses = listOf(AnalysisSummary(name = "ttestIS", ns = "jmv", title = "Independent Samples T-Test")),
            ),
            ModuleDescriptor(
                name = "gamlj3",
                title = "GAMLj3 General Linear Models",
                version = "3.0.0",
                analyses = listOf(AnalysisSummary(name = "gamljMixed", ns = "gamlj3", title = "Mixed Model")),
            ),
        )
        val inspected = ModuleCompatibilityChecker.inspectServerModules(serverMods)
        assertEquals(2, inspected.size)
        assertTrue(inspected[0].hasCompiledYamlSpec)
        assertFalse(inspected[1].hasCompiledYamlSpec)
        assertEquals(
            "https://stats.example.com/analyses/gamlj3/gamljMixed/analysisui.html?instance=inst-1&analysisId=4",
            ModuleCompatibilityChecker.buildAnalysisUiFallbackUrl("https://stats.example.com/", "inst-1", 4, "gamlj3", "gamljMixed"),
        )

        val noopConnector = object : ComsWebSocketConnector {
            override suspend fun connect(instanceId: String): ComsWebSocketSession {
                val ch = Channel<ByteArray>(Channel.UNLIMITED)
                return object : ComsWebSocketSession {
                    override suspend fun sendBinary(bytes: ByteArray) {
                        val req = JamoviWireCodec.decodeComsMessage(bytes)
                        val resp = AnalysisResponse(
                            instanceId = instanceId,
                            analysisId = 2,
                            ns = "gamlj3",
                            name = "gamljMixed",
                            title = "Mixed Model",
                            status = AnalysisStatus.ANALYSIS_INITED,
                            results = ResultsElement(
                                name = "gamljMixed",
                                title = "Mixed Model",
                                group = ResultsGroup(
                                    elements = listOf(
                                        ResultsElement(
                                            name = "arr",
                                            array = ResultsArray(layout = ResultsArray.LayoutType.LIST_SELECT),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        ch.send(
                            JamoviWireCodec.encodeComsMessage(
                                ComsMessage(
                                    id = req.id,
                                    instanceId = instanceId,
                                    payloadType = JamoviComsClient.PAYLOAD_ANALYSIS_RESPONSE,
                                    payload = AnalysisResponse.ADAPTER.encode(resp).toByteString(),
                                    status = Status.COMPLETE,
                                ),
                            ),
                        )
                    }
                    override suspend fun receiveBinaryOrNull(): ByteArray? = ch.receiveCatching().getOrNull()
                    override suspend fun closeCleanly(reason: String) { ch.close() }
                    override fun forceAbandon(reason: String) { ch.close() }
                    override suspend fun awaitCloseInfo(): ComsCloseInfo = ComsCloseInfo(1000, "ok")
                }
            }
        }
        val coms = JamoviComsClient(noopConnector, parentContext = backgroundScope.coroutineContext)
        coms.connect("inst-custom")
        val sessionStore = AnalysisSessionStore(coms, parentContext = backgroundScope.coroutineContext)
        try {
            sessionStore.loadInitial("inst-custom")
            val opened = sessionStore.openExternalModuleAnalysis(
                ns = "gamlj3",
                name = "gamljMixed",
                title = "Mixed Model",
                sendServerInit = true,
            ).getOrThrow()
            assertTrue(opened.isCustomJsFallback)
            assertEquals("gamlj3", opened.ns)
        } finally {
            sessionStore.close()
            coms.close()
        }
    }
}
