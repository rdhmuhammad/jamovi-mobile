package org.jamovi.mobile.shared.live

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisStatus
import jamovi.coms.ResultsElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.OptionValue
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaOneWSpec
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaRMSpec
import org.jamovi.mobile.shared.analysis.generated.JmvCfaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvDescriptivesSpec
import org.jamovi.mobile.shared.analysis.generated.JmvLinRegSpec
import org.jamovi.mobile.shared.analysis.generated.JmvTtestISSpec
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.datagrid.ComputedVariableRequest
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.FilterRuleRequest
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.datagrid.RecodeConditionRule
import org.jamovi.mobile.shared.datagrid.RecodedVariableRequest
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import org.jamovi.mobile.shared.results.ApaReferenceRegistry
import org.jamovi.mobile.shared.results.HydratedResultsTable
import org.jamovi.mobile.shared.results.ResultsTableHydrator
import java.io.File
import kotlin.math.abs
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end live Docker HTTPS/WSS integration verification for:
 * - `JM-304`: `LOG(len)`, `BOXCOX(len)`, syntax-error `formulaMessage`, `RECODED` transform,
 *   `FILTER`, and automatic dependent R analysis recomputation.
 * - `JM-402`: `ttestIS`, `anovaOneW`, `anovaRM`, `linReg`, and `cfa` `INIT`/`RUN` via `AnalysisSessionStore`.
 * - `JM-403`: `ResultsTableHydrator` multi-row headers, `[...]` folding, footnotes, R syntax, and APA citations.
 * - `JM-405`: Custom-JS `.jmo` third-party module guard.
 */
class Phase3And4LiveEndToEndIntegrationTest {

    @Test
    fun verifiesJm304ComputedRecodedFilterAndDependentAnalysisOnLiveDockerServer() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")
        val savPath = System.getenv("JAMOVI_LIVE_SAV_PATH") ?: error("JAMOVI_LIVE_SAV_PATH required")

