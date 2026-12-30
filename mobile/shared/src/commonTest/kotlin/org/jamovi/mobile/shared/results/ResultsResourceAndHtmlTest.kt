package org.jamovi.mobile.shared.results

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.defaultPlatformCacheRoot
import org.jamovi.mobile.shared.files.platformFileSystem
import org.jamovi.mobile.shared.net.JamoviHttpClient
import org.jamovi.mobile.shared.net.JamoviServerConfig
import org.jamovi.mobile.shared.net.configureJamoviClient
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ResultsResourceAndHtmlTest {

    @Test
    fun repositoryFetchesPlotOverHttpsAndCachesForOfflineReuse() = runTest {
        val pngHeaderBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        )
        val requestedPaths = mutableListOf<String>()
        val authHeaders = mutableListOf<String?>()

        val mockEngine = MockEngine { request ->
            requestedPaths += request.url.encodedPath
            authHeaders += request.headers[HttpHeaders.Authorization]
            when (request.url.encodedPath) {
                "/config.js" -> respond(
                    content = """{"client":{"roots":["jamovi.example.org","jamovi.example.org/analyses","jamovi.example.org/results"]}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/results/inst-plot-1/4/res/plot1.png" -> respond(
                    content = pngHeaderBytes,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "image/png"),
                )

                else -> respond("not found", HttpStatusCode.NotFound)
            }
        }

        val config = JamoviServerConfig(
            baseUrl = "https://jamovi.example.org",
            bearerTokenProvider = { "secret-jwt" },
        )
        val httpClient = JamoviHttpClient(
            config = config,
            httpClient = HttpClient(mockEngine) { configureJamoviClient(config) },
        )
        val fs = platformFileSystem()
        val cacheDir = defaultPlatformCacheRoot("jamovi-mobile-tests") / "jm404-plot-cache"
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { 1000L }

        var offlineFlag = false
        val repo = ResultsResourceRepository(
            httpClientProvider = { if (offlineFlag) null else httpClient },
            cacheStore = cacheStore,
            offlineModeProvider = { offlineFlag },
        )

        // First fetch hits authenticated HTTPS `/results/...`
        val liveState = repo.loadResource("inst-plot-1", 4, "plot1.png")
        val readyLive = assertIs<PlotAssetState.Ready>(liveState)
        assertFalse(readyLive.fromCache)
        assertEquals(PlotAssetFormat.PNG, readyLive.format)
        assertContentEquals(pngHeaderBytes, readyLive.bytes)
        assertTrue("/results/inst-plot-1/4/res/plot1.png" in requestedPaths)
        assertTrue(authHeaders.all { it == "Bearer secret-jwt" })

        // Go completely offline; repository must serve from persistent disk cache
        offlineFlag = true
        val offlineState = repo.loadResource("inst-plot-1", 4, "plot1.png")
        val readyOffline = assertIs<PlotAssetState.Ready>(offlineState)
        assertTrue(readyOffline.fromCache)
        assertEquals(PlotAssetFormat.PNG, readyOffline.format)
        assertContentEquals(pngHeaderBytes, readyOffline.bytes)

        // Preloading .omv extracted plot resources serves SVG cleanly
        val svgBytes = """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="80"><circle cx="40" cy="40" r="20"/></svg>"""
            .encodeToByteArray()
        repo.preloadOmvResources("inst-omv-9", mapOf("02 scat/resources/scatter.svg" to svgBytes))
        val cachedSvg = assertIs<PlotAssetState.Ready>(
            repo.loadResource("inst-omv-9", 2, "02 scat/resources/scatter.svg"),
        )
        assertTrue(cachedSvg.fromCache)
        assertEquals(PlotAssetFormat.SVG, cachedSvg.format)
        assertEquals(
            "scatter-plot.png",
            ResultsResourceRepository.suggestPlotExportFileName("Scatter Plot", "a/b.png", PlotAssetFormat.PNG),
        )
        httpClient.close()
    }

    @Test
    fun sanitizedHtmlBuilderStripsExecutableTagsEventsAndJavascriptUris() {
        val dirtyHtml = """
            <h3>Diagnostic Note</h3>
            <script>alert('xss')</script>
            <iframe src="https://evil.example.com/frame"></iframe>
            <p onclick="stealCookie()" onmouseover=alert(1)>Summary text</p>
            <a href="javascript:alert('bad')">Click</a>
            <table><tr><th>Stat</th><td>1.23</td></tr></table>
        """.trimIndent()

        val cleaned = SanitizedHtmlBuilder.sanitizeHtmlBody(dirtyHtml)
        assertFalse(cleaned.contains("<script", ignoreCase = true))
        assertFalse(cleaned.contains("<iframe", ignoreCase = true))
        assertFalse(cleaned.contains("onclick=", ignoreCase = true))
        assertFalse(cleaned.contains("onmouseover=", ignoreCase = true))
        assertFalse(cleaned.contains("javascript:", ignoreCase = true))
        assertTrue(cleaned.contains("<h3>Diagnostic Note</h3>"))
        assertTrue(cleaned.contains("<table><tr><th>Stat</th><td>1.23</td></tr></table>"))

        val wrapped = SanitizedHtmlBuilder.wrapSandboxedHtmlDocument(dirtyHtml, title = "Note <1>")
        assertTrue(wrapped.contains("Content-Security-Policy"))
        assertTrue(wrapped.contains("default-src 'none'"))
        assertTrue(wrapped.contains("<title>Note &lt;1&gt;</title>"))
    }
}
