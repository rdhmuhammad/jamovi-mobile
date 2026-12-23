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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jamovi.coms.ColumnType
import jamovi.coms.DataSetSchema
import jamovi.coms.VariableLevel
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.datagrid.VariableUpdateRequest
import org.jamovi.mobile.shared.datagrid.normalizeMissingValueRule
import org.jamovi.mobile.shared.datagrid.validateVariableUpdate

/**
 * Tablet Variable & Measure-Type Editor Drawer/Sheet (`JM-303`).
 *
 * Lets the user inspect and modify a variable's name, description, measure type (`NOMINAL`,
 * `ORDINAL`, `CONTINUOUS`), data type (`INTEGER`, `DECIMAL`, `TEXT`), decimal precision, factor
 * levels (`VariableLevel` pin/reorder/rename/add), missing-value rules, and variable add/delete.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VariableEditorSheet(
    columns: List<GridColumnMeta>,
    initialColumnIndex: Int,
    isSyncing: Boolean,
    serverError: String?,
    onSelectColumnIndex: (Int) -> Unit,
    onApplyUpdate: (VariableUpdateRequest) -> Unit,
    onInsertVariable: (afterDisplayCol: Int) -> Unit,
    onDeleteVariable: (columnId: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (columns.isEmpty()) {
        onDismiss()
        return
    }
    val colIdx = initialColumnIndex.coerceIn(0, columns.lastIndex)
    val column = columns[colIdx]

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by remember(column.id, column.name) { mutableStateOf(column.name) }
    var description by remember(column.id, column.description) { mutableStateOf(column.description) }
    var measureType by remember(column.id, column.measureType) {
        mutableStateOf(
            if (column.measureType == DataSetSchema.MeasureType.NONE) {
                DataSetSchema.MeasureType.NOMINAL
            } else {
                column.measureType
            },
        )
    }
    var dataType by remember(column.id, column.dataType) {
        mutableStateOf(
            if (column.dataType == DataSetSchema.ColumnSchema.DataType.NO_DATA_TYPE) {
                DataSetSchema.ColumnSchema.DataType.DECIMAL
            } else {
                column.dataType
            },
        )
    }
    var autoMeasure by remember(column.id, column.autoMeasure) { mutableStateOf(column.autoMeasure) }
    var trimLevels by remember(column.id, column.trimLevels) { mutableStateOf(column.trimLevels) }
    var dps by remember(column.id, column.dps) { mutableIntStateOf(column.dps.coerceIn(0, 8)) }

    val levelsList = remember(column.id, column.orderedLevels) {
        mutableStateListOf<VariableLevel>().apply { addAll(column.orderedLevels) }
    }
    val missingRules = remember(column.id, column.missingValues) {
        mutableStateListOf<String>().apply { addAll(column.missingValues) }
    }

    var newLevelValueText by remember(column.id) { mutableStateOf("") }
    var newLevelLabelText by remember(column.id) { mutableStateOf("") }
    var newMissingRuleText by remember(column.id) { mutableStateOf("") }
    var localError by remember(column.id) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top bar: variable navigation & Add/Delete variable buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { if (colIdx > 0) onSelectColumnIndex(colIdx - 1) },
                        enabled = colIdx > 0 && !isSyncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("< Prev")
                    }
                    Text(
                        text = "Variable ${colIdx + 1}/${columns.size}: ${column.name}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OutlinedButton(
                        onClick = { if (colIdx < columns.lastIndex) onSelectColumnIndex(colIdx + 1) },
                        enabled = colIdx < columns.lastIndex && !isSyncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Next >")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onInsertVariable(colIdx) },
                        enabled = !isSyncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("+ Var")
                    }
                    if (columns.size > 1 && column.columnType == ColumnType.DATA) {
                        OutlinedButton(
                            onClick = { onDeleteVariable(column.id) },
                            enabled = !isSyncing,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Delete")
                        }
                    }
                }
            }

            HorizontalDivider()

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            localError = null
                        },
                        label = { Text("Variable Name") },
                        singleLine = true,
                        enabled = !isSyncing && column.columnType != ColumnType.OUTPUT,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description") },
                        maxLines = 2,
                        enabled = !isSyncing,
                        modifier = Modifier.weight(1.4f),
                    )
                }

                // Measure Type selector
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (autoMeasure) "Measure Type (auto-detected)" else "Measure Type",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            DataSetSchema.MeasureType.NOMINAL to "Nominal (N)",
                            DataSetSchema.MeasureType.ORDINAL to "Ordinal (O)",
                            DataSetSchema.MeasureType.CONTINUOUS to "Continuous (C)",
                        ).forEach { (mt, label) ->
                            FilterChip(
                                selected = measureType == mt,
                                onClick = {
                                    measureType = mt
                                    autoMeasure = false
                                    // Smoothly transition Text -> Integer if user selects Continuous
                                    if (mt == DataSetSchema.MeasureType.CONTINUOUS &&
                                        dataType == DataSetSchema.ColumnSchema.DataType.TEXT
                                    ) {
                                        dataType = DataSetSchema.ColumnSchema.DataType.INTEGER
                                    }
                                    localError = null
                                },
                                enabled = !isSyncing && !column.isComputedOrFilter,
                                label = { Text(label) },
                            )
                        }
                    }
                }

                // Data Type & Decimal Places selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Data Type", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                DataSetSchema.ColumnSchema.DataType.INTEGER to "Integer",
                                DataSetSchema.ColumnSchema.DataType.DECIMAL to "Decimal",
                                DataSetSchema.ColumnSchema.DataType.TEXT to "Text",
                            ).forEach { (dt, label) ->
                                FilterChip(
                                    selected = dataType == dt,
                                    onClick = {
                                        dataType = dt
                                        autoMeasure = false
                                        if (dt == DataSetSchema.ColumnSchema.DataType.TEXT &&
                                            measureType == DataSetSchema.MeasureType.CONTINUOUS
                                        ) {
                                            measureType = DataSetSchema.MeasureType.NOMINAL
                                        }
                                        localError = null
                                    },
                                    enabled = !isSyncing && !column.isComputedOrFilter,
                                    label = { Text(label) },
                                )
                            }
                        }
                    }

                    if (dataType == DataSetSchema.ColumnSchema.DataType.DECIMAL) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Decimals:", style = MaterialTheme.typography.labelMedium)
                            OutlinedButton(
                                onClick = { if (dps > 0) dps-- },
                                enabled = dps > 0 && !isSyncing,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp),
                            ) { Text("-") }
                            Text(dps.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedButton(
                                onClick = { if (dps < 8) dps++ },
                                enabled = dps < 8 && !isSyncing,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp),
                            ) { Text("+") }
                        }
                    }
                }

                // Factor Levels Editor (Nominal / Ordinal)
                if (measureType != DataSetSchema.MeasureType.CONTINUOUS) {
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
                                Text("Factor Levels (${levelsList.size})", style = MaterialTheme.typography.titleSmall)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = trimLevels,
                                        onCheckedChange = { trimLevels = it },
                                        enabled = !isSyncing,
                                    )
                                    Text("Retain only used levels (trim)", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            levelsList.forEachIndexed { index, lvl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = lvl.importValue.ifBlank { lvl.value_.toString() },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(48.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    OutlinedTextField(
                                        value = lvl.label,
                                        onValueChange = { updatedLabel ->
                                            levelsList[index] = lvl.copy(
                                                label = updatedLabel,
                                                pinned = true,
                                            )
                                            autoMeasure = false
                                        },
                                        singleLine = true,
                                        enabled = !isSyncing,
                                        modifier = Modifier.weight(1f),
                                    )
                                    FilterChip(
                                        selected = lvl.pinned,
                                        onClick = {
                                            levelsList[index] = lvl.copy(pinned = !lvl.pinned)
                                            autoMeasure = false
                                        },
                                        enabled = !isSyncing,
                                        label = { Text(if (lvl.pinned) "Pinned" else "Pin", style = MaterialTheme.typography.labelSmall) },
                                    )
                                    TextButton(
                                        onClick = {
                                            if (index > 0) {
                                                val moved = levelsList.removeAt(index)
                                                levelsList.add(index - 1, moved.copy(pinned = true))
                                                autoMeasure = false
                                            }
                                        },
                                        enabled = index > 0 && !isSyncing,
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                    ) { Text("↑") }
                                    TextButton(
                                        onClick = {
                                            if (index < levelsList.lastIndex) {
                                                val moved = levelsList.removeAt(index)
                                                levelsList.add(index + 1, moved.copy(pinned = true))
                                                autoMeasure = false
                                            }
                                        },
                                        enabled = index < levelsList.lastIndex && !isSyncing,
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                    ) { Text("↓") }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (dataType == DataSetSchema.ColumnSchema.DataType.INTEGER) {
                                    OutlinedTextField(
                                        value = newLevelValueText,
                                        onValueChange = { newLevelValueText = it },
                                        label = { Text("Code (int)") },
                                        singleLine = true,
                                        enabled = !isSyncing,
                                        modifier = Modifier.width(108.dp),
                                    )
                                }
                                OutlinedTextField(
                                    value = newLevelLabelText,
                                    onValueChange = { newLevelLabelText = it },
                                    label = { Text("New Level Label") },
                                    singleLine = true,
                                    enabled = !isSyncing,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        val lbl = newLevelLabelText.trim()
                                        if (lbl.isEmpty()) {
                                            localError = "Level label cannot be empty"
                                            return@OutlinedButton
                                        }
                                        val code = if (dataType == DataSetSchema.ColumnSchema.DataType.INTEGER) {
                                            val parsed = newLevelValueText.trim().toIntOrNull()
                                                ?: ((levelsList.maxOfOrNull { it.value_ } ?: 0) + 1)
                                            if (levelsList.any { it.value_ == parsed }) {
                                                localError = "Level code $parsed is already in use"
                                                return@OutlinedButton
                                            }
                                            parsed
                                        } else {
                                            levelsList.size
                                        }
                                        levelsList += VariableLevel(
                                            value_ = code,
                                            label = lbl,
                                            importValue = if (dataType == DataSetSchema.ColumnSchema.DataType.TEXT) lbl else code.toString(),
                                            pinned = true,
                                        )
                                        autoMeasure = false
                                        newLevelValueText = ""
                                        newLevelLabelText = ""
                                        localError = null
                                    },
                                    enabled = !isSyncing,
                                ) {
                                    Text("Add Level")
                                }
                            }
                        }
                    }
                }

                // Missing Value Rules Editor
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
                        Text("Missing Values (${missingRules.size})", style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = newMissingRuleText,
                                onValueChange = { newMissingRuleText = it },
                                label = { Text("Rule or value (e.g. -99, < 0, == 'NA')") },
                                singleLine = true,
                                enabled = !isSyncing,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = {
                                    val normalized = normalizeMissingValueRule(newMissingRuleText, dataType)
                                    if (normalized == null) {
                                        localError = "Enter a missing-value rule like '-99' or '< 0'"
                                    } else {
                                        if (normalized !in missingRules) {
                                            missingRules += normalized
                                        }
                                        newMissingRuleText = ""
                                        localError = null
                                    }
                                },
                                enabled = !isSyncing,
                            ) {
                                Text("Add Rule")
                            }
                        }
                        if (missingRules.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                missingRules.forEachIndexed { idx, rule ->
                                    InputChip(
                                        selected = true,
                                        onClick = { missingRules.removeAt(idx) },
                                        enabled = !isSyncing,
                                        label = { Text("$rule ×") },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val displayError = localError ?: serverError
            if (!displayError.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = displayError,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        name = column.name
                        description = column.description
                        measureType = if (column.measureType == DataSetSchema.MeasureType.NONE) {
                            DataSetSchema.MeasureType.NOMINAL
                        } else {
                            column.measureType
                        }
                        dataType = if (column.dataType == DataSetSchema.ColumnSchema.DataType.NO_DATA_TYPE) {
                            DataSetSchema.ColumnSchema.DataType.DECIMAL
                        } else {
                            column.dataType
                        }
                        autoMeasure = column.autoMeasure
                        trimLevels = column.trimLevels
                        dps = column.dps.coerceIn(0, 8)
                        levelsList.clear()
                        levelsList.addAll(column.orderedLevels)
                        missingRules.clear()
                        missingRules.addAll(column.missingValues)
                        localError = null
                    },
                    enabled = !isSyncing,
                ) {
                    Text("Revert")
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isSyncing,
                ) {
                    Text("Close")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val req = VariableUpdateRequest(
                            columnId = column.id,
                            name = name.trim(),
                            description = description.trim(),
                            dataType = dataType,
                            measureType = measureType,
                            autoMeasure = autoMeasure,
                            trimLevels = trimLevels,
                            orderedLevels = levelsList.toList(),
                            missingValues = missingRules.toList(),
                            dps = dps,
                        )
                        val validationErr = validateVariableUpdate(req, columns)
                        if (validationErr != null) {
                            localError = validationErr
                        } else {
                            localError = null
                            onApplyUpdate(req)
                        }
                    },
                    enabled = !isSyncing,
                ) {
                    Text("Apply Variable")
                }
            }
        }
    }
}
