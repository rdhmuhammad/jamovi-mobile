package org.jamovi.mobile.shared.offline

import jamovi.coms.AnalysisResponse
import jamovi.coms.AnalysisStatus
import jamovi.coms.ColumnType
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.GetSet
import jamovi.coms.InfoResponse
import jamovi.coms.ResultsCell
import jamovi.coms.ResultsColumn
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsGroup
import jamovi.coms.ResultsTable
import jamovi.coms.Status
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.generated.JmvDescriptivesSpec
import org.jamovi.mobile.shared.coms.ComsWebSocketConnector
import org.jamovi.mobile.shared.coms.FakeComsWebSocketSession
import org.jamovi.mobile.shared.coms.JamoviComsClient
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.files.FileBackedSessionCacheStore
import org.jamovi.mobile.shared.files.defaultPlatformCacheRoot
import org.jamovi.mobile.shared.files.platformFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OmvOfflineAndQueueTest {

    @Test
    fun omvReaderParsesOfflineArchiveAndReplaysQueuedEditsOnReconnect() = runTest {
        val fs = platformFileSystem()
        val cacheDir = defaultPlatformCacheRoot("jamovi-mobile-tests") / "jm501-offline-cache"
        fs.deleteRecursively(cacheDir)
        val cacheStore = FileBackedSessionCacheStore(fs, cacheDir) { 2000L }

        val metadataJson = """
            {
              "title": "Offline Study",
              "resultsLanguage": "en",
              "dataSet": {
                "rowCount": 2,
                "columnCount": 3,
                "fields": [
                  { "id": 1, "name": "score", "columnType": "Data", "dataType": "Decimal", "measureType": "Continuous", "dps": 1 },
                  { "id": 2, "name": "grp", "columnType": "Data", "dataType": "Integer", "measureType": "Nominal", "hasLevels": true },
                  { "id": 3, "name": "pid", "columnType": "Data", "dataType": "Text", "measureType": "ID" }
                ]
              }
            }
        """.trimIndent()
        val xdataJson = """
            {
              "grp": {
                "labels": [
                  [1, "Control"],
                  [2, "Treatment"]
                ]
              }
            }
        """.trimIndent()
        val stringsBin = "P01\u0000P02\u0000".encodeToByteArray()
        val dataBin = buildList<Byte> {
            // col 0 (Decimal x 2 rows)
            addDoubleLE(12.5)
            addDoubleLE(Double.NaN)
            // col 1 (Integer x 2 rows)
            addIntLE(1)
            addIntLE(2)
            // col 2 (Text offsets in strings.bin x 2 rows)
            addIntLE(0)
            addIntLE(4)
        }.toByteArray()

        val cachedAnalysis = AnalysisResponse(
            analysisId = 2,
            name = "descriptives",
            ns = "jmv",
            status = AnalysisStatus.ANALYSIS_COMPLETE,
            results = ResultsElement(
                group = ResultsGroup(
                    elements = listOf(
                        ResultsElement(
                            table = ResultsTable(
                                columns = listOf(
                                    ResultsColumn(name = "n", cells = listOf(ResultsCell(i = 2))),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val plotPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)

        val omvBytes = buildStoredZip(
            linkedMapOf(
                "metadata.json" to metadataJson.encodeToByteArray(),
                "xdata.json" to xdataJson.encodeToByteArray(),
                "data.bin" to dataBin,
                "strings.bin" to stringsBin,
                "02 descriptives/analysis" to AnalysisResponse.ADAPTER.encode(cachedAnalysis),
                "02 descriptives/resources/hist.png" to plotPng,
            ),
        )

        val parsed = OmvArchiveReader.parse(omvBytes)
        assertEquals("Offline Study", parsed.title)
        assertEquals(2, parsed.rowCount)
        assertEquals(3, parsed.columns.size)
        assertEquals("12.5", parsed.cellAt(0, 0).value.formatForDisplay())
        assertEquals("", parsed.cellAt(1, 0).value.formatForDisplay())
        assertEquals("Control", parsed.cellAt(0, 1).value.formatForDisplay())
        assertEquals("Treatment", parsed.cellAt(1, 1).value.formatForDisplay())
        assertEquals("P01", parsed.cellAt(0, 2).value.formatForDisplay())
        assertEquals("P02", parsed.cellAt(1, 2).value.formatForDisplay())
        assertEquals(1, parsed.analyses.size)
        assertContentEquals(plotPng, parsed.resources["hist.png"])

        // Hydrate stores completely offline and queue edits
        val recordedSetBlocks = mutableListOf<DataSetRR.DataBlock>()
        val coms = JamoviComsClient(
            connector = ComsWebSocketConnector { instanceId ->
                FakeComsWebSocketSession(instanceId) { session, req ->
                    if (req.payloadType == JamoviComsClient.PAYLOAD_DATASET_RR) {
                        val rr = JamoviWireCodec.decodeDataSetRR(req.payload.toByteArray())
                        if (rr.op == GetSet.SET) {
                            recordedSetBlocks += rr.data_
                        }
                        val replyRr = DataSetRR(
                            op = rr.op,
                            schema = parsed.schema,
                            data_ = rr.data_,
                        )
                        session.pushMessage(
                            ComsMessage(
                                id = req.id,
                                instanceId = instanceId,
                                payload = JamoviWireCodec.encodeDataSetRR(replyRr).toByteString(),
                                payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                                status = Status.COMPLETE,
                            ),
                        )
                    } else {
                        session.pushMessage(
                            ComsMessage(id = req.id, instanceId = instanceId, status = Status.COMPLETE),
                        )
                    }
                }
            },
            parentContext = backgroundScope.coroutineContext,
        )
        val queueManager = OfflineSyncQueueManager(cacheStore)
        val gridStore = DataSetGridStore(
            comsClient = coms,
            parentContext = backgroundScope.coroutineContext,
        ).apply { setOfflineQueueManager(queueManager) }
        val analysisStore = AnalysisSessionStore(
            comsClient = coms,
            parentContext = backgroundScope.coroutineContext,
        )

        queueManager.bindSnapshot("snap-1", parsed.title, viewingCached = true, isOffline = true)
        gridStore.loadOfflineArchive("snap-1", parsed, GridViewport(0, 10, 0, 2))
        analysisStore.loadOfflineAnalyses("snap-1", parsed.analyses, gridStore.state.value.dataAndDerivedColumns)

        assertEquals("12.5", gridStore.cellAt(0, 0).value.formatForDisplay())
        assertEquals("Treatment", gridStore.cellAt(1, 1).value.formatForDisplay())
        assertEquals("P02", gridStore.cellAt(1, 2).value.formatForDisplay())
        assertEquals(1, analysisStore.state.value.analyses.size)

        // Running live analysis offline must fail cleanly without hitting WSS
        val offlineAnalysisRes = analysisStore.createAnalysis(JmvDescriptivesSpec.spec)
        assertTrue(offlineAnalysisRes.isFailure)
        assertTrue(offlineAnalysisRes.exceptionOrNull()?.message?.contains("server connection") == true)

        // Editing offline updates grid optimistically and queues ops to disk
        assertTrue(gridStore.editCell(1, 0, "45.5").isSuccess)
        assertEquals("45.5", gridStore.cellAt(1, 0).value.formatForDisplay())
        assertEquals(1, queueManager.state.value.pendingEditCount)

        // Verify persisted queue survives fresh manager reload
        val reloadedQueue = OfflineSyncQueueManager(cacheStore)
        reloadedQueue.bindSnapshot("snap-1", parsed.title, viewingCached = true, isOffline = true)
        assertEquals(1, reloadedQueue.peekAll().size)

        // Simulate reconnect to live session + replay queued edits
        coms.connect("live-inst-1")
        gridStore.loadInitial(
            instanceId = "live-inst-1",
            title = parsed.title,
            info = InfoResponse(schema = parsed.schema, analyses = parsed.analyses),
            initialViewport = GridViewport(0, 10, 0, 2),
        )
        analysisStore.setOfflineMode(false)
        val replayed = gridStore.replayOfflineEdits(reloadedQueue.peekAll(), reloadedQueue).getOrThrow()
        assertEquals(1, replayed)
        assertEquals(0, reloadedQueue.peekAll().size)
        assertEquals(1, recordedSetBlocks.size)
        assertEquals(45.5, recordedSetBlocks.first().values.first().d)

        analysisStore.close()
        gridStore.close()
        coms.close()
    }

    private fun MutableList<Byte>.addIntLE(v: Int) {
        add((v and 0xFF).toByte())
        add(((v ushr 8) and 0xFF).toByte())
        add(((v ushr 16) and 0xFF).toByte())
        add(((v ushr 24) and 0xFF).toByte())
    }

    private fun MutableList<Byte>.addShortLE(v: Int) {
        add((v and 0xFF).toByte())
        add(((v ushr 8) and 0xFF).toByte())
    }

    private fun MutableList<Byte>.addDoubleLE(d: Double) {
        val bits = d.toBits()
        for (i in 0 until 8) {
            add(((bits ushr (i * 8)) and 0xFFL).toByte())
        }
    }

    private fun crc32(bytes: ByteArray): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (b in bytes) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1
            }
        }
        return crc xor 0xFFFFFFFF.toInt()
    }

    private fun buildStoredZip(entries: Map<String, ByteArray>): ByteArray {
        val out = mutableListOf<Byte>()
        val central = mutableListOf<Byte>()
        var count = 0

        for ((name, data) in entries) {
            val nameBytes = name.encodeToByteArray()
            val crc = crc32(data)
            val localOffset = out.size

            // Local file header
            out.addIntLE(0x04034B50)
            out.addShortLE(20)
            out.addShortLE(0)
            out.addShortLE(0) // STORED
            out.addShortLE(0)
            out.addShortLE(0)
            out.addIntLE(crc)
            out.addIntLE(data.size)
            out.addIntLE(data.size)
            out.addShortLE(nameBytes.size)
            out.addShortLE(0)
            for (b in nameBytes) out.add(b)
            for (b in data) out.add(b)

            // Central directory header
            central.addIntLE(0x02014B50)
            central.addShortLE(20)
            central.addShortLE(20)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addIntLE(crc)
            central.addIntLE(data.size)
            central.addIntLE(data.size)
            central.addShortLE(nameBytes.size)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addShortLE(0)
            central.addIntLE(0)
            central.addIntLE(localOffset)
            for (b in nameBytes) central.add(b)
            count++
        }

        val centralOffset = out.size
        out.addAll(central)
        val centralSize = central.size

        // End of central directory
        out.addIntLE(0x06054B50)
        out.addShortLE(0)
        out.addShortLE(0)
        out.addShortLE(count)
        out.addShortLE(count)
        out.addIntLE(centralSize)
        out.addIntLE(centralOffset)
        out.addShortLE(0)
        return out.toByteArray()
    }
}
