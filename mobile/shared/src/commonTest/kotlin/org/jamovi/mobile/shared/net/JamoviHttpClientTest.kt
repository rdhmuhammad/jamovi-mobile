package org.jamovi.mobile.shared.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class JamoviHttpClientTest {

    private fun testConfig(
        maxUploadBytes: Long = 100L * 1024L * 1024L,
    ) = JamoviServerConfig(
        baseUrl = "https://jamovi.example.org/",
        bearerTokenProvider = { "test-jwt-token" },
        acceptLanguage = "id",
        maxUploadBytes = maxUploadBytes,
    )

    @Test
    fun openCsvAndOmvStreamsProgressAndReturnsInstanceId() = runTest {
        val seenPaths = mutableListOf<String>()
        val seenAuthHeaders = mutableListOf<String?>()
        val seenLangHeaders = mutableListOf<String?>()
        val seenBodySnippets = mutableListOf<String>()

        val mockEngine = MockEngine { request ->
            seenPaths += request.url.encodedPath
            seenAuthHeaders += request.headers[HttpHeaders.Authorization]
            seenLangHeaders += request.headers[HttpHeaders.AcceptLanguage]
            val bodyBytes = when (val body = request.body) {
                is OutgoingContent.WriteChannelContent -> coroutineScope {
                    val channel = ByteChannel(autoFlush = true)
                    launch {
                        body.writeTo(channel)
                        channel.close()
                    }
                    channel.toByteArray()
                }
                is OutgoingContent.ByteArrayContent -> body.bytes()
                else -> byteArrayOf()
            }
            seenBodySnippets += bodyBytes.decodeToString()

            val instanceId = if (seenPaths.size == 1) "inst-csv-1" else "inst-omv-2"
            respond(
                content = """{"status":"in-progress","p":1,"n":2,"title":"sample"}""" + "\n" +
                    """{"status":"OK","instanceId":"$instanceId"}""" + "\n",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
            )
        }

        val config = testConfig()
        val client = JamoviHttpClient(
            config = config,
            httpClient = HttpClient(mockEngine) { configureJamoviClient(config) },
        )

        val csvProgress = mutableListOf<OpenProgress>()
        val csvResult = client.openFile(
            fileName = "/sdcard/Download/iris.csv",
            bytes = "sepal,petal\n5.1,1.4\n".encodeToByteArray(),
            onProgress = { csvProgress += it },
        )
        assertEquals(OpenResult.Ok("inst-csv-1"), csvResult)
        assertEquals(listOf(OpenProgress(1, 2, "sample")), csvProgress)

        val omvResult = client.openFile(
            fileName = "study.omv",
            bytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04),
            instanceId = "inst-csv-1",
            isTemp = false,
        )
        assertEquals(OpenResult.Ok("inst-omv-2"), omvResult)

        assertEquals(listOf("/open", "/inst-csv-1/open"), seenPaths)
        assertEquals(listOf<String?>("Bearer test-jwt-token", "Bearer test-jwt-token"), seenAuthHeaders)
        assertEquals(listOf<String?>("id", "id"), seenLangHeaders)
        assertEquals(true, seenBodySnippets[0].contains("filename=\"iris.csv\""))
        assertEquals(true, seenBodySnippets[0].contains("\"ext\":\"csv\""))
        assertEquals(true, seenBodySnippets[1].contains("filename=\"study.omv\""))
        assertEquals(true, seenBodySnippets[1].contains("\"ext\":\"omv\""))
        client.close()
    }

    @Test
    fun openFileRejectsPayloadsExceedingMaxUploadBytes() = runTest {
        val mockEngine = MockEngine { respond("ok", HttpStatusCode.OK) }
        val config = testConfig(maxUploadBytes = 8L)
        val client = JamoviHttpClient(
            config = config,
            httpClient = HttpClient(mockEngine) { configureJamoviClient(config) },
        )

        val ex = assertFailsWith<JamoviHttpException> {
            client.openFile("big.csv", ByteArray(16) { 1 })
        }
        assertEquals(413, ex.statusCode)
        assertEquals("upload_too_large", ex.errorCode)
        client.close()
    }

    @Test
    fun saveAndUploadAndDownloadEndpointsWork() = runTest {
        var callCount = 0
        val expectedBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x09)
        val mockEngine = MockEngine { request ->
            callCount++
            when (request.url.encodedPath) {
                "/inst-9/save" -> {
                    if (callCount == 1) {
                        respond(
                            content = """{"status":"error","code":"file-exists","message":"Already exists"}""" + "\n",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
                        )
                    } else {
                        respond(
                            content = """{"status":"in-progress","p":500,"n":1000}""" + "\n" +
                                """{"status":"OK","path":"{{Temp}}/tmp999","filename":"study.omv","title":"study","saveFormat":"jamovi","download":true}""" + "\n",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/x-ndjson"),
                        )
                    }
                }
                "/inst-9/upload" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond(
                        content = """[{"id":"att-1","filename":"extra.sav"}]""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                "/inst-9/dl/study.omv", "/inst-9/temp/tmp999" -> {
                    respond(
                        content = expectedBytes,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString()),
                    )
                }
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val config = testConfig()
        val client = JamoviHttpClient(
            config = config,
            httpClient = HttpClient(mockEngine) { configureJamoviClient(config) },
        )

        val conflict = client.saveProject("inst-9", SaveOptions(path = "{{Workspace}}/study.omv"))
        assertIs<SaveResult.FileExists>(conflict)

        val progress = mutableListOf<SaveProgress>()
        val saved = client.saveProject(
            instanceId = "inst-9",
            options = SaveOptions(path = "{{Temp}}/study.omv", overwrite = true),
            onProgress = { progress += it },
        )
        val ok = assertIs<SaveResult.Ok>(saved)
        assertEquals("{{Temp}}/tmp999", ok.path)
        assertEquals("study.omv", ok.filename)
        assertEquals(true, ok.download)
        assertEquals(listOf(SaveProgress(500, 1000)), progress)

        val uploaded = client.uploadFiles(
            instanceId = "inst-9",
            files = listOf(UploadFilePart("extra.sav", byteArrayOf(1, 2, 3))),
        )
        assertEquals(listOf(UploadedFileEntry("att-1", "extra.sav")), uploaded)

        assertContentEquals(expectedBytes, client.downloadProjectFile("inst-9", "study.omv"))
        assertContentEquals(expectedBytes, client.downloadTempFile("inst-9", "tmp999"))
        client.close()
    }

    @Test
    fun decodesModuleYamlAndI18nCatalogsAndPdfDelegation() = runTest {
        val jmvYaml = """
            name: jmv
            title: Base Analyses
            version: 2.0.0
            jms: '1.0'
            category: analyses
            usesNative: false
            languages:
              - en
              - id
            analyses:
              - name: descriptives
                title: Descriptives
                menuGroup: Exploration
                menuTitle: Descriptives
                options:
                  - name: vars
                    type: Variables
                    suggested:
                      - continuous
                  - name: splitBy
                    type: Variable
                    default: null
                  - name: n
                    type: Bool
                    default: true
                  - name: quantiles
                    type: List
                    options:
                      - name: p25
                        title: 25th
            datasets:
              - name: Big 5
                path: big5.omv
        """.trimIndent()

        val scatrYaml = """
            name: scatr
            title: Scatterplots
            version: 1.4.0
            jms: '1.0'
            analyses:
              - name: scatr
                title: Scatterplot
                menuGroup: Exploration
                options:
                  - name: marg
                    type: List
                    options:
                      - none
                      - dens
                      - box
                    default: none
        """.trimIndent()

        val appI18nJson = """
            {
              "domain": "messages",
              "locale_data": {
                "messages": {
                  "": { "lang": "id", "plural-forms": "nplurals=1; plural=0;" },
                  "Descriptives": ["Statistik Deskriptif"],
                  "abbrev\u0004Mean": ["Rata2"]
                }
              }
            }
        """.trimIndent()

        val mockEngine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/modules/jmv" -> respond(jmvYaml, HttpStatusCode.OK)
                "/modules/${JamoviHttpClient.MODULE_PLOTS}" -> respond(scatrYaml, HttpStatusCode.OK)
                "/i18n/" -> respond(
                    """{"current":"id","available":["en","id"]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                "/i18n/id.json" -> respond(appI18nJson, HttpStatusCode.OK)
                "/modules/jmv/i18n/id" -> respond(
                    """{"code":"id","domain":"messages","locale_data":{"messages":{"Mean":["Rerata"]}}}""",
                    HttpStatusCode.OK,
                )
                "/utils/to-pdf" -> respond(
                    """{"code":"client_pdf_delegated","message":"Use Android PrintManager"}""",
                    HttpStatusCode.NotImplemented,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val config = testConfig()
        val client = JamoviHttpClient(
            config = config,
            httpClient = HttpClient(mockEngine) { configureJamoviClient(config) },
        )

        val jmv = client.fetchModuleDescriptor(JamoviHttpClient.MODULE_JMV)
        assertEquals("jmv", jmv.name)
        assertEquals("2.0.0", jmv.version)
        assertEquals(listOf("en", "id"), jmv.languages)
        assertEquals("descriptives", jmv.analyses.single().name)
        assertEquals(4, jmv.analyses.single().options.size)
        assertEquals("p25", jmv.analyses.single().options.last().choices.single().name)
        assertEquals("Big 5", jmv.datasets.single().name)

        val scatr = client.fetchModuleDescriptor(JamoviHttpClient.MODULE_PLOTS)
        assertEquals("scatr", scatr.name)
        assertEquals(listOf("none", "dens", "box"), scatr.analyses.single().options.single().choices.map { it.name })

        val manifest = client.fetchAppI18nManifest()
        assertEquals("id", manifest.current)
        assertEquals(listOf("en", "id"), manifest.available)

        val appCatalog = client.fetchAppI18n("id")
        assertEquals("id", appCatalog.code)
        assertEquals("Statistik Deskriptif", appCatalog.translate("Descriptives"))
        assertEquals("Rata2", appCatalog.translate("Mean [abbrev]"))

        val modCatalog = client.fetchModuleI18n("jmv", "id")
        assertEquals("id", modCatalog.code)
        assertEquals("Rerata", modCatalog.translate("Mean"))

        val pdfResult = client.exportPdf("<html></html>".encodeToByteArray())
        val delegated = assertIs<PdfExportResult.ClientDelegated>(pdfResult)
        assertEquals("client_pdf_delegated", delegated.code)

        client.close()
    }
}