        val config = JamoviServerConfig(
            baseUrl = baseUrl,
            bearerTokenProvider = { jwt },
            acceptLanguage = "en",
            requestTimeoutMs = 60_000L,
        )
        val http = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(File(caCertPath).readText())),
        )
        val coms = JamoviComsClient(KtorComsWebSocketConnector(http.httpClient, config))
        val gridStore = DataSetGridStore(coms, tileRows = 16, tileCols = 8, prefetchTiles = 0)
        val analysisStore = AnalysisSessionStore(coms)

        try {
            val opened = http.openFile("Tooth Growth.sav", File(savPath).readBytes())
            val instId = assertIs<OpenResult.Ok>(opened).instanceId!!
            coms.connect(instId)
            coms.requestInstance(instId)
            val info = coms.requestInfo(instId)

            gridStore.loadInitial(instId, "Tooth Growth", info, GridViewport(0, 15, 0, 7))
            analysisStore.loadInitial(instId, info, gridStore.state.value.dataAndDerivedColumns)

            // 1. Create computed column `log_len` using `LOG(len)` -> server evaluates `LN(len)`
            val logOut = gridStore.upsertComputedVariable(
                ComputedVariableRequest(name = "log_len", formula = "LOG(len)"),
            ).getOrThrow()
            assertNull(logOut.formulaError, "Unexpected LOG(len) error: ${logOut.formulaError}")
            gridStore.onViewportChanged(GridViewport(0, 15, 0, 7))
            val logColIdx = gridStore.state.value.visibleColumns.indexOfFirst { it.name == "log_len" }
            assertTrue(logColIdx >= 0)
            val row0Log = gridStore.cellAt(0, logColIdx).value.formatForDisplay().toDouble()
            assertTrue(abs(row0Log - ln(4.2)) < 0.02, "Expected ln(4.2)≈1.435, got $row0Log")

            // 2. Create computed column `bc_len` using `BOXCOX(len)` -> server evaluates SciPy Box-Cox
            val bcOut = gridStore.upsertComputedVariable(
                ComputedVariableRequest(name = "bc_len", formula = "BOXCOX(len)"),
            ).getOrThrow()
            assertNull(bcOut.formulaError, "Unexpected BOXCOX(len) error: ${bcOut.formulaError}")
            gridStore.onViewportChanged(GridViewport(0, 15, 0, 7))
            val bcColIdx = gridStore.state.value.visibleColumns.indexOfFirst { it.name == "bc_len" }
            assertTrue(bcColIdx >= 0)
            val row0Bc = gridStore.cellAt(0, bcColIdx).value.formatForDisplay().toDouble()
            assertTrue(row0Bc.isFinite() && row0Bc > 0.0, "Expected finite positive BOXCOX(4.2), got $row0Bc")

            // 3. Start dependent `jmv::descriptives` on `log_len` and `bc_len`, then mutate `len[0]` (`4.2 -> 12.0`)
            //    and confirm both `log_len[0]` and the active R analysis automatically recompute!
            val descCreated = analysisStore.createAnalysis(
                spec = JmvDescriptivesSpec.spec,
                datasetColumns = gridStore.state.value.dataAndDerivedColumns,
                initialOverrides = mapOf(
                    JmvDescriptivesSpec.Options.VARS to OptionValue.ListVal(
                        listOf(OptionValue.StringVal("log_len"), OptionValue.StringVal("bc_len")),
                    ),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()

            val initialDesc = awaitAnalysisComplete(analysisStore, descCreated.analysisId)
            val initialMeanLog = extractFirstMeanFromDescriptives(initialDesc.results!!)

            gridStore.editCell(0, 0, "25.0").getOrThrow()
            gridStore.onViewportChanged(GridViewport(0, 15, 0, 7))
            val updatedRow0Log = gridStore.cellAt(0, logColIdx).value.formatForDisplay().toDouble()
            assertTrue(abs(updatedRow0Log - ln(25.0)) < 0.02, "Expected ln(25.0)≈3.22, got $updatedRow0Log")

            var lastObservedMean = initialMeanLog
            var lastStatus = initialDesc.status
            val recomputedDesc = runCatching {
                withTimeout(25_000L) {
                    while (true) {
                        val cur = analysisStore.state.value.analyses.first { it.analysisId == descCreated.analysisId }
                        lastStatus = cur.status
                        if (cur.status == AnalysisStatus.ANALYSIS_COMPLETE && cur.results != null) {
                            val m = extractFirstMeanFromDescriptives(cur.results)
                            lastObservedMean = m
                            if (abs(m - initialMeanLog) > 1e-3) break
                        }
                        delay(150)
                    }
                    analysisStore.state.value.analyses.first { it.analysisId == descCreated.analysisId }
                }
            }.getOrElse { err ->
                val cur = analysisStore.state.value.analyses.first { it.analysisId == descCreated.analysisId }
                val tbls = cur.results?.let { collectAllHydratedTables(it, "jmv") }.orEmpty()
                error(
                    "Timed out waiting for dependent recompute: initialMeanLog=$initialMeanLog, " +
                        "lastObservedMean=$lastObservedMean, status=$lastStatus, rev=${cur.revision}, " +
                        "opts=${cur.options[JmvDescriptivesSpec.Options.VARS]}, " +
                        "headers=${tbls.firstOrNull()?.headers?.map { it.name to it.title }}, " +
                        "rows=${tbls.firstOrNull()?.rows?.map { r -> r.map { it.text } }} (${err.message})",
                )
            }
            val updatedMeanLog = extractFirstMeanFromDescriptives(recomputedDesc.results!!)
            assertTrue(updatedMeanLog > initialMeanLog, "Expected dependent descriptives mean to increase ($initialMeanLog -> $updatedMeanLog)")

            // 4. Verify invalid formula surfaces server syntax/function error cleanly without crashing
            val badOut = gridStore.upsertComputedVariable(
                ComputedVariableRequest(name = "bad_col", formula = "NON_EXISTENT_FN(len)"),
            ).getOrThrow()
            assertNotNull(badOut.formulaError)
            assertTrue(badOut.formulaError!!.contains("NON_EXISTENT_FN"), "Unexpected formulaError: ${badOut.formulaError}")
            gridStore.deleteVariable(badOut.column!!.id).getOrThrow()

            // 5. Verify Recoded variable (`TransformSchema` + `RECODED` column)
            val lenColId = gridStore.state.value.visibleColumns.first { it.name == "len" }.id
            val recodeOut = gridStore.upsertRecodedVariable(
                RecodedVariableRequest(
                    name = "len_band",
                    sourceColumnId = lenColId,
                    transformName = "Len Band",
                    rules = listOf(RecodeConditionRule("> 20", "'High'")),
                    elseExpr = "'Low'",
                ),
            ).getOrThrow()
            assertNull(recodeOut.formulaError, "Unexpected recode error: ${recodeOut.formulaError}")
            gridStore.onViewportChanged(GridViewport(0, 15, 0, 7))
            val recodeIdx = gridStore.state.value.visibleColumns.indexOfFirst { it.name == "len_band" }
            assertEquals("High", gridStore.cellAt(0, recodeIdx).value.formatForDisplay()) // row 0 len is now 25.0 > 20!

            // 6. Verify Filter editor (`len > 20`) + `setFiltersVisible(false)`
            val filterOut = gridStore.upsertFilterRule(
                FilterRuleRequest(formula = "len > 20", active = true),
            ).getOrThrow()
            assertNull(filterOut.formulaError)
            gridStore.setFiltersVisible(false).getOrThrow()
            assertEquals(29, gridStore.state.value.rowCountExFiltered) // 28 original + edited row 0 (25.0) = 29

            println("[LIVE-OK] JM-304: LOG(len), BOXCOX(len), dependent R recompute, syntax error, recode, and filter verified!")
        } finally {
            analysisStore.close()
            gridStore.close()
            coms.close()
            http.close()
        }
    }

    @Test
    fun verifiesJm402Jm403Jm405AllFiveBenchmarkedAnalysesAndHydratedResultsOnLiveDockerServer() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")

        val config = JamoviServerConfig(
            baseUrl = baseUrl,
            bearerTokenProvider = { jwt },
            acceptLanguage = "en",
            requestTimeoutMs = 90_000L,
        )
        val http = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(File(caCertPath).readText())),
        )
        val coms = JamoviComsClient(KtorComsWebSocketConnector(http.httpClient, config))
        val gridStore = DataSetGridStore(coms, prefetchTiles = 0)
        val analysisStore = AnalysisSessionStore(coms)

        try {
            // Build a rich 60-row multi-purpose CSV supporting all 5 analyses:
            // - Continuous outcome `score`, grouping factor `group` (A/B), 3-level factor `dose_grp` (Low/Med/High),
            // - Continuous predictor `age`,
            // - Repeated measures `rm_pre`, `rm_mid`, `rm_post`,
            // - 6 correlated CFA indicators `x1, x2, x3` (Factor 1) & `x4, x5, x6` (Factor 2).
            val csvBytes = buildBenchmarkCsv().encodeToByteArray()
            val opened = http.openFile("benchmark_suite.csv", csvBytes)
            val instId = assertIs<OpenResult.Ok>(opened).instanceId!!

            coms.connect(instId)
            coms.requestInstance(instId)
            val info = coms.requestInfo(instId)

            gridStore.loadInitial(instId, "Benchmark Suite", info, GridViewport(0, 15, 0, 11))
            val datasetCols = gridStore.state.value.dataAndDerivedColumns
            analysisStore.loadInitial(instId, info, datasetCols)

            // 1) Independent Samples T-Test (`jmv::ttestIS`): INIT -> updateOptions(RUN)
            val ttest = analysisStore.createAnalysis(
                spec = JmvTtestISSpec.spec,
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.INIT,
            ).getOrThrow()
            analysisStore.updateOptions(
                analysisId = ttest.analysisId,
                updates = mapOf(
                    JmvTtestISSpec.Options.VARS to OptionValue.ListVal(listOf(OptionValue.StringVal("score"))),
                    JmvTtestISSpec.Options.GROUP to OptionValue.StringVal("group"),
                    JmvTtestISSpec.Options.STUDENTS to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.WELCHS to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.MEAN_DIFF to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.CI to OptionValue.BoolVal(true),
                ),
                datasetColumns = datasetCols,
            ).getOrThrow()
            val ttestDone = awaitAnalysisComplete(analysisStore, ttest.analysisId)
            val ttestHydrated = collectAllHydratedTables(ttestDone.results!!, "jmv")
            assertTrue(ttestHydrated.isNotEmpty(), "Expected hydrated table in ttestIS")
            assertEquals(2, ttestHydrated.first().rows.size, "Expected folded Student's + Welch's rows in ttestIS")
            assertTrue(ttestHydrated.first().superHeaders.any { it.title.contains("Confidence Interval") && it.colSpan == 2 })

            // 2) One-Way ANOVA (`jmv::anovaOneW`)
            val oneWay = analysisStore.createAnalysis(
                spec = JmvAnovaOneWSpec.spec,
                datasetColumns = datasetCols,
                initialOverrides = mapOf(
                    JmvAnovaOneWSpec.Options.DEPS to OptionValue.ListVal(listOf(OptionValue.StringVal("score"))),
                    JmvAnovaOneWSpec.Options.GROUP to OptionValue.StringVal("dose_grp"),
                    JmvAnovaOneWSpec.Options.WELCHS to OptionValue.BoolVal(true),
                    JmvAnovaOneWSpec.Options.FISHERS to OptionValue.BoolVal(true),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val oneWayDone = awaitAnalysisComplete(analysisStore, oneWay.analysisId)
            val oneWayTables = collectAllHydratedTables(oneWayDone.results!!, "jmv")
            assertEquals(2, oneWayTables.first().rows.size, "Expected Welch's + Fisher's rows in anovaOneW")

            // 3) Repeated Measures ANOVA (`jmv::anovaRM`)
            val rmAnova = analysisStore.createAnalysis(
                spec = JmvAnovaRMSpec.spec,
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.INIT,
            ).getOrThrow()
            analysisStore.updateOptions(
                analysisId = rmAnova.analysisId,
                updates = mapOf(
                    JmvAnovaRMSpec.Options.RM to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("Time"),
                                    "levels" to OptionValue.ListVal(
                                        listOf(
                                            OptionValue.StringVal("Pre"),
                                            OptionValue.StringVal("Mid"),
                                            OptionValue.StringVal("Post"),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.INIT,
            ).getOrThrow()
            analysisStore.updateOptions(
                analysisId = rmAnova.analysisId,
                updates = mapOf(
                    JmvAnovaRMSpec.Options.RM_CELLS to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(linkedMapOf("measure" to OptionValue.StringVal("rm_pre"), "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Pre"))))),
                            OptionValue.MapVal(linkedMapOf("measure" to OptionValue.StringVal("rm_mid"), "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Mid"))))),
                            OptionValue.MapVal(linkedMapOf("measure" to OptionValue.StringVal("rm_post"), "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Post"))))),
                        ),
                    ),
                    JmvAnovaRMSpec.Options.SPHER_TESTS to OptionValue.BoolVal(true),
                ),
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val rmDone = awaitAnalysisComplete(analysisStore, rmAnova.analysisId)
            val rmTables = collectAllHydratedTables(rmDone.results!!, "jmv")
            assertTrue(rmTables.size >= 2, "Expected Within/Between Subjects tables in anovaRM")
            assertTrue(rmTables.first().notes.any { it.contains("Type 3") })

            // 4) Linear Regression (`jmv::linReg`) — auto-syncs `blocks` & `refLevels`!
            val linReg = analysisStore.createAnalysis(
                spec = JmvLinRegSpec.spec,
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.INIT,
            ).getOrThrow()
            analysisStore.updateOptions(
                analysisId = linReg.analysisId,
                updates = mapOf(
                    JmvLinRegSpec.Options.DEP to OptionValue.StringVal("score"),
                    JmvLinRegSpec.Options.COVS to OptionValue.ListVal(listOf(OptionValue.StringVal("age"))),
                    JmvLinRegSpec.Options.FACTORS to OptionValue.ListVal(listOf(OptionValue.StringVal("group"))),
                    JmvLinRegSpec.Options.CI to OptionValue.BoolVal(true),
                ),
                datasetColumns = datasetCols,
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val linRegDone = awaitAnalysisComplete(analysisStore, linReg.analysisId)
            val linRegTables = collectAllHydratedTables(linRegDone.results!!, "jmv")
            assertTrue(linRegTables.size >= 2, "Expected Model Fit + Coefficients tables in linReg")

            // 5) Confirmatory Factor Analysis (`jmv::cfa` via R `lavaan`)
            val cfa = analysisStore.createAnalysis(
                spec = JmvCfaSpec.spec,
                datasetColumns = datasetCols,
                initialOverrides = mapOf(
                    JmvCfaSpec.Options.FACTORS to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("Visual"),
                                    "vars" to OptionValue.ListVal(
                                        listOf(OptionValue.StringVal("x1"), OptionValue.StringVal("x2"), OptionValue.StringVal("x3")),
                                    ),
                                ),
                            ),
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("Textual"),
                                    "vars" to OptionValue.ListVal(
                                        listOf(OptionValue.StringVal("x4"), OptionValue.StringVal("x5"), OptionValue.StringVal("x6")),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    JmvCfaSpec.Options.CI to OptionValue.BoolVal(true),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val cfaDone = awaitAnalysisComplete(analysisStore, cfa.analysisId)

            val refLookup = ApaReferenceRegistry.buildForAnalyses(analysisStore.state.value.analyses)
            assertTrue(refLookup.entries.size >= 3, "Expected jamovi, R, and module/package APA references: ${refLookup.entries}")
            val cfaTables = collectAllHydratedTables(cfaDone.results!!, "jmv", refLookup)
            assertTrue(cfaTables.size >= 3, "Expected Factor Loadings, Covariances, and Fit Measures in CFA")
            // Factor Covariances includes `ᵃ fixed parameter` footnote
            assertTrue(cfaTables.any { tbl -> tbl.footnotes.any { it.text.contains("fixed", ignoreCase = true) } })
            // Verify R Syntax element is present in ResultsElement tree when syntaxMode = true
            assertTrue(hasVisibleSyntaxNode(cfaDone.results))

            // 6) Custom-JS `.jmo` third-party module guard (`JM-405`)
            val customFallback = analysisStore.openExternalModuleAnalysis(
                ns = "customjmo",
                name = "customAnalysis",
                title = "Third-Party Custom JS Analysis",
                sendServerInit = false,
            ).getOrThrow()
            assertTrue(customFallback.isCustomJsFallback)

            println("[LIVE-OK] JM-402/JM-403/JM-405: ttestIS, anovaOneW, anovaRM, linReg, CFA, ResultsTableHydrator, R syntax, APA citations, and .jmo guard verified on live Docker R 4.6!")
        } finally {
            analysisStore.close()
            gridStore.close()
            coms.close()
            http.close()
        }
    }

    private suspend fun awaitAnalysisComplete(
        store: AnalysisSessionStore,
        analysisId: Int,
    ) = withTimeout(60_000L) {
        while (true) {
            val item = store.state.value.analyses.firstOrNull { it.analysisId == analysisId }
            if (item != null) {
                if (item.status == AnalysisStatus.ANALYSIS_COMPLETE && item.results != null) {
                    return@withTimeout item
                }
                if (item.status == AnalysisStatus.ANALYSIS_ERROR) {
                    error("Analysis #$analysisId (${item.ns}::${item.name}) failed: ${item.error?.message}")
                }
            }
            delay(150)
        }
        @Suppress("UNREACHABLE_CODE")
        error("Timed out")
    }

    private fun extractFirstMeanFromDescriptives(root: ResultsElement): Double {
        val tables = collectAllHydratedTables(root, "jmv")
        val descTable = tables.firstOrNull() ?: error("Missing descriptives table")
        val meanLabels = setOf("mean", "rerata", "rata-rata")
        val meanRow = descTable.rows.firstOrNull { row ->
            row.any { cell -> cell.text.trim().lowercase() in meanLabels }
        }
        if (meanRow != null) {
            val rowNum = meanRow.mapNotNull { it.text.replace('\u2212', '-').toDoubleOrNull() }.firstOrNull()
            if (rowNum != null) return rowNum
        }
        val meanColIdx = descTable.headers.indexOfFirst { hdr ->
            hdr.name.startsWith("mean", ignoreCase = true) || hdr.title.trim().lowercase() in meanLabels
        }
        if (meanColIdx >= 0) {
            val colNum = descTable.rows.mapNotNull { row ->
                row.getOrNull(meanColIdx)?.text?.replace('\u2212', '-')?.toDoubleOrNull()
            }.firstOrNull()
            if (colNum != null) return colNum
        }
        // Default jmv::descriptives row order: 0 = N, 1 = Missing, 2 = Mean
        val fallbackRow2 = descTable.rows.getOrNull(2)
            ?.mapNotNull { it.text.replace('\u2212', '-').toDoubleOrNull() }
            ?.firstOrNull()
        if (fallbackRow2 != null) return fallbackRow2
        error("Could not find Mean in descriptives table headers=${descTable.headers.map { it.name }} rows=${descTable.rows}")
    }

    private fun collectAllHydratedTables(
        element: ResultsElement,
        ns: String,
        refs: ApaReferenceRegistry.ReferenceLookup? = null,
    ): List<HydratedResultsTable> {
        val out = mutableListOf<HydratedResultsTable>()
        fun walk(el: ResultsElement) {
            if (el.table != null) {
                out += ResultsTableHydrator.hydrateTable(el, el.table, ns, refs)
            }
            el.group?.elements?.forEach { walk(it) }
            el.array?.header_?.let { walk(it) }
            el.array?.elements?.forEach { walk(it) }
        }
        walk(element)
        return out
    }

    private fun hasVisibleSyntaxNode(element: ResultsElement): Boolean {
        if ((element.name == "syntax" || element.syntax != null) &&
            ResultsTableHydrator.isElementVisible(element, syntaxMode = true)
        ) {
            return true
        }
        if (element.group?.elements?.any { hasVisibleSyntaxNode(it) } == true) return true
        if (element.array?.elements?.any { hasVisibleSyntaxNode(it) } == true) return true
        return false
    }

    private fun buildBenchmarkCsv(): String = buildString {
        appendLine("score,group,dose_grp,age,rm_pre,rm_mid,rm_post,x1,x2,x3,x4,x5,x6")
        // Deterministic pseudo-random generator producing clean 2-factor CFA & RM differences across 80 subjects
        var seed = 424242L
        fun nextGauss(): Double {
            // Box-Muller / Irwin-Hall uniform sum (mean 0, sd 1)
            var sum = 0.0
            repeat(12) {
                seed = (seed * 6364136223846793005L + 1442695040888963407L)
                val u = ((seed ushr 11).toDouble()) / (1L shl 53).toDouble()
                sum += u
            }
            return sum - 6.0
        }

        for (i in 0 until 80) {
            val grp = if (i % 2 == 0) "GroupA" else "GroupB"
            val dose = when (i % 3) {
                0 -> "Low"
                1 -> "Med"
                else -> "High"
            }
            val age = 20 + (i % 35)
            val grpShift = if (grp == "GroupB") 5.5 else 0.0
            val doseShift = (i % 3) * 4.2
            val score = 50.0 + grpShift + doseShift + 0.45 * age + nextGauss() * 2.1

            val subj = nextGauss() * 1.5
            val rmPre = 10.0 + subj + nextGauss() * 0.8
            val rmMid = 14.5 + subj + nextGauss() * 0.8
            val rmPost = 19.2 + subj + nextGauss() * 0.8

            val f1 = nextGauss()
            val f2 = 0.35 * f1 + nextGauss() * 0.9
            val x1 = 5.0 + 0.85 * f1 + nextGauss() * 0.45
            val x2 = 5.0 + 0.78 * f1 + nextGauss() * 0.50
            val x3 = 5.0 + 0.72 * f1 + nextGauss() * 0.52
            val x4 = 5.0 + 0.88 * f2 + nextGauss() * 0.42
            val x5 = 5.0 + 0.81 * f2 + nextGauss() * 0.48
            val x6 = 5.0 + 0.75 * f2 + nextGauss() * 0.51

            fun fmt(v: Double) = ((v * 1000.0).toLong() / 1000.0).toString()
            appendLine("${fmt(score)},$grp,$dose,$age,${fmt(rmPre)},${fmt(rmMid)},${fmt(rmPost)},${fmt(x1)},${fmt(x2)},${fmt(x3)},${fmt(x4)},${fmt(x5)},${fmt(x6)}")
        }
    }
}
