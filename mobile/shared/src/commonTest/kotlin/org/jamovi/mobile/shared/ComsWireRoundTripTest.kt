package org.jamovi.mobile.shared

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.GetSet
import jamovi.coms.ResultsElement
import jamovi.coms.Status
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ComsWireRoundTripTest {

    @Test
    fun shouldRoundTripPythonJamoviPb2DataSetComsMessage() {
        val pythonBytes = hexToBytes(PYTHON_DATASET_COMS_HEX)
        val decoded = JamoviWireCodec.decodeComsMessage(pythonBytes)

        assertEquals(7, decoded.id)
        assertEquals("inst-42", decoded.instanceId)
        assertEquals("DataSetRR", decoded.payloadType)
        assertEquals(Status.IN_PROGRESS, decoded.status)
        assertEquals(1, decoded.progress)
        assertEquals(2, decoded.progressTotal)

        val datasetRR = JamoviWireCodec.decodeDataSetRR(decoded.payload.toByteArray())
        assertEquals(GetSet.SET, datasetRR.op)
        assertTrue(datasetRR.incData)
        assertEquals(1, datasetRR.data_.size)
        val block = datasetRR.data_.first()
        assertEquals(0, block.rowStart)
        assertEquals(2, block.rowCount)
        assertEquals(1, block.columnStart)
        assertEquals(1, block.columnCount)
        assertEquals(42, block.values[0].i)
        assertEquals(3.5, block.values[1].d)

        val reencoded = JamoviWireCodec.encodeComsMessage(decoded)
        assertContentEquals(pythonBytes, reencoded)
    }

    @Test
    fun shouldRoundTripPythonJamoviPb2AnalysisRequestComsMessage() {
        val pythonBytes = hexToBytes(PYTHON_ANALYSIS_REQ_COMS_HEX)
        val decoded = JamoviWireCodec.decodeComsMessage(pythonBytes)

        assertEquals(8, decoded.id)
        assertEquals("inst-42", decoded.instanceId)
        assertEquals("AnalysisRequest", decoded.payloadType)
        assertEquals(Status.COMPLETE, decoded.status)

        val request = JamoviWireCodec.decodeAnalysisRequest(decoded.payload.toByteArray())
        assertEquals("inst-42", request.instanceId)
        assertEquals(2, request.analysisId)
        assertEquals("ttestIS", request.name)
        assertEquals("jmv", request.ns)
        assertEquals(AnalysisRequest.Perform.RUN, request.perform)
        assertEquals(3, request.revision)
        assertTrue(request.enabled)

        val reencoded = JamoviWireCodec.encodeComsMessage(decoded)
        assertContentEquals(pythonBytes, reencoded)
    }

    @Test
    fun shouldRoundTripPythonJamoviPb2AnalysisResponseAndResultsElement() {
        val pythonBytes = hexToBytes(PYTHON_ANALYSIS_RESP_COMS_HEX)
        val decoded = JamoviWireCodec.decodeComsMessage(pythonBytes)

        assertEquals(8, decoded.id)
        assertEquals("AnalysisResponse", decoded.payloadType)

        val response: AnalysisResponse = JamoviWireCodec.decodeAnalysisResponse(decoded.payload.toByteArray())
        assertEquals("inst-42", response.instanceId)
        assertEquals(2, response.analysisId)
        assertEquals("ttestIS", response.name)
        assertEquals("jmv", response.ns)
        assertEquals(AnalysisStatus.ANALYSIS_COMPLETE, response.status)
        assertTrue(response.final_)
        assertEquals("Independent Samples T-Test", response.title)

        val results: ResultsElement? = response.results
        assertNotNull(results)
        assertEquals("ttest", results.name)
        assertEquals("Independent Samples T-Test", results.title)
        val table = results.table
        assertNotNull(table)
        assertEquals(1, table.columns.size)
        assertEquals("stat", table.columns.first().name)
        assertEquals(2.45, table.columns.first().cells.first().d)

        val reencodedElement = JamoviWireCodec.encodeResultsElement(results)
        val roundTrippedElement = JamoviWireCodec.decodeResultsElement(reencodedElement)
        assertEquals(results, roundTrippedElement)

        val reencodedComs = JamoviWireCodec.encodeComsMessage(decoded)
        assertContentEquals(pythonBytes, reencodedComs)
    }

    @Test
    fun shouldConstructAndRoundTripCoreContractMessagesInKotlin() {
        val datasetRR = DataSetRR(
            op = GetSet.GET,
            incData = true,
            incSchema = true,
            data_ = listOf(
                DataSetRR.DataBlock(
                    rowStart = 0,
                    rowCount = 50,
                    columnStart = 0,
                    columnCount = 2,
                ),
            ),
        )
        val wrappedRequest = JamoviWireCodec.wrapPayload(
            id = 11,
            instanceId = "inst-kotlin",
            payloadType = "AnalysisRequest",
            payloadBytes = JamoviWireCodec.encodeAnalysisRequest(
                AnalysisRequest(
                    instanceId = "inst-kotlin",
                    analysisId = 4,
                    name = "anova",
                    ns = "jmv",
                    perform = AnalysisRequest.Perform.RUN,
                    revision = 1,
                    enabled = true,
                ),
            ),
        )
        val decodedWrapped = JamoviWireCodec.decodeComsMessage(
            JamoviWireCodec.encodeComsMessage(wrappedRequest),
        )
        assertEquals(11, decodedWrapped.id)
        assertEquals("inst-kotlin", decodedWrapped.instanceId)
        assertEquals("AnalysisRequest", decodedWrapped.payloadType)
        val decodedDataset = JamoviWireCodec.decodeDataSetRR(
            JamoviWireCodec.encodeDataSetRR(datasetRR),
        )
        assertEquals(GetSet.GET, decodedDataset.op)
        assertTrue(decodedDataset.incSchema)
        assertEquals(50, decodedDataset.data_.first().rowCount)

        val element = ResultsElement(
            name = "desc",
            title = "Descriptives",
            status = AnalysisStatus.ANALYSIS_COMPLETE,
        )
        val response = AnalysisResponse(
            instanceId = "inst-kotlin",
            analysisId = 4,
            name = "anova",
            ns = "jmv",
            results = element,
            status = AnalysisStatus.ANALYSIS_COMPLETE,
            final_ = true,
        )
        val roundTrippedResponse = JamoviWireCodec.decodeAnalysisResponse(
            JamoviWireCodec.encodeAnalysisResponse(response),
        )
        assertEquals(response, roundTrippedResponse)
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    private companion object {
        const val PYTHON_DATASET_COMS_HEX =
            "08071207696e73742d34321a1b0801100122151002180120012a02082a2a09110000000000000c402209446174615365745252280138014002"
        const val PYTHON_ANALYSIS_REQ_COMS_HEX =
            "08081207696e73742d34321a200a07696e73742d343210021a077474657374495322036a6d7628014803a80101220f416e616c7973697352657175657374"
        const val PYTHON_ANALYSIS_RESP_COMS_HEX =
            "08081207696e73742d34321a91010a07696e73742d343210021a077474657374495322036a6d763a4d0a057474657374121a496e646570656e64656e742053616d706c657320542d54657374180332260a240a047374617412095374617469737469631a066e756d6265723a09119a9999999999034040035001580392011a496e646570656e64656e742053616d706c657320542d54657374980101a801012210416e616c79736973526573706f6e7365"
    }
}
