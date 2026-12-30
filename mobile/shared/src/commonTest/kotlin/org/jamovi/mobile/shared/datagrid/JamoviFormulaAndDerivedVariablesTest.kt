package org.jamovi.mobile.shared.datagrid

import jamovi.coms.ColumnType
import jamovi.coms.ComsMessage
import jamovi.coms.DataSetRR
import jamovi.coms.DataSetSchema
import jamovi.coms.GetSet
import jamovi.coms.InfoResponse
import jamovi.coms.Status
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.jamovi.mobile.shared.JamoviWireCodec
import org.jamovi.mobile.shared.coms.ComsCloseInfo
import org.jamovi.mobile.shared.coms.ComsWebSocketConnector
import org.jamovi.mobile.shared.coms.ComsWebSocketSession
import org.jamovi.mobile.shared.coms.JamoviComsClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JamoviFormulaAndDerivedVariablesTest {

    @Test
    fun normalizesLogAndPreservesLiteralsAndNativeFunctions() {
        assertEquals("LN(len)", normalizeJamoviFormula("LOG(len)"))
        assertEquals("LN(len + 1)", normalizeJamoviFormula("  log( len + 1 ) "))
        assertEquals("(LN(len) / LN(2))", normalizeJamoviFormula("LOG(len, 2)"))
        assertEquals("LOG10(len) + LN(dose) + BOXCOX(len)", normalizeJamoviFormula("LOG10(len) + LN(dose) + BOXCOX(len)"))
        assertEquals("IF(supp == 'LOG(x)', `LOG var`, LN(len))", normalizeJamoviFormula("IF(supp == 'LOG(x)', `LOG var`, LOG(len))"))
        assertEquals("UNKNOWN_FN(len)", normalizeJamoviFormula("UNKNOWN_FN(len)"))
    }

    @Test
    fun escapesSpecialVariableNamesAndEncodesTransformRules() {
        assertEquals("\$source", escapeFormulaVariableName("\$source"))
        assertEquals("dose", escapeFormulaVariableName("dose"))
        assertEquals("`Tooth Length`", escapeFormulaVariableName("Tooth Length"))
        assertEquals("`a+b`", escapeFormulaVariableName("a+b"))

        val rules = listOf(
            RecodeConditionRule("\$source > 20", "'High'"),
            RecodeConditionRule(">= 10", "'Medium'"),
        )
        val encoded = encodeTransformFormula(rules, elseExpr = "'Low'")
        assertEquals(listOf("> 20", "'High'", ">= 10", "'Medium'", "'Low'"), encoded)

        val (decodedRules, decodedElse) = decodeTransformFormula(encoded)
        assertEquals(2, decodedRules.size)
        assertEquals("> 20", decodedRules[0].condition)
        assertEquals("'High'", decodedRules[0].outputExpr)
        assertEquals("'Low'", decodedElse)
    }

    @Test
    fun catalogCoversAllCategorizedServerFunctions() {
        assertEquals(8, JamoviFormulaCatalog.categories.size)
        assertTrue(JamoviFormulaCatalog.functions.size >= 61)
        val names = JamoviFormulaCatalog.functions.map { it.name }.toSet()
        for (expected in listOf("LN", "LOG", "LOG10", "BOXCOX", "Z", "VMEAN", "IF", "IFMISS", "CONTAINS", "ROW", "SAMPLE")) {
            assertTrue(expected in names, "Missing $expected in JamoviFormulaCatalog")
        }
    }

    @Test
    fun computedRecodedAndFilterMutationsSurfaceServerFormulaErrorsCleanly() = runTest {
        val fakeServer = FakeDerivedVarServer()
        val coms = JamoviComsClient(fakeServer, parentContext = backgroundScope.coroutineContext)
        coms.connect("inst-derived")
        val store = DataSetGridStore(
            comsClient = coms,
            prefetchTiles = 0,
            parentContext = backgroundScope.coroutineContext,
        )

        try {
            store.loadInitial(
                instanceId = "inst-derived",
                title = "Derived Test",
                info = InfoResponse(
                    hasDataSet = true,
                    title = "Derived Test",
                    schema = DataSetSchema(
                        rowCount = 4,
                        vRowCount = 4,
                        rowCountExFiltered = 4,
                        columnCount = 1,
                        vColumnCount = 1,
                        filtersVisible = true,
                        columns = listOf(
                            DataSetSchema.ColumnSchema(
                                id = 1,
                                index = 0,
                                name = "len",
                                columnType = ColumnType.DATA,
                                dataType = DataSetSchema.ColumnSchema.DataType.DECIMAL,
                                measureType = DataSetSchema.MeasureType.CONTINUOUS,
                            ),
                        ),
                    ),
                ),
            )

            // 1. Valid computed column with LOG(len) -> lowered to LN(len)
            val okOutcome = store.upsertComputedVariable(
                ComputedVariableRequest(
                    name = "log_len",
                    formula = "LOG(len)",
                ),
            ).getOrThrow()
            assertNull(okOutcome.formulaError)
            assertEquals("LN(len)", okOutcome.column?.formula)

            // 2. Invalid formula surfaces server formulaMessage cleanly
            val badOutcome = store.upsertComputedVariable(
                ComputedVariableRequest(
                    columnId = okOutcome.column!!.id,
                    name = "log_len",
                    formula = "NO_SUCH_FN(len)",
                ),
            ).getOrThrow()
            assertEquals("Function NO_SUCH_FN() does not exist", badOutcome.formulaError)
            assertEquals("Function NO_SUCH_FN() does not exist", store.state.value.lastError)

            // 3. Recoded variable creates TransformSchema + RECODED column
            val recodeOutcome = store.upsertRecodedVariable(
                RecodedVariableRequest(
                    name = "len_group",
                    sourceColumnId = 1,
                    transformName = "Len Split",
                    rules = listOf(RecodeConditionRule("> 15", "'High'")),
                    elseExpr = "'Low'",
                ),
            ).getOrThrow()
            assertNull(recodeOutcome.formulaError)
            assertNotNull(recodeOutcome.transform)
            assertEquals(1, store.state.value.transforms.size)

            // 4. Filter rule updates activeFilterCount and rowCountExFiltered
            val filterOutcome = store.upsertFilterRule(
                FilterRuleRequest(formula = "len > 15", active = true),
            ).getOrThrow()
            assertNull(filterOutcome.formulaError)
            assertEquals(1, store.state.value.activeFilterCount)
            assertEquals(2, store.state.value.rowCountExFiltered)
        } finally {
            store.close()
            coms.close()
        }
    }

    private class FakeDerivedVarServer : ComsWebSocketConnector {
        private var nextColId = 10
        private var nextTransId = 1

        override suspend fun connect(instanceId: String): ComsWebSocketSession {
            val incoming = Channel<ByteArray>(Channel.UNLIMITED)
            return object : ComsWebSocketSession {
                override suspend fun sendBinary(bytes: ByteArray) {
                    val reqMsg = JamoviWireCodec.decodeComsMessage(bytes)
                    val rr = JamoviWireCodec.decodeDataSetRR(reqMsg.payload.toByteArray())
                    val replyRr = handleDataSetRR(rr)
                    val replyMsg = ComsMessage(
                        id = reqMsg.id,
                        instanceId = instanceId,
                        payloadType = JamoviComsClient.PAYLOAD_DATASET_RR,
                        payload = JamoviWireCodec.encodeDataSetRR(replyRr).toByteString(),
                        status = Status.COMPLETE,
                    )
                    incoming.send(JamoviWireCodec.encodeComsMessage(replyMsg))
                }

                override suspend fun receiveBinaryOrNull(): ByteArray? = incoming.receiveCatching().getOrNull()
                override suspend fun closeCleanly(reason: String) {
                    incoming.close()
                }
                override fun forceAbandon(reason: String) {
                    incoming.close()
                }
                override suspend fun awaitCloseInfo(): ComsCloseInfo = ComsCloseInfo(1000, "closed")
            }
        }

        private fun handleDataSetRR(req: DataSetRR): DataSetRR {
            if (req.op == GetSet.GET) {
                return DataSetRR(op = GetSet.GET, incData = req.incData, data_ = req.data_)
            }
            val inSchema = req.schema ?: DataSetSchema()
            val outTransforms = inSchema.transforms.map { tr ->
                val assignedId = if (tr.id == 0) nextTransId++ else tr.id
                tr.copy(
                    id = assignedId,
                    formulaMessage = tr.formula.map { "" },
                )
            }
            var filteredRows = 4
            var filtersChanged = false
            val outCols = inSchema.columns.map { col ->
                val assignedId = if (col.id == 0) nextColId++ else col.id
                val errMsg = if (col.formula.contains("NO_SUCH_FN")) {
                    "Function NO_SUCH_FN() does not exist"
                } else {
                    ""
                }
                if (col.columnType == ColumnType.FILTER && col.formula.isNotBlank() && col.active) {
                    filteredRows = 2
                    filtersChanged = true
                }
                col.copy(
                    id = assignedId,
                    name = col.name.ifBlank {
                        if (col.columnType == ColumnType.FILTER) "Filter 1" else "T1"
                    },
                    action = DataSetSchema.ColumnSchema.Action.MODIFY,
                    formulaMessage = errMsg,
                    dataChanged = true,
                )
            }
            return DataSetRR(
                op = GetSet.SET,
                incSchema = true,
                filtersChanged = filtersChanged,
                changesCount = 2,
                changesPosition = 1,
                schema = DataSetSchema(
                    rowCount = 4,
                    vRowCount = 4,
                    rowCountExFiltered = filteredRows,
                    filtersVisible = inSchema.filtersVisible,
                    columns = outCols,
                    transforms = outTransforms,
                ),
            )
        }
    }
}
