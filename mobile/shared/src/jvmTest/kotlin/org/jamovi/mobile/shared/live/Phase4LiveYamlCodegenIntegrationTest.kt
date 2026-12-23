package org.jamovi.mobile.shared.live

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jamovi.mobile.shared.analysis.OptionValue
import org.jamovi.mobile.shared.analysis.generated.JmvTtestISSpec
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.coms.KtorComsWebSocketConnector
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.JamoviTlsConfig
import org.jamovi.mobile.shared.net.OpenResult
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Live Docker integration check for `JM-401`: executes `jmv::ttestIS` on `Tooth Growth.sav`
 * using the Gradle-generated `JmvTtestISSpec.buildAnalysisOptionsPB(...)` payload.
 */
class Phase4LiveYamlCodegenIntegrationTest {

    @Test
    fun runsGeneratedTtestIsOptionsAgainstLiveDockerJamoviEngine() = runBlocking {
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
        val httpClient = JamoviHttpClient(
            config = config,
            tlsConfig = JamoviTlsConfig(customCaPemCertificates = listOf(File(caCertPath).readText())),
        )
        val comsClient = JamoviComsClient(KtorComsWebSocketConnector(httpClient.httpClient, config))

        try {
            val opened = httpClient.openFile("Tooth Growth.sav", File(savPath).readBytes())
            val instId = assertIs<OpenResult.Ok>(opened).instanceId!!

            comsClient.connect(instId)
            comsClient.requestInstance(instId)
            comsClient.requestInfo(instId)

            val ch = Channel<AnalysisResponse>(Channel.UNLIMITED)
            val collector = launch {
                comsClient.analysisResponses.collect { resp ->
                    if (resp.analysisId == 402) ch.trySend(resp)
                }
            }

            val optionsPb = JmvTtestISSpec.buildAnalysisOptionsPB(
                mapOf(
                    JmvTtestISSpec.Options.VARS to OptionValue.ListVal(listOf(OptionValue.StringVal("len"))),
                    JmvTtestISSpec.Options.GROUP to OptionValue.StringVal("supp"),
                    JmvTtestISSpec.Options.STUDENTS to OptionValue.BoolVal(true),
                    JmvTtestISSpec.Options.WELCHS to OptionValue.BoolVal(true),
                ),
            )

            comsClient.sendAnalysisRequest(
                instId,
                AnalysisRequest(
                    instanceId = instId,
                    analysisId = 402,
                    name = JmvTtestISSpec.spec.name,
                    ns = JmvTtestISSpec.spec.ns,
                    perform = AnalysisRequest.Perform.RUN,
                    revision = 1,
                    enabled = true,
                    options = optionsPb,
                ),
            )

            val finalResp = withTimeout(45_000L) {
                var out: AnalysisResponse
                while (true) {
                    val frame = ch.receive()
                    if (frame.status == AnalysisStatus.ANALYSIS_COMPLETE) {
                        out = frame
                        break
                    } else if (frame.status == AnalysisStatus.ANALYSIS_ERROR) {
                        error("Generated ttestIS failed: ${frame.error?.message}")
                    }
                }
                out
            }
            collector.cancel()

            val table = finalResp.results?.group?.elements?.firstOrNull { it.table != null }?.table
                ?: error("Expected ResultsTable in ttestIS response")
            val numbers = table.columns.flatMap { col -> col.cells.mapNotNull { it.d ?: it.i?.toDouble() } }
            // ToothGrowth len ~ supp Student's t ≈ 1.9153, df = 58.0, p ≈ 0.0604
            assertTrue(numbers.any { abs(it - 58.0) < 1e-4 }, "Expected df=58.0 in $numbers")
            assertTrue(numbers.any { abs(abs(it) - 1.9153) < 1e-2 }, "Expected |t|≈1.9153 in $numbers")
            println("[LIVE-OK] JM-401: Generated JmvTtestISSpec executed on Tooth Growth.sav (t≈1.915, df=58.0)")
        } finally {
            comsClient.close()
            httpClient.close()
        }
    }
}
