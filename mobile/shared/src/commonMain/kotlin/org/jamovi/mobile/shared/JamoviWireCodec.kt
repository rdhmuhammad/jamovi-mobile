package org.jamovi.mobile.shared

import jamovi.coms.AnalysisRequest
import jamovi.coms.AnalysisResponse
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.ResultsElement
import okio.ByteString.Companion.toByteString

/**
 * Provides multiplatform Wire binary encode/decode helpers for Jamovi's Protobuf contract.
 */
object JamoviWireCodec {

    fun encodeComsMessage(message: ComsMessage): ByteArray =
        ComsMessage.ADAPTER.encode(message)

    fun decodeComsMessage(bytes: ByteArray): ComsMessage =
        ComsMessage.ADAPTER.decode(bytes)

    fun encodeDataSetRR(request: DataSetRR): ByteArray =
        DataSetRR.ADAPTER.encode(request)

    fun decodeDataSetRR(bytes: ByteArray): DataSetRR =
        DataSetRR.ADAPTER.decode(bytes)

    fun encodeAnalysisRequest(request: AnalysisRequest): ByteArray =
        AnalysisRequest.ADAPTER.encode(request)

    fun decodeAnalysisRequest(bytes: ByteArray): AnalysisRequest =
        AnalysisRequest.ADAPTER.decode(bytes)

    fun encodeAnalysisResponse(response: AnalysisResponse): ByteArray =
        AnalysisResponse.ADAPTER.encode(response)

    fun decodeAnalysisResponse(bytes: ByteArray): AnalysisResponse =
        AnalysisResponse.ADAPTER.decode(bytes)

    fun encodeResultsElement(element: ResultsElement): ByteArray =
        ResultsElement.ADAPTER.encode(element)

    fun decodeResultsElement(bytes: ByteArray): ResultsElement =
        ResultsElement.ADAPTER.decode(bytes)

    fun wrapPayload(
        id: Int,
        instanceId: String,
        payloadType: String,
        payloadBytes: ByteArray,
    ): ComsMessage = ComsMessage(
        id = id,
        instanceId = instanceId,
        payload = payloadBytes.toByteString(),
        payloadType = payloadType,
    )
}

/**
 * Exposes the host runtime name for diagnostics without leaking platform imports into commonMain.
 */
expect fun currentPlatformName(): String
