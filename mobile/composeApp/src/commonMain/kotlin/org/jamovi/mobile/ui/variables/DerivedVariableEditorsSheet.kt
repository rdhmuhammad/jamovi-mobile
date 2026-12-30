package org.jamovi.mobile.ui.variables

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jamovi.coms.ColumnType
import jamovi.coms.DataSetSchema
import org.jamovi.mobile.shared.datagrid.ComputedVariableRequest
import org.jamovi.mobile.shared.datagrid.DataGridSnapshotState
import org.jamovi.mobile.shared.datagrid.FilterRuleRequest
import org.jamovi.mobile.shared.datagrid.FormulaFunctionInfo
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.datagrid.JamoviFormulaCatalog
import org.jamovi.mobile.shared.datagrid.RecodeConditionRule
import org.jamovi.mobile.shared.datagrid.RecodedVariableRequest
import org.jamovi.mobile.shared.datagrid.escapeFormulaVariableName

enum class DerivedEditorTab(val title: String) {
    COMPUTED("Computed (fx)"),
    RECODED("Recoded (Transform)"),
    FILTERS("Filters"),
}

/**
 * Tablet sheet for Computed (`fx`), Recoded (`Transform`), and Filter variables (`JM-304`).
 *
 * Submits server-evaluated expressions (`server/jamovi/server/compute/functions.py`) and surfaces
 * `ColumnSchema.formulaMessage` / `TransformSchema.formulaMessage` syntax errors cleanly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DerivedVariableEditorsSheet(
    state: DataGridSnapshotState,
    initialTab: DerivedEditorTab = DerivedEditorTab.COMPUTED,
    initialColumnId: Int? = null,
    afterDisplayCol: Int? = null,
    formulaErrorFeedback: String? = null,
    onSubmitComputed: (ComputedVariableRequest) -> Unit,
    onSubmitRecoded: (RecodedVariableRequest) -> Unit,
    onSubmitFilter: (FilterRuleRequest) -> Unit,
    onToggleFilterActive: (filterColumnId: Int, active: Boolean) -> Unit,
    onToggleFiltersVisible: (visible: Boolean) -> Unit,
    onDeleteColumn: (columnId: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember(initialTab, initialColumnId) { mutableStateOf(initialTab) }

    val allCols = state.allColumns.ifEmpty { state.visibleColumns }
    val dataAndDerivedCols = remember(allCols) {
        allCols.filter { it.columnType != ColumnType.FILTER && !it.hidden }
    }
    val filterCols = remember(allCols) {
        allCols.filter { it.columnType == ColumnType.FILTER }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Derived Variables & Filters",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text("Close")
                }
            }

            TabRow(selectedTabIndex = activeTab.ordinal) {
                DerivedEditorTab.entries.forEach { tab ->
                    val label = if (tab == DerivedEditorTab.FILTERS && filterCols.isNotEmpty()) {
                        "${tab.title} (${state.activeFilterCount}/${filterCols.size})"
                    } else {
                        tab.title
                    }
                    Tab(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }

            if (!formulaErrorFeedback.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Formula Error",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = formulaErrorFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            when (activeTab) {
                DerivedEditorTab.COMPUTED -> ComputedVariableTabContent(
                    allColumns = allCols,
                    dataColumns = dataAndDerivedCols,
                    initialColumnId = initialColumnId?.takeIf { cid ->
                        allCols.any { it.id == cid && it.columnType == ColumnType.COMPUTED }
                    },
                    afterDisplayCol = afterDisplayCol,
                    isSyncing = state.isSyncing,
                    onSubmit = onSubmitComputed,
                    onDeleteColumn = onDeleteColumn,
                )

                DerivedEditorTab.RECODED -> RecodedVariableTabContent(
                    state = state,
                    dataColumns = dataAndDerivedCols,
                    initialColumnId = initialColumnId?.takeIf { cid ->
                        allCols.any { it.id == cid && it.columnType == ColumnType.RECODED }
                    },
                    afterDisplayCol = afterDisplayCol,
                    onSubmit = onSubmitRecoded,
                    onDeleteColumn = onDeleteColumn,
                )

                DerivedEditorTab.FILTERS -> FilterVariablesTabContent(
                    state = state,
                    filterColumns = filterCols,
                    dataColumns = dataAndDerivedCols,
                    initialFilterId = initialColumnId?.takeIf { cid ->
                        filterCols.any { it.id == cid }
                    },
                    onSubmitFilter = onSubmitFilter,
                    onToggleFilterActive = onToggleFilterActive,
                    onToggleFiltersVisible = onToggleFiltersVisible,
                    onDeleteFilter = onDeleteColumn,
                )
            }
        }
    }
}

@Composable
private fun ComputedVariableTabContent(
    allColumns: List<GridColumnMeta>,
    dataColumns: List<GridColumnMeta>,
    initialColumnId: Int?,
    afterDisplayCol: Int?,
    isSyncing: Boolean,
    onSubmit: (ComputedVariableRequest) -> Unit,
    onDeleteColumn: (Int) -> Unit,
) {
    val computedCols = remember(allColumns) {
        allColumns.filter { it.columnType == ColumnType.COMPUTED }
    }
    var selectedComputedId by remember(initialColumnId) { mutableStateOf(initialColumnId) }
    val editingCol = remember(selectedComputedId, computedCols) {
        selectedComputedId?.let { id -> computedCols.firstOrNull { it.id == id } }
    }

    var varName by remember(editingCol?.id) {
        mutableStateOf(editingCol?.name ?: suggestUniqueVarName("computed", allColumns))
    }
    var description by remember(editingCol?.id) {
        mutableStateOf(editingCol?.description ?: "")
    }
    var formulaText by remember(editingCol?.id, editingCol?.formula) {
        mutableStateOf(editingCol?.formula ?: "")
    }
    var measureType by remember(editingCol?.id) {
        mutableStateOf(editingCol?.measureType ?: DataSetSchema.MeasureType.NONE)
    }
    var localValidationErr by remember(editingCol?.id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Mode chips: New Computed vs existing Computed columns
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = selectedComputedId == null,
                onClick = { selectedComputedId = null },
                enabled = !isSyncing,
                label = { Text("+ New Computed") },
            )
            for (c in computedCols) {
                FilterChip(
                    selected = selectedComputedId == c.id,
                    onClick = { selectedComputedId = c.id },
                    enabled = !isSyncing,
                    label = {
                        Text(if (c.hasFormulaError) "${c.name} ⚠" else "fx ${c.name}")
                    },
                )
            }
        }

        if (editingCol != null && editingCol.hasFormulaError) {
            Text(
                text = "Current server error: ${editingCol.formulaMessage}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = varName,
                onValueChange = {
                    varName = it
                    localValidationErr = null
                },
                label = { Text("Computed Variable Name") },
                singleLine = true,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (optional)") },
                singleLine = true,
                enabled = !isSyncing,
                modifier = Modifier.weight(1.2f),
            )
        }

        OutlinedTextField(
            value = formulaText,
            onValueChange = {
                formulaText = it
                localValidationErr = null
            },
            label = { Text("Server Formula (e.g. LN(len), LOG(len), BOXCOX(len), Z(len))") },
            minLines = 2,
            maxLines = 4,
            enabled = !isSyncing,
            modifier = Modifier.fillMaxWidth(),
        )

        FormulaBuilderAssistant(
            variables = dataColumns.filter { it.id != editingCol?.id },
            includeSourceKeyword = false,
            onInsertToken = { token ->
                formulaText = appendFormulaToken(formulaText, token)
                localValidationErr = null
            },
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Measure:", style = MaterialTheme.typography.labelMedium)
            listOf(
                DataSetSchema.MeasureType.NONE to "Auto",
                DataSetSchema.MeasureType.CONTINUOUS to "Continuous",
                DataSetSchema.MeasureType.ORDINAL to "Ordinal",
                DataSetSchema.MeasureType.NOMINAL to "Nominal",
            ).forEach { (mt, lbl) ->
                FilterChip(
                    selected = measureType == mt,
                    onClick = { measureType = mt },
                    enabled = !isSyncing,
                    label = { Text(lbl) },
                )
            }
        }

        if (localValidationErr != null) {
            Text(
                text = localValidationErr!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editingCol != null) {
                OutlinedButton(
                    onClick = { onDeleteColumn(editingCol.id) },
                    enabled = !isSyncing,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete Computed")
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            Button(
                onClick = {
                    if (varName.trim().isEmpty()) {
                        localValidationErr = "Enter a variable name"
                        return@Button
                    }
                    if (formulaText.trim().isEmpty()) {
                        localValidationErr = "Enter a formula to evaluate on the server"
                        return@Button
                    }
                    onSubmit(
                        ComputedVariableRequest(
                            columnId = editingCol?.id,
                            afterDisplayCol = afterDisplayCol,
                            name = varName.trim(),
                            description = description.trim(),
                            formula = formulaText.trim(),
                            measureType = measureType,
                        ),
                    )
                },
                enabled = !isSyncing,
            ) {
                Text(if (editingCol == null) "Create Computed Variable" else "Update Formula")
            }
        }
    }
}

@Composable
private fun RecodedVariableTabContent(
    state: DataGridSnapshotState,
    dataColumns: List<GridColumnMeta>,
    initialColumnId: Int?,
    afterDisplayCol: Int?,
    onSubmit: (RecodedVariableRequest) -> Unit,
    onDeleteColumn: (Int) -> Unit,
) {
    val allCols = state.allColumns.ifEmpty { state.visibleColumns }
    val recodedCols = remember(allCols) {
        allCols.filter { it.columnType == ColumnType.RECODED }
    }
    var selectedRecodedId by remember(initialColumnId) { mutableStateOf(initialColumnId) }
    val editingCol = remember(selectedRecodedId, recodedCols) {
        selectedRecodedId?.let { id -> recodedCols.firstOrNull { it.id == id } }
    }

    val candidateSources = remember(dataColumns, editingCol?.id) {
        dataColumns.filter { it.id != editingCol?.id }
    }
    var sourceColumnId by remember(editingCol?.id, candidateSources) {
        val defaultSrc = editingCol?.parentId?.takeIf { it > 0 }
            ?: state.selection?.minCol?.let { state.visibleColumns.getOrNull(it)?.id }
            ?: candidateSources.firstOrNull()?.id
            ?: 0
        mutableStateOf(defaultSrc)
    }
    var selectedTransformId by remember(editingCol?.id, editingCol?.transform) {
        mutableStateOf(editingCol?.transform?.takeIf { it > 0 })
    }
    val activeTransform = remember(selectedTransformId, state.transforms) {
        selectedTransformId?.let { tid -> state.transforms.firstOrNull { it.id == tid } }
    }

    var varName by remember(editingCol?.id) { mutableStateOf(editingCol?.name ?: "") }
    var description by remember(editingCol?.id) { mutableStateOf(editingCol?.description ?: "") }
    var transformName by remember(activeTransform?.id) {
        mutableStateOf(activeTransform?.name ?: "Transform ${state.transforms.size + 1}")
    }
    var transformSuffix by remember(activeTransform?.id) {
        mutableStateOf(activeTransform?.suffix ?: "")
    }
    var measureType by remember(activeTransform?.id) {
        mutableStateOf(activeTransform?.measureType ?: DataSetSchema.MeasureType.NOMINAL)
    }

    val initialDecoded = remember(activeTransform?.id, activeTransform?.formula) {
        activeTransform?.toRulesAndElse()
            ?: (listOf(RecodeConditionRule("> 0", "'High'")) to "\$source")
    }
    val rules = remember(activeTransform?.id, activeTransform?.formula) {
        mutableStateListOf<RecodeConditionRule>().apply { addAll(initialDecoded.first) }
    }
    var elseExpr by remember(activeTransform?.id, activeTransform?.formula) {
        mutableStateOf(initialDecoded.second)
    }
    var localErr by remember(editingCol?.id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedRecodedId == null,
                onClick = { selectedRecodedId = null },
                enabled = !state.isSyncing,
                label = { Text("+ New Recoded") },
            )
            for (rc in recodedCols) {
                FilterChip(
                    selected = selectedRecodedId == rc.id,
                    onClick = { selectedRecodedId = rc.id },
                    enabled = !state.isSyncing,
                    label = { Text(if (rc.hasFormulaError) "${rc.name} ⚠" else "T ${rc.name}") },
                )
            }
        }

        // Source variable selector
        Text("Source Variable (\$source):", style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (src in candidateSources) {
                FilterChip(
                    selected = sourceColumnId == src.id,
                    onClick = { sourceColumnId = src.id },
                    enabled = !state.isSyncing,
                    label = { Text(src.name) },
                )
            }
        }

        // Transform selector (new vs reuse existing transform)
        if (state.transforms.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Transform:", style = MaterialTheme.typography.labelMedium)
                FilterChip(
                    selected = selectedTransformId == null,
                    onClick = { selectedTransformId = null },
                    enabled = !state.isSyncing,
                    label = { Text("+ New Transform") },
                )
                for (tr in state.transforms) {
                    FilterChip(
                        selected = selectedTransformId == tr.id,
                        onClick = { selectedTransformId = tr.id },
                        enabled = !state.isSyncing,
                        label = { Text(if (tr.hasError) "${tr.name} ⚠" else tr.name) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = varName,
                onValueChange = { varName = it },
                label = { Text("Recoded Name (blank = auto)") },
                singleLine = true,
                enabled = !state.isSyncing,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = transformName,
                onValueChange = { transformName = it },
                label = { Text("Transform Name") },
                singleLine = true,
                enabled = !state.isSyncing,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = transformSuffix,
                onValueChange = { transformSuffix = it },
                label = { Text("Suffix") },
                singleLine = true,
                enabled = !state.isSyncing,
                modifier = Modifier.weight(0.7f),
            )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Recode Conditions", style = MaterialTheme.typography.titleSmall)
                    OutlinedButton(
                        onClick = { rules += RecodeConditionRule("== ", "") },
                        enabled = !state.isSyncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("+ Add Condition")
                    }
                }

                rules.forEachIndexed { idx, rule ->
                    val condErr = activeTransform?.formulaMessage?.getOrNull(idx * 2)?.takeIf { it.isNotBlank() }
                    val thenErr = activeTransform?.formulaMessage?.getOrNull(idx * 2 + 1)?.takeIf { it.isNotBlank() }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("if \$source", style = MaterialTheme.typography.labelSmall)
                            OutlinedTextField(
                                value = rule.condition,
                                onValueChange = { rules[idx] = rule.copy(condition = it) },
                                label = { Text("Condition (e.g. > 20, == 'OJ')") },
                                singleLine = true,
                                enabled = !state.isSyncing,
                                modifier = Modifier.weight(1f),
                            )
                            Text("use", style = MaterialTheme.typography.labelSmall)
                            OutlinedTextField(
                                value = rule.outputExpr,
                                onValueChange = { rules[idx] = rule.copy(outputExpr = it) },
                                label = { Text("Output (e.g. 'High', 1)") },
                                singleLine = true,
                                enabled = !state.isSyncing,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { rules.removeAt(idx) },
                                enabled = !state.isSyncing,
                            ) {
                                Text("×")
                            }
                        }
                        if (condErr != null || thenErr != null) {
                            Text(
                                text = listOfNotNull(condErr, thenErr).joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("else use", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = elseExpr,
                        onValueChange = { elseExpr = it },
                        label = { Text("Fallback (e.g. \$source, 'Low', NA)") },
                        singleLine = true,
                        enabled = !state.isSyncing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Output Measure:", style = MaterialTheme.typography.labelMedium)
            listOf(
                DataSetSchema.MeasureType.NONE to "Auto",
                DataSetSchema.MeasureType.NOMINAL to "Nominal",
                DataSetSchema.MeasureType.ORDINAL to "Ordinal",
                DataSetSchema.MeasureType.CONTINUOUS to "Continuous",
            ).forEach { (mt, lbl) ->
                FilterChip(
                    selected = measureType == mt,
                    onClick = { measureType = mt },
                    enabled = !state.isSyncing,
                    label = { Text(lbl) },
                )
            }
        }

        if (localErr != null) {
            Text(
                text = localErr!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editingCol != null) {
                OutlinedButton(
                    onClick = { onDeleteColumn(editingCol.id) },
                    enabled = !state.isSyncing,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete Recoded")
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            Button(
                onClick = {
                    if (sourceColumnId <= 0) {
                        localErr = "Select a source variable first"
                        return@Button
                    }
                    localErr = null
                    onSubmit(
                        RecodedVariableRequest(
                            columnId = editingCol?.id,
                            afterDisplayCol = afterDisplayCol,
                            name = varName.trim(),
                            description = description.trim(),
                            sourceColumnId = sourceColumnId,
                            transformId = selectedTransformId,
                            transformName = transformName.trim(),
                            transformSuffix = transformSuffix.trim(),
                            measureType = measureType,
                            rules = rules.toList(),
                            elseExpr = elseExpr.trim().ifEmpty { "\$source" },
                        ),
                    )
                },
                enabled = !state.isSyncing && candidateSources.isNotEmpty(),
            ) {
                Text(if (editingCol == null) "Create Recoded Variable" else "Update Recoded Variable")
            }
        }
    }
}

@Composable
private fun FilterVariablesTabContent(
    state: DataGridSnapshotState,
    filterColumns: List<GridColumnMeta>,
    dataColumns: List<GridColumnMeta>,
    initialFilterId: Int?,
    onSubmitFilter: (FilterRuleRequest) -> Unit,
    onToggleFilterActive: (Int, Boolean) -> Unit,
    onToggleFiltersVisible: (Boolean) -> Unit,
    onDeleteFilter: (Int) -> Unit,
) {
    var editingFilterId by remember(initialFilterId) { mutableStateOf(initialFilterId) }
    val editingFilter = remember(editingFilterId, filterColumns) {
        editingFilterId?.let { fid -> filterColumns.firstOrNull { it.id == fid } }
    }

    var formulaText by remember(editingFilter?.id, editingFilter?.formula) {
        mutableStateOf(editingFilter?.formula ?: "")
    }
    var description by remember(editingFilter?.id) {
        mutableStateOf(editingFilter?.description ?: "")
    }
    var active by remember(editingFilter?.id) {
        mutableStateOf(editingFilter?.active ?: true)
    }
    var localErr by remember(editingFilter?.id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Active rows: ${state.rowCountExFiltered} / ${state.rawRowCount}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = if (state.filtersVisible) {
                            "Showing all rows (filtered-out rows dimmed)"
                        } else {
                            "Hiding filtered-out rows from spreadsheet"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Show excluded", style = MaterialTheme.typography.labelSmall)
                    Switch(
                        checked = state.filtersVisible,
                        onCheckedChange = onToggleFiltersVisible,
                        enabled = !state.isSyncing,
                    )
                }
            }
        }

        if (filterColumns.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (fc in filterColumns) {
                    Surface(
                        color = if (editingFilterId == fc.id) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${fc.name}: ${fc.formula.ifBlank { "(empty)" }}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    if (fc.description.isNotBlank()) {
                                        Text(
                                            text = fc.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (fc.hasFormulaError) {
                                        Text(
                                            text = "⚠ ${fc.formulaMessage}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Switch(
                                        checked = fc.active,
                                        onCheckedChange = { onToggleFilterActive(fc.id, it) },
                                        enabled = !state.isSyncing,
                                    )
                                    TextButton(
                                        onClick = { editingFilterId = if (editingFilterId == fc.id) null else fc.id },
                                        enabled = !state.isSyncing,
                                    ) {
                                        Text(if (editingFilterId == fc.id) "New" else "Edit")
                                    }
                                    TextButton(
                                        onClick = {
                                            if (editingFilterId == fc.id) editingFilterId = null
                                            onDeleteFilter(fc.id)
                                        },
                                        enabled = !state.isSyncing,
                                    ) {
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        Text(
            text = if (editingFilter == null) "Add Row Filter" else "Edit ${editingFilter.name}",
            style = MaterialTheme.typography.titleSmall,
        )

        OutlinedTextField(
            value = formulaText,
            onValueChange = {
                formulaText = it
                localErr = null
            },
            label = { Text("Filter Expression (e.g. len > 20 and supp == 'OJ')") },
            singleLine = true,
            enabled = !state.isSyncing,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("==", "!=", ">", ">=", "<", "<=", "and", "or", "not").forEach { op ->
                OutlinedButton(
                    onClick = { formulaText = appendFormulaToken(formulaText, " $op ") },
                    enabled = !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(op, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        FormulaBuilderAssistant(
            variables = dataColumns,
            includeSourceKeyword = false,
            onInsertToken = { tok ->
                formulaText = appendFormulaToken(formulaText, tok)
                localErr = null
            },
        )

        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Filter Note / Description (optional)") },
            singleLine = true,
            enabled = !state.isSyncing,
            modifier = Modifier.fillMaxWidth(),
        )

        if (localErr != null) {
            Text(
                text = localErr!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    if (formulaText.trim().isEmpty()) {
                        localErr = "Enter a filter condition"
                        return@Button
                    }
                    localErr = null
                    onSubmitFilter(
                        FilterRuleRequest(
                            filterColumnId = editingFilter?.id,
                            formula = formulaText.trim(),
                            description = description.trim(),
                            active = active,
                        ),
                    )
                },
                enabled = !state.isSyncing,
            ) {
                Text(if (editingFilter == null) "Apply New Filter" else "Update Filter")
            }
        }
    }
}

@Composable
private fun FormulaBuilderAssistant(
    variables: List<GridColumnMeta>,
    includeSourceKeyword: Boolean,
    onInsertToken: (String) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf("Math") }
    var selectedFn by remember { mutableStateOf<FormulaFunctionInfo?>(null) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Insert Variable:", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (includeSourceKeyword) {
                    OutlinedButton(
                        onClick = { onInsertToken("\$source") },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("\$source", style = MaterialTheme.typography.labelSmall)
                    }
                }
                for (v in variables) {
                    OutlinedButton(
                        onClick = { onInsertToken(escapeFormulaVariableName(v.name)) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(v.name, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Text("Server Functions (${JamoviFormulaCatalog.functions.size}):", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (cat in JamoviFormulaCatalog.categories) {
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (fn in JamoviFormulaCatalog.byCategory(selectedCategory)) {
                    OutlinedButton(
                        onClick = {
                            selectedFn = fn
                            onInsertToken("${fn.name}(")
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(fn.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            val info = selectedFn
            if (info != null) {
                Text(
                    text = "${info.signature} — ${info.description}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.extraSmall)
                        .padding(6.dp),
                )
            }
        }
    }
}

private fun appendFormulaToken(existing: String, token: String): String {
    if (existing.isEmpty()) return token.trimStart()
    val needsSpace = !existing.endsWith("(") && !existing.endsWith(" ") && !token.startsWith(" ") && !token.startsWith(")")
    return if (needsSpace) "$existing $token" else "$existing$token"
}

private fun suggestUniqueVarName(prefix: String, existing: List<GridColumnMeta>): String {
    val names = existing.map { it.name }.toSet()
    var i = 1
    while ("${prefix}_$i" in names) i++
    return "${prefix}_$i"
}
