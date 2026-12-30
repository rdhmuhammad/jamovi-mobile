package org.jamovi.mobile.shared.live

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisStatus
import jamovi.coms.DataSetRR
import jamovi.coms.GetSet
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.OptionValue
import org.jamovi.mobile.shared.analysis.generated.JmvAnovaRMSpec
import org.jamovi.mobile.shared.analysis.generated.JmvCfaSpec
import org.jamovi.mobile.shared.analysis.generated.JmvDescriptivesSpec
import org.jamovi.mobile.shared.analysis.generated.JmvTtestISSpec
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import java.io.File
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Live Docker soak, heavy-model (`lavaan` CFA, `BayesFactor` Bayesian t-test, `anovaRM`),
 * multi-session concurrency, and dataset row/column limit verification (`JM-502`).
 */
class Phase5ServerSoakAndLimitsIntegrationTest {

    @Test
    fun verifiesHeavyLavaanBayesFactorAnovaRmAndMaxRowColBoundsOnLiveServer() = runBlocking {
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
            val csvBytes = buildSoakDatasetCsv(rowCount = 500).encodeToByteArray()
            val opened = http.openFile("soak_500.csv", csvBytes)
            val instId = assertIs<OpenResult.Ok>(opened).instanceId!!

            coms.connect(instId)
            coms.requestInstance(instId)
            val info = coms.requestInfo(instId)
            gridStore.loadInitial(instId, "Soak500", info, GridViewport(0, 15, 0, 11))
            val cols = gridStore.state.value.dataAndDerivedColumns
            analysisStore.loadInitial(instId, info, cols)

            // 1. Heavy `BayesFactor` Bayesian Independent Samples T-Test
            val bfStart = System.currentTimeMillis()
            val bfItem = analysisStore.createAnalysis(
                spec = JmvTtestISSpec.spec,
                datasetColumns = cols,
                initialOverrides = mapOf(
                    JmvTtestISSpec.Options.VARS to OptionValue.ListVal(listOf(OptionValue.StringVal("score"))),
                    JmvTtestISSpec.Options.GROUP to OptionValue.StringVal("group"),
                    JmvTtestISSpec.Options.STUDENTS to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.BF to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.BF_PRIOR to OptionValue.DoubleVal(0.707),
                    JmvTtestISSpec.Options.DESC to OptionValue.BoolVal(true),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val bfDone = awaitComplete(analysisStore, bfItem.analysisId)
            val bfMs = System.currentTimeMillis() - bfStart
            assertTrue(bfDone.results != null)

            // 2. Heavy `lavaan` Confirmatory Factor Analysis on 500 rows
            val cfaStart = System.currentTimeMillis()
            val cfaItem = analysisStore.createAnalysis(
                spec = JmvCfaSpec.spec,
                datasetColumns = cols,
                initialOverrides = mapOf(
                    JmvCfaSpec.Options.FACTORS to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("F1"),
                                    "vars" to OptionValue.ListVal(
                                        listOf(
                                            OptionValue.StringVal("x1"),
                                            OptionValue.StringVal("x2"),
                                            OptionValue.StringVal("x3"),
                                        ),
                                    ),
                                ),
                            ),
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("F2"),
                                    "vars" to OptionValue.ListVal(
                                        listOf(
                                            OptionValue.StringVal("x4"),
                                            OptionValue.StringVal("x5"),
                                            OptionValue.StringVal("x6"),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                    JmvCfaSpec.Options.CI to OptionValue.BoolVal(true),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val cfaDone = awaitComplete(analysisStore, cfaItem.analysisId)
            val cfaMs = System.currentTimeMillis() - cfaStart
            assertTrue(cfaDone.results != null)

            // 3. Heavy `anovaRM` (500 rows x 3 RM cells + sphericity)
            val rmStart = System.currentTimeMillis()
            val rmItem = analysisStore.createAnalysis(
                spec = JmvAnovaRMSpec.spec,
                datasetColumns = cols,
                initialOverrides = mapOf(
                    JmvAnovaRMSpec.Options.RM to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "label" to OptionValue.StringVal("Wave"),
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
                    JmvAnovaRMSpec.Options.RM_CELLS to OptionValue.ListVal(
                        listOf(
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "measure" to OptionValue.StringVal("rm_pre"),
                                    "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Pre"))),
                                ),
                            ),
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "measure" to OptionValue.StringVal("rm_mid"),
                                    "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Mid"))),
                                ),
                            ),
                            OptionValue.MapVal(
                                linkedMapOf(
                                    "measure" to OptionValue.StringVal("rm_post"),
                                    "cell" to OptionValue.ListVal(listOf(OptionValue.StringVal("Post"))),
                                ),
                            ),
                        ),
                    ),
                    JmvAnovaRMSpec.Options.SPHER_TESTS to OptionValue.BoolVal(true),
                ),
                perform = AnalysisRequest.Perform.RUN,
            ).getOrThrow()
            val rmDone = awaitComplete(analysisStore, rmItem.analysisId)
            val rmMs = System.currentTimeMillis() - rmStart
            assertTrue(rmDone.results != null)

            // 4. Verify cloud dataset permission bounds (`maxRows=10000`, `maxColumns=100`) reject gracefully
            val overRowRes = runCatching {
                coms.sendDataSetRR(
                    instanceId = instId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        data_ = listOf(
                            DataSetRR.DataBlock(
                                rowStart = 10_005,
                                rowCount = 1,
                                columnStart = 0,
                                columnCount = 1,
                                values = listOf(DataSetRR.DataBlock.CellValue(d = 1.0)),
                            ),
                        ),
                    ),
                )
            }
            assertTrue(overRowRes.isFailure, "Expected server ForbiddenOp when exceeding maxRows=10000")

            val overColRes = runCatching {
                coms.sendDataSetRR(
                    instanceId = instId,
                    request = DataSetRR(
                        op = GetSet.SET,
                        data_ = listOf(
                            DataSetRR.DataBlock(
                                rowStart = 0,
                                rowCount = 1,
                                columnStart = 105,
                                columnCount = 1,
                                values = listOf(DataSetRR.DataBlock.CellValue(d = 1.0)),
                            ),
                        ),
                    ),
                )
            }
            assertTrue(overColRes.isFailure, "Expected server ForbiddenOp when exceeding maxColumns=100")

            // Session must remain healthy after permission rejections
            val healthGet = coms.sendDataSetRR(
                instanceId = instId,
                request = DataSetRR(op = GetSet.GET, incSchema = true, incData = false),
            )
            assertEquals(500, healthGet.schema?.rowCount)
            println(
                "[LIVE-SOAK-OK] 500-row heavy models: BayesFactor=${bfMs}ms, lavaan-CFA=${cfaMs}ms, anovaRM=${rmMs}ms; maxRows/maxColumns gracefully rejected",
            )
        } finally {
            analysisStore.close()
            gridStore.close()
            coms.close()
            http.close()
        }
    }

    @Test
    fun verifiesMultiUserConcurrentSoakAcrossFourSessionsOnLiveServer() = runBlocking {
        val baseUrl = System.getenv("JAMOVI_LIVE_URL")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val caCertPath = System.getenv("JAMOVI_LIVE_CA_CERT_PATH") ?: error("JAMOVI_LIVE_CA_CERT_PATH required")
        val jwt = System.getenv("JAMOVI_LIVE_JWT") ?: error("JAMOVI_LIVE_JWT required")

        val caPem = File(caCertPath).readText()
        val csvBytes = buildSoakDatasetCsv(rowCount = 250).encodeToByteArray()
        val soakStart = System.currentTimeMillis()

        val latencies = coroutineScope {
            (0 until 4).map { sessionIdx ->
                async {
                    val config = JamoviServerConfig(
                        baseUrl = baseUrl,
                        bearerTokenProvider = { jwt },
                        acceptLanguage = "en",
                        requestTimeoutMs = 90_000L,
                    )
                    val http = JamoviHttpClient(
                        config = config,
                        tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(caPem)),
                    )
                    val coms = JamoviComsClient(KtorComsWebSocketConnector(http.httpClient, config))
                    val gridStore = DataSetGridStore(coms, prefetchTiles = 0)
                    val analysisStore = AnalysisSessionStore(coms)
                    try {
                        val opened = http.openFile("concurrent_$sessionIdx.csv", csvBytes)
                        val instId = assertIs<OpenResult.Ok>(opened).instanceId!!
                        coms.connect(instId)
                        coms.requestInstance(instId)
                        val info = coms.requestInfo(instId)
                        gridStore.loadInitial(instId, "SoakSession-$sessionIdx", info, GridViewport(0, 15, 0, 11))
                        val cols = gridStore.state.value.dataAndDerivedColumns
                        analysisStore.loadInitial(instId, info, cols)

                        val t0 = System.currentTimeMillis()
                        val a1 = analysisStore.createAnalysis(
                            spec = JmvDescriptivesSpec.spec,
                            datasetColumns = cols,
                            initialOverrides = mapOf(
                                JmvDescriptivesSpec.Options.VARS to OptionValue.ListVal(
                                    listOf(OptionValue.StringVal("score"), OptionValue.StringVal("rm_pre")),
                                ),
                            ),
                            perform = AnalysisRequest.Perform.RUN,
                        ).getOrThrow()
                        val a2 = analysisStore.createAnalysis(
                            spec = JmvTtestISSpec.spec,
                            datasetColumns = cols,
                            initialOverrides = mapOf(
                                JmvTtestISSpec.Options.VARS to OptionValue.ListVal(listOf(OptionValue.StringVal("score"))),
                                JmvTtestISSpec.Options.GROUP to OptionValue.StringVal("group"),
                                JmvTtestISSpec.Options.BF to OptionValue.BoolVal(true),
                            ),
                            perform = AnalysisRequest.Perform.RUN,
                        ).getOrThrow()
                        val a3 = analysisStore.createAnalysis(
                            spec = JmvCfaSpec.spec,
                            datasetColumns = cols,
                            initialOverrides = mapOf(
                                JmvCfaSpec.Options.FACTORS to OptionValue.ListVal(
                                    listOf(
                                        OptionValue.MapVal(
                                            linkedMapOf(
                                                "label" to OptionValue.StringVal("F1"),
                                                "vars" to OptionValue.ListVal(
                                                    listOf(
                                                        OptionValue.StringVal("x1"),
                                                        OptionValue.StringVal("x2"),
                                                        OptionValue.StringVal("x3"),
                                                    ),
                                                ),
                                            ),
                                        ),
                                        OptionValue.MapVal(
                                            linkedMapOf(
                                                "label" to OptionValue.StringVal("F2"),
                                                "vars" to OptionValue.ListVal(
                                                    listOf(
                                                        OptionValue.StringVal("x4"),
                                                        OptionValue.StringVal("x5"),
                                                        OptionValue.StringVal("x6"),
                                                    ),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                            perform = AnalysisRequest.Perform.RUN,
                        ).getOrThrow()

                        awaitComplete(analysisStore, a1.analysisId)
                        awaitComplete(analysisStore, a2.analysisId)
                        awaitComplete(analysisStore, a3.analysisId)
                        System.currentTimeMillis() - t0
                    } finally {
                        analysisStore.close()
                        gridStore.close()
                        coms.close()
                        http.close()
                    }
                }
            }.awaitAll()
        }

        val totalMs = System.currentTimeMillis() - soakStart
        assertEquals(4, latencies.size)
        println(
            "[LIVE-SOAK-OK] 4 concurrent sessions x 3 heavy analyses (12 total incl. BayesFactor + lavaan-CFA) finished in ${totalMs}ms (per-session=${latencies})",
        )
    }

    private suspend fun awaitComplete(
        store: AnalysisSessionStore,
        analysisId: Int,
    ) = withTimeout(90_000L) {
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
            delay(150L)
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
    }

    private fun buildSoakDatasetCsv(rowCount: Int): String = buildString {
        appendLine("score,group,rm_pre,rm_mid,rm_post,x1,x2,x3,x4,x5,x6,age")
        for (i in 0 until rowCount) {
            val grp = if (i % 2 == 0) "A" else "B"
            val f1 = (i % 15) * 0.4 + sin(i * 0.25) * 1.1
            val f2 = ((i + 5) % 13) * 0.45 + sin(i * 0.17) * 0.9
            val score = 48.0 + (if (grp == "B") 4.2 else 0.0) + (i % 11) * 0.7 + sin(i * 0.3) * 1.5
            val rmPre = 20.0 + f1 * 0.5 + (i % 5) * 0.3
            val rmMid = rmPre + 2.4 + ((i * 3) % 7) * 0.2
            val rmPost = rmMid + 2.9 + ((i * 5) % 9) * 0.2
            val x1 = 1.0 + f1 + (i % 3) * 0.18
            val x2 = 1.2 + 0.9 * f1 + ((i + 1) % 4) * 0.21
            val x3 = 0.8 + 1.1 * f1 + ((i + 2) % 5) * 0.19
            val x4 = 2.0 + f2 + (i % 4) * 0.22
            val x5 = 2.3 + 0.95 * f2 + ((i + 1) % 3) * 0.17
            val x6 = 1.7 + 1.05 * f2 + ((i + 2) % 4) * 0.24
            val age = 19 + (i % 35)
            appendLine(
                "${fmt(score)},$grp,${fmt(rmPre)},${fmt(rmMid)},${fmt(rmPost)},${fmt(x1)},${fmt(x2)},${fmt(x3)},${fmt(x4)},${fmt(x5)},${fmt(x6)},$age",
            )
        }
    }

    private fun fmt(v: Double): String = ((v * 100.0).toInt() / 100.0).toString()
}
