package org.jamovi.mobile.ui.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jamovi.coms.AnalysisRequest
import kotlinx.coroutines.launch
import org.jamovi.mobile.shared.analysis.ActiveAnalysisItem
import org.jamovi.mobile.shared.analysis.AnalysisOptionSpec
import org.jamovi.mobile.shared.analysis.AnalysisOptionSynchronizer
import org.jamovi.mobile.shared.analysis.AnalysisSessionStore
import org.jamovi.mobile.shared.analysis.AnalysisSpec
import org.jamovi.mobile.shared.analysis.AnalysisWorkspaceSnapshot
import org.jamovi.mobile.shared.analysis.EnableExpressionEvaluator
import org.jamovi.mobile.shared.analysis.ExternalModuleAnalysisSummary
import org.jamovi.mobile.shared.analysis.ModuleCompatibilityChecker
import org.jamovi.mobile.shared.analysis.OptionValue
import org.jamovi.mobile.shared.analysis.UiNodeSpec
import org.jamovi.mobile.shared.analysis.VariableFilterHelper
import org.jamovi.mobile.shared.analysis.generated.JamoviGeneratedCatalog
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.datagrid.parseFiniteDoubleOrNull

/**
 * Auto-generated Compose Multiplatform tablet Analysis Controls & Variable Assignment panel (`JM-402`)
 * with custom-JS `.jmo` third-party module guard (`JM-405`).
 */
@Composable
fun JamoviAnalysisFormPanel(
    snapshot: AnalysisWorkspaceSnapshot,
    analysisStore: AnalysisSessionStore,
    datasetColumns: List<GridColumnMeta>,
    serverBaseUrl: String,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var showCatalogPicker by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium),
    ) {
        // Header bar: "+ New Analysis" catalog button + active analysis selector tabs
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Statistical Analyses (${snapshot.analyses.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Button(
                        onClick = { showCatalogPicker = true },
                        enabled = snapshot.instanceId.isNotBlank() && !snapshot.isSubmitting,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("+ Add Analysis", style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (snapshot.analyses.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (item in snapshot.analyses) {
                            val isSelected = snapshot.selectedAnalysis?.analysisId == item.analysisId
                            FilterChip(
                                selected = isSelected,
                                onClick = { analysisStore.selectAnalysis(item.analysisId) },
                                label = {
                                    val prefix = if (item.isCustomJsFallback) "JS " else ""
                                    Text(
                                        text = "$prefix#${item.analysisId} ${item.title}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }

                if (snapshot.isSubmitting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
                }
            }
        }

        HorizontalDivider()

        val active = snapshot.selectedAnalysis
        if (active == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (snapshot.instanceId.isBlank()) {
                        "Open a dataset first, then tap '+ Add Analysis' to configure statistical models."
                    } else {
                        "Tap '+ Add Analysis' to configure T-Tests, ANOVA, Repeated Measures, Regression, CFA, or Plots."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Active analysis title & Run / Delete controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = active.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${active.ns}::${active.name} • rev ${active.revision} • ${active.status.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch { analysisStore.rerunAnalysis(active.analysisId) }
                            },
                            enabled = !snapshot.isSubmitting,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Run", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch { analysisStore.deleteAnalysis(active.analysisId) }
                            },
                            enabled = !snapshot.isSubmitting,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Delete", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                if (!snapshot.lastError.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = snapshot.lastError!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }

                val spec = active.spec
                if (active.isCustomJsFallback || spec == null) {
                    CustomJsModuleGuardCard(
                        analysis = active,
                        serverBaseUrl = serverBaseUrl,
                        instanceId = snapshot.instanceId,
                        onRerun = { scope.launch { analysisStore.rerunAnalysis(active.analysisId) } },
                    )
                } else {
                    val optionsByName = remember(spec) { spec.options.associateBy { it.name } }
                    for (node in spec.uiNodes) {
                        RenderUiNode(
                            node = node,
                            spec = spec,
                            optionsByName = optionsByName,
                            currentOptions = active.options,
                            datasetColumns = datasetColumns,
                            parentEnabled = !snapshot.isSubmitting,
                            onOptionChange = { optName, optVal ->
                                scope.launch {
                                    analysisStore.updateOption(
                                        analysisId = active.analysisId,
                                        optionName = optName,
                                        value = optVal,
                                        datasetColumns = datasetColumns,
                                        perform = AnalysisRequest.Perform.RUN,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCatalogPicker) {
        AnalysisCatalogPickerSheet(
            externalAnalyses = snapshot.externalAnalyses,
            onSelectAnalysis = { spec ->
                showCatalogPicker = false
                scope.launch {
                    analysisStore.createAnalysis(
                        spec = spec,
                        datasetColumns = datasetColumns,
                        perform = AnalysisRequest.Perform.INIT,
                    )
                }
            },
            onSelectExternalModule = { ext ->
                showCatalogPicker = false
                scope.launch {
                    analysisStore.openExternalModuleAnalysis(
                        ns = ext.ns,
                        name = ext.name,
                        title = ext.title,
                    )
                }
            },
            onDismiss = { showCatalogPicker = false },
        )
    }
}

@Composable
private fun CustomJsModuleGuardCard(
    analysis: ActiveAnalysisItem,
    serverBaseUrl: String,
    instanceId: String,
    onRerun: () -> Unit,
) {
    val fallbackUrl = remember(serverBaseUrl, instanceId, analysis.analysisId, analysis.ns, analysis.name) {
        ModuleCompatibilityChecker.buildAnalysisUiFallbackUrl(
            serverBaseUrl = serverBaseUrl,
            instanceId = instanceId,
            analysisId = analysis.analysisId,
            ns = analysis.ns,
            name = analysis.name,
        )
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Custom-JS Module Guard (${analysis.ns}::${analysis.name})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = "This third-party .jmo module uses custom JavaScript UI scripts (ui/*.src.js) outside pure-YAML Compose codegen. Existing saved options and server results remain fully viewable in ResultsView without crashing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = "Authenticated Web UI fallback endpoint: $fallbackUrl",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onRerun) {
                    Text("Re-run Saved Options on Server")
                }
            }
        }
    }
}

@Composable
private fun RenderUiNode(
    node: UiNodeSpec,
    spec: AnalysisSpec,
    optionsByName: Map<String, AnalysisOptionSpec>,
    currentOptions: Map<String, OptionValue>,
    datasetColumns: List<GridColumnMeta>,
    parentEnabled: Boolean,
    onOptionChange: (String, OptionValue) -> Unit,
) {
    val nodeEnabled = parentEnabled && EnableExpressionEvaluator.isEnabled(node.enable, currentOptions, spec)

    when (node.type) {
        "VariableSupplier" -> {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (datasetColumns.isNotEmpty()) {
                        Text(
                            text = "Dataset Variables (${datasetColumns.count { !it.hidden && it.columnType.name != "FILTER" }})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    for (child in node.children) {
                        RenderUiNode(child, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                    }
                }
            }
        }

        "TargetLayoutBox", "LayoutBox", "Supplier" -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (node.label.isNotBlank()) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                for (child in node.children) {
                    RenderUiNode(child, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                }
            }
        }

        "Label" -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (node.label.isNotBlank()) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                for (child in node.children) {
                    RenderUiNode(child, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                }
            }
        }

        "CollapseBox" -> {
            var expanded by remember(spec.name, node.label) { mutableStateOf(!node.collapsed) }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = node.label.ifBlank { node.name.ifBlank { "Section" } },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (expanded) "▾" else "▸",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    if (expanded) {
                        HorizontalDivider()
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (child in node.children) {
                                RenderUiNode(child, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                            }
                        }
                    }
                }
            }
        }

        "VariablesListBox" -> {
            val optSpec = optionsByName[node.name]
            if (optSpec != null) {
                when {
                    optSpec.type == "Pairs" || node.columns.size == 2 -> {
                        PairsAssignmentControl(
                            optionSpec = optSpec,
                            node = node,
                            currentValue = currentOptions[optSpec.name],
                            datasetColumns = datasetColumns,
                            allOptions = currentOptions,
                            spec = spec,
                            enabled = nodeEnabled,
                            onChange = { onOptionChange(optSpec.name, it) },
                        )
                    }
                    optSpec.type == "Variable" || node.maxItemCount == 1 -> {
                        SingleVariableSlotControl(
                            optionSpec = optSpec,
                            node = node,
                            currentValue = currentOptions[optSpec.name],
                            datasetColumns = datasetColumns,
                            enabled = nodeEnabled,
                            onChange = { onOptionChange(optSpec.name, it) },
                        )
                    }
                    else -> {
                        MultiVariableSlotControl(
                            optionSpec = optSpec,
                            node = node,
                            currentValue = currentOptions[optSpec.name],
                            datasetColumns = datasetColumns,
                            enabled = nodeEnabled,
                            onChange = { onOptionChange(optSpec.name, it) },
                        )
                    }
                }
            }
        }

        "RMAnovaFactorsBox" -> {
            val optName = node.name.ifBlank { "rm" }
            RmAnovaFactorsControl(
                label = node.label.ifBlank { "Repeated Measures Factors" },
                currentValue = currentOptions[optName],
                enabled = nodeEnabled,
                onChange = { onOptionChange(optName, it) },
            )
        }

        "ListBox" -> {
            val optSpec = optionsByName[node.name]
            when {
                node.name == "rmCells" -> {
                    RmCellsAssignmentControl(
                        currentRmCells = currentOptions["rmCells"],
                        datasetColumns = datasetColumns,
                        enabled = nodeEnabled,
                        onChange = { onOptionChange("rmCells", it) },
                    )
                }
                spec.name == "cfa" && node.name == "factors" -> {
                    CfaFactorsControl(
                        optionSpec = optSpec,
                        currentFactors = currentOptions["factors"],
                        datasetColumns = datasetColumns,
                        enabled = nodeEnabled,
                        onChange = { onOptionChange("factors", it) },
                    )
                }
                node.name == "blocks" -> {
                    RegressionBlocksControl(
                        currentBlocks = currentOptions["blocks"],
                        availablePredictors = AnalysisOptionSynchronizer.extractStringList(currentOptions["covs"]) +
                            AnalysisOptionSynchronizer.extractStringList(currentOptions["factors"]),
                        enabled = nodeEnabled,
                        onChange = { onOptionChange("blocks", it) },
                    )
                }
                optSpec?.type == "Terms" -> {
                    ModelTermsControl(
                        optionSpec = optSpec,
                        currentTerms = currentOptions[optSpec.name],
                        candidateVariables = candidateVariablesForTerms(spec, optSpec.name, currentOptions),
                        enabled = nodeEnabled,
                        onChange = { onOptionChange(optSpec.name, it) },
                    )
                }
                node.columns.isNotEmpty() && optSpec != null -> {
                    ColumnarMapListControl(
                        optionSpec = optSpec,
                        node = node,
                        currentValue = currentOptions[optSpec.name],
                        datasetColumns = datasetColumns,
                        enabled = nodeEnabled,
                        onChange = { onOptionChange(optSpec.name, it) },
                    )
                }
            }
        }

        "CheckBox" -> {
            CheckBoxOptionControl(
                node = node,
                optionsByName = optionsByName,
                currentOptions = currentOptions,
                enabled = nodeEnabled,
                onOptionChange = onOptionChange,
            )
            if (node.children.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (ch in node.children) {
                        RenderUiNode(ch, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                    }
                }
            }
        }

        "RadioButton" -> {
            val targetOptName = node.optionName.ifBlank { node.name }
            val optSpec = optionsByName[targetOptName]
            val selectedVal = (currentOptions[targetOptName] as? OptionValue.StringVal)?.value
            val isSelected = selectedVal == node.optionPart
            val label = node.label.ifBlank {
                optSpec?.choices?.firstOrNull { it.name == node.optionPart }?.title ?: node.optionPart
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = nodeEnabled) {
                        onOptionChange(targetOptName, OptionValue.StringVal(node.optionPart))
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = isSelected,
                    onClick = { onOptionChange(targetOptName, OptionValue.StringVal(node.optionPart)) },
                    enabled = nodeEnabled,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (nodeEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (node.children.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (ch in node.children) {
                        RenderUiNode(ch, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
                    }
                }
            }
        }

        "ComboBox", "ModeSelector" -> {
            val optSpec = optionsByName[node.name]
            if (optSpec != null) {
                ComboBoxOptionControl(
                    node = node,
                    optionSpec = optSpec,
                    currentValue = currentOptions[optSpec.name],
                    enabled = nodeEnabled,
                    onChange = { onOptionChange(optSpec.name, it) },
                )
            }
        }

        "TextBox" -> {
            val optSpec = optionsByName[node.name]
            if (optSpec != null) {
                TextBoxOptionControl(
                    node = node,
                    optionSpec = optSpec,
                    currentValue = currentOptions[optSpec.name],
                    enabled = nodeEnabled,
                    onChange = { onOptionChange(optSpec.name, it) },
                )
            }
        }

        else -> {
            for (child in node.children) {
                RenderUiNode(child, spec, optionsByName, currentOptions, datasetColumns, nodeEnabled, onOptionChange)
            }
        }
    }
}

@Composable
private fun SingleVariableSlotControl(
    optionSpec: AnalysisOptionSpec,
    node: UiNodeSpec,
    currentValue: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val selectedVar = when (currentValue) {
        is OptionValue.StringVal -> currentValue.value.takeIf { it.isNotBlank() }
        is OptionValue.ListVal -> (currentValue.items.firstOrNull() as? OptionValue.StringVal)?.value
        else -> null
    }
    val eligible = remember(datasetColumns, optionSpec, node) {
        VariableFilterHelper.eligibleColumns(datasetColumns, optionSpec, node)
    }
    var menuExpanded by remember { mutableStateOf(false) }
    val slotTitle = node.label.ifBlank { optionSpec.title.ifBlank { optionSpec.name } }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(slotTitle, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = selectedVar ?: "Unassigned",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selectedVar != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (selectedVar != null) {
                    TextButton(
                        onClick = {
                            onChange(
                                if (optionSpec.type == "Variables") OptionValue.ListVal(emptyList()) else OptionValue.NullVal,
                            )
                        },
                        enabled = enabled,
                    ) {
                        Text("Clear")
                    }
                }
                Box {
                    OutlinedButton(
                        onClick = { menuExpanded = true },
                        enabled = enabled && eligible.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(if (selectedVar == null) "Select Variable" else "Change")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        for (col in eligible) {
                            DropdownMenuItem(
                                text = { Text("${col.name} (${col.measureType.name.firstOrNull() ?: '-'})") },
                                onClick = {
                                    menuExpanded = false
                                    val encoded = if (optionSpec.type == "Variables") {
                                        OptionValue.ListVal(listOf(OptionValue.StringVal(col.name)))
                                    } else {
                                        OptionValue.StringVal(col.name)
                                    }
                                    onChange(encoded)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiVariableSlotControl(
    optionSpec: AnalysisOptionSpec,
    node: UiNodeSpec,
    currentValue: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val selectedVars = remember(currentValue) {
        AnalysisOptionSynchronizer.extractStringList(currentValue)
    }
    val eligible = remember(datasetColumns, optionSpec, node) {
        VariableFilterHelper.eligibleColumns(datasetColumns, optionSpec, node)
    }
    val unassigned = remember(eligible, selectedVars) {
        eligible.filter { it.name !in selectedVars }
    }
    val slotTitle = node.label.ifBlank { optionSpec.title.ifBlank { optionSpec.name } }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$slotTitle (${selectedVars.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                if (selectedVars.isNotEmpty()) {
                    TextButton(
                        onClick = { onChange(OptionValue.ListVal(emptyList())) },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("Clear All", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (selectedVars.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (varName in selectedVars) {
                        InputChip(
                            selected = true,
                            onClick = {
                                val next = selectedVars.filter { it != varName }
                                onChange(OptionValue.ListVal(next.map { OptionValue.StringVal(it) }))
                            },
                            enabled = enabled,
                            label = { Text("$varName ×") },
                        )
                    }
                }
            }

            if (unassigned.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (col in unassigned) {
                        OutlinedButton(
                            onClick = {
                                val next = selectedVars + col.name
                                onChange(OptionValue.ListVal(next.map { OptionValue.StringVal(it) }))
                            },
                            enabled = enabled,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("+ ${col.name}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairsAssignmentControl(
    optionSpec: AnalysisOptionSpec,
    node: UiNodeSpec,
    currentValue: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    allOptions: Map<String, OptionValue>,
    spec: AnalysisSpec,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val pairs = remember(currentValue) {
        (currentValue as? OptionValue.ListVal)?.items?.mapNotNull {
            AnalysisOptionSynchronizer.extractPairStrings(it)
        }.orEmpty()
    }
    val candidates = remember(datasetColumns, allOptions, spec.name) {
        if (spec.name == "cfa") {
            val factorItems = (allOptions["factors"] as? OptionValue.ListVal)?.items.orEmpty()
            factorItems.flatMap { item ->
                AnalysisOptionSynchronizer.extractStringList((item as? OptionValue.MapVal)?.entries?.get("vars"))
            }.distinct()
        } else {
            VariableFilterHelper.eligibleColumns(datasetColumns, optionSpec, node).map { it.name }
        }
    }
    var firstVar by remember(candidates) { mutableStateOf(candidates.firstOrNull().orEmpty()) }
    var secondVar by remember(candidates) { mutableStateOf(candidates.getOrNull(1) ?: candidates.firstOrNull().orEmpty()) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = node.label.ifBlank { optionSpec.title.ifBlank { "Variable Pairs" } },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            for ((idx, p) in pairs.withIndex()) {
                InputChip(
                    selected = true,
                    onClick = {
                        val updated = pairs.toMutableList().also { it.removeAt(idx) }
                        onChange(
                            OptionValue.ListVal(
                                updated.map { (a, b) ->
                                    OptionValue.MapVal(linkedMapOf("i1" to OptionValue.StringVal(a), "i2" to OptionValue.StringVal(b)))
                                },
                            ),
                        )
                    },
                    enabled = enabled,
                    label = { Text("${p.first} ↔ ${p.second} ×") },
                )
            }
            if (candidates.size >= 2) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SimpleStringDropdown(
                        label = "Var 1",
                        selected = firstVar,
                        choices = candidates,
                        enabled = enabled,
                        onSelect = { firstVar = it },
                    )
                    SimpleStringDropdown(
                        label = "Var 2",
                        selected = secondVar,
                        choices = candidates,
                        enabled = enabled,
                        onSelect = { secondVar = it },
                    )
                    OutlinedButton(
                        onClick = {
                            if (firstVar.isNotBlank() && secondVar.isNotBlank()) {
                                val updated = pairs + (firstVar to secondVar)
                                onChange(
                                    OptionValue.ListVal(
                                        updated.map { (a, b) ->
                                            OptionValue.MapVal(
                                                linkedMapOf("i1" to OptionValue.StringVal(a), "i2" to OptionValue.StringVal(b)),
                                            )
                                        },
                                    ),
                                )
                            }
                        },
                        enabled = enabled,
                    ) {
                        Text("+ Pair")
                    }
                }
            }
        }
    }
}

@Composable
private fun RmAnovaFactorsControl(
    label: String,
    currentValue: OptionValue?,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val factors = remember(currentValue) {
        AnalysisOptionSynchronizer.extractRmFactors(currentValue)
            .ifEmpty { listOf("RM Factor 1" to listOf("Level 1", "Level 2")) }
    }

    fun emitFactors(updated: List<Pair<String, List<String>>>) {
        onChange(
            OptionValue.ListVal(
                updated.map { (fLabel, fLevels) ->
                    OptionValue.MapVal(
                        linkedMapOf(
                            "label" to OptionValue.StringVal(fLabel),
                            "levels" to OptionValue.ListVal(fLevels.map { OptionValue.StringVal(it) }),
                        ),
                    )
                },
            ),
        )
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                OutlinedButton(
                    onClick = {
                        val nextNum = factors.size + 1
                        emitFactors(factors + ("RM Factor $nextNum" to listOf("Level 1", "Level 2")))
                    },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("+ RM Factor", style = MaterialTheme.typography.labelSmall)
                }
            }

            factors.forEachIndexed { fIdx, (factorLabel, levels) ->
                var draftLabel by remember(fIdx, factorLabel) { mutableStateOf(factorLabel) }
                var newLevelText by remember(fIdx) { mutableStateOf("") }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.extraSmall)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = draftLabel,
                            onValueChange = { draftLabel = it },
                            label = { Text("Factor ${fIdx + 1} Name") },
                            singleLine = true,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val next = factors.toMutableList()
                                next[fIdx] = draftLabel.trim().ifEmpty { "RM Factor ${fIdx + 1}" } to levels
                                emitFactors(next)
                            },
                            enabled = enabled && draftLabel.trim() != factorLabel,
                        ) {
                            Text("Rename")
                        }
                        if (factors.size > 1) {
                            TextButton(
                                onClick = {
                                    emitFactors(factors.toMutableList().also { it.removeAt(fIdx) })
                                },
                                enabled = enabled,
                            ) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        levels.forEachIndexed { lIdx, lvl ->
                            InputChip(
                                selected = true,
                                onClick = {
                                    if (levels.size > 2) {
                                        val next = factors.toMutableList()
                                        next[fIdx] = factorLabel to levels.toMutableList().also { it.removeAt(lIdx) }
                                        emitFactors(next)
                                    }
                                },
                                enabled = enabled && levels.size > 2,
                                label = { Text(if (levels.size > 2) "$lvl ×" else lvl) },
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newLevelText,
                            onValueChange = { newLevelText = it },
                            label = { Text("Add Level") },
                            singleLine = true,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                val clean = newLevelText.trim()
                                if (clean.isNotEmpty() && clean !in levels) {
                                    val next = factors.toMutableList()
                                    next[fIdx] = factorLabel to (levels + clean)
                                    emitFactors(next)
                                    newLevelText = ""
                                }
                            },
                            enabled = enabled,
                        ) {
                            Text("+ Level")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RmCellsAssignmentControl(
    currentRmCells: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val cells = remember(currentRmCells) {
        (currentRmCells as? OptionValue.ListVal)?.items.orEmpty()
    }
    val numericCols = remember(datasetColumns) {
        datasetColumns.filter { !it.hidden && it.columnType.name != "FILTER" }.map { it.name }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Repeated Measures Cells (${cells.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            cells.forEachIndexed { idx, item ->
                val entries = (item as? OptionValue.MapVal)?.entries.orEmpty()
                val cellLevels = AnalysisOptionSynchronizer.extractStringList(entries["cell"]).joinToString(", ")
                val currentMeasure = (entries["measure"] as? OptionValue.StringVal)?.value
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = cellLevels.ifEmpty { "Cell ${idx + 1}" },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    SimpleStringDropdown(
                        label = "Measure",
                        selected = currentMeasure ?: "(Select)",
                        choices = listOf("(Unassigned)") + numericCols,
                        enabled = enabled,
                        onSelect = { chosen ->
                            val nextMeasure: OptionValue = if (chosen == "(Unassigned)") {
                                OptionValue.NullVal
                            } else {
                                OptionValue.StringVal(chosen)
                            }
                            val updatedCells = cells.toMutableList()
                            updatedCells[idx] = OptionValue.MapVal(
                                linkedMapOf(
                                    "measure" to nextMeasure,
                                    "cell" to (entries["cell"] ?: OptionValue.ListVal(emptyList())),
                                ),
                            )
                            onChange(OptionValue.ListVal(updatedCells))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CfaFactorsControl(
    optionSpec: AnalysisOptionSpec?,
    currentFactors: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val factorItems = remember(currentFactors) {
        (currentFactors as? OptionValue.ListVal)?.items.orEmpty()
    }
    val eligibleCols = remember(datasetColumns, optionSpec) {
        VariableFilterHelper.eligibleColumns(datasetColumns, optionSpec).map { it.name }
    }

    fun emitFactors(items: List<OptionValue>) {
        onChange(OptionValue.ListVal(items))
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Latent Factors (${factorItems.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                OutlinedButton(
                    onClick = {
                        val nextIdx = factorItems.size + 1
                        val added = OptionValue.MapVal(
                            linkedMapOf(
                                "label" to OptionValue.StringVal("Factor $nextIdx"),
                                "vars" to OptionValue.ListVal(emptyList()),
                            ),
                        )
                        emitFactors(factorItems + added)
                    },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("+ Add Factor", style = MaterialTheme.typography.labelSmall)
                }
            }

            factorItems.forEachIndexed { idx, item ->
                val entries = (item as? OptionValue.MapVal)?.entries.orEmpty()
                val label = (entries["label"] as? OptionValue.StringVal)?.value ?: "Factor ${idx + 1}"
                val vars = AnalysisOptionSynchronizer.extractStringList(entries["vars"])
                var draftLabel by remember(idx, label) { mutableStateOf(label) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.extraSmall)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = draftLabel,
                            onValueChange = { draftLabel = it },
                            label = { Text("Factor Name") },
                            singleLine = true,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        )
                        if (draftLabel.trim() != label) {
                            FilledTonalButton(
                                onClick = {
                                    val next = factorItems.toMutableList()
                                    next[idx] = OptionValue.MapVal(
                                        linkedMapOf(
                                            "label" to OptionValue.StringVal(draftLabel.trim().ifEmpty { "Factor ${idx + 1}" }),
                                            "vars" to OptionValue.ListVal(vars.map { OptionValue.StringVal(it) }),
                                        ),
                                    )
                                    emitFactors(next)
                                },
                                enabled = enabled,
                            ) {
                                Text("Rename")
                            }
                        }
                        if (factorItems.size > 1) {
                            TextButton(
                                onClick = { emitFactors(factorItems.toMutableList().also { it.removeAt(idx) }) },
                                enabled = enabled,
                            ) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (vars.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (v in vars) {
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        val nextVars = vars.filter { it != v }
                                        val next = factorItems.toMutableList()
                                        next[idx] = OptionValue.MapVal(
                                            linkedMapOf(
                                                "label" to OptionValue.StringVal(label),
                                                "vars" to OptionValue.ListVal(nextVars.map { OptionValue.StringVal(it) }),
                                            ),
                                        )
                                        emitFactors(next)
                                    },
                                    enabled = enabled,
                                    label = { Text("$v ×") },
                                )
                            }
                        }
                    }

                    val unassigned = eligibleCols.filter { it !in vars }
                    if (unassigned.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (colName in unassigned) {
                                OutlinedButton(
                                    onClick = {
                                        val nextVars = vars + colName
                                        val next = factorItems.toMutableList()
                                        next[idx] = OptionValue.MapVal(
                                            linkedMapOf(
                                                "label" to OptionValue.StringVal(label),
                                                "vars" to OptionValue.ListVal(nextVars.map { OptionValue.StringVal(it) }),
                                            ),
                                        )
                                        emitFactors(next)
                                    },
                                    enabled = enabled,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text("+ $colName", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RegressionBlocksControl(
    currentBlocks: OptionValue?,
    availablePredictors: List<String>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val blocks = remember(currentBlocks) {
        val outer = (currentBlocks as? OptionValue.ListVal)?.items.orEmpty()
        if (outer.isEmpty()) {
            listOf(emptyList())
        } else {
            outer.map { AnalysisOptionSynchronizer.extractTermList(it) }
        }
    }

    fun emitBlocks(updated: List<List<List<String>>>) {
        onChange(
            OptionValue.ListVal(
                updated.map { b -> AnalysisOptionSynchronizer.encodeTermList(b) },
            ),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Model Blocks (${blocks.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            OutlinedButton(
                onClick = { emitBlocks(blocks + listOf(emptyList())) },
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text("+ Add Block", style = MaterialTheme.typography.labelSmall)
            }
        }

        blocks.forEachIndexed { bIdx, blockTerms ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Block ${bIdx + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        if (blocks.size > 1) {
                            TextButton(
                                onClick = { emitBlocks(blocks.toMutableList().also { it.removeAt(bIdx) }) },
                                enabled = enabled,
                            ) {
                                Text("Remove Block", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        blockTerms.forEachIndexed { tIdx, term ->
                            InputChip(
                                selected = true,
                                onClick = {
                                    val next = blocks.map { it.toMutableList() }.toMutableList()
                                    next[bIdx].removeAt(tIdx)
                                    emitBlocks(next)
                                },
                                enabled = enabled,
                                label = { Text("${term.joinToString(" ✻ ")} ×") },
                            )
                        }
                    }

                    val unused = availablePredictors.filter { p -> blockTerms.none { it == listOf(p) } }
                    if (unused.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (pred in unused) {
                                OutlinedButton(
                                    onClick = {
                                        val next = blocks.map { it.toMutableList() }.toMutableList()
                                        next[bIdx].add(listOf(pred))
                                        emitBlocks(next)
                                    },
                                    enabled = enabled,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("+ $pred", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelTermsControl(
    optionSpec: AnalysisOptionSpec,
    currentTerms: OptionValue?,
    candidateVariables: List<String>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val terms = remember(currentTerms) {
        AnalysisOptionSynchronizer.extractTermList(currentTerms)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "${optionSpec.title.ifBlank { optionSpec.name }} (${terms.size})",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (terms.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                terms.forEachIndexed { idx, term ->
                    InputChip(
                        selected = true,
                        onClick = {
                            val next = terms.toMutableList().also { it.removeAt(idx) }
                            onChange(AnalysisOptionSynchronizer.encodeTermList(next))
                        },
                        enabled = enabled,
                        label = { Text("${term.joinToString(" ✻ ")} ×") },
                    )
                }
            }
        }
        val availableTerms = remember(candidateVariables, terms) {
            AnalysisOptionSynchronizer.fullFactorialCombinations(candidateVariables)
                .filter { cand -> cand !in terms }
        }
        if (availableTerms.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (cand in availableTerms) {
                    OutlinedButton(
                        onClick = {
                            onChange(AnalysisOptionSynchronizer.encodeTermList(terms + listOf(cand)))
                        },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text("+ ${cand.joinToString(" ✻ ")}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnarMapListControl(
    optionSpec: AnalysisOptionSpec,
    node: UiNodeSpec,
    currentValue: OptionValue?,
    datasetColumns: List<GridColumnMeta>,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val rows = remember(currentValue) {
        (currentValue as? OptionValue.ListVal)?.items?.mapNotNull { it as? OptionValue.MapVal }.orEmpty()
    }
    if (rows.isEmpty()) {
        Text(
            text = "Assign factor variables first to configure ${optionSpec.title.ifBlank { optionSpec.name }}.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val subOptChoices = remember(optionSpec) {
        optionSpec.subOptions.associate { it.name to it.choices }
    }
    val colsByName = remember(datasetColumns) { datasetColumns.associateBy { it.name } }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { rIdx, rowMap ->
            val varName = (rowMap.entries["var"] as? OptionValue.StringVal)?.value.orEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(varName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                for (colDef in node.columns.drop(1)) {
                    val currentCellStr = (rowMap.entries[colDef.name] as? OptionValue.StringVal)?.value.orEmpty()
                    val choices: List<Pair<String, String>> = when (colDef.template?.type) {
                        "LevelSelector" -> {
                            colsByName[varName]?.orderedLevels?.map { it.label to it.label }.orEmpty()
                        }
                        else -> {
                            val explicit = subOptChoices[colDef.name].orEmpty()
                            if (explicit.isNotEmpty()) {
                                explicit.map { it.name to it.title }
                            } else {
                                listOf(
                                    "none" to "none",
                                    "deviation" to "deviation",
                                    "simple" to "simple",
                                    "difference" to "difference",
                                    "helmert" to "helmert",
                                    "repeated" to "repeated",
                                    "polynomial" to "polynomial",
                                )
                            }
                        }
                    }
                    if (choices.isNotEmpty()) {
                        val displaySelected = choices.firstOrNull { it.first == currentCellStr }?.second ?: currentCellStr
                        SimplePairDropdown(
                            selectedLabel = displaySelected.ifEmpty { choices.first().second },
                            choices = choices,
                            enabled = enabled,
                            onSelect = { chosenKey ->
                                val nextRows = rows.toMutableList()
                                val updatedMap = LinkedHashMap(rowMap.entries)
                                updatedMap[colDef.name] = OptionValue.StringVal(chosenKey)
                                nextRows[rIdx] = OptionValue.MapVal(updatedMap)
                                onChange(OptionValue.ListVal(nextRows))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckBoxOptionControl(
    node: UiNodeSpec,
    optionsByName: Map<String, AnalysisOptionSpec>,
    currentOptions: Map<String, OptionValue>,
    enabled: Boolean,
    onOptionChange: (String, OptionValue) -> Unit,
) {
    if (node.optionName.isNotBlank() && node.optionPart.isNotBlank()) {
        // NMXList item checkbox
        val optSpec = optionsByName[node.optionName]
        val activeItems = AnalysisOptionSynchronizer.extractStringList(currentOptions[node.optionName])
        val checked = node.optionPart in activeItems
        val label = node.label.ifBlank {
            optSpec?.choices?.firstOrNull { it.name == node.optionPart }?.title ?: node.optionPart
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) {
                    val next = if (checked) activeItems - node.optionPart else activeItems + node.optionPart
                    onOptionChange(node.optionName, OptionValue.ListVal(next.map { OptionValue.StringVal(it) }))
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { isNowChecked ->
                    val next = if (isNowChecked) {
                        (activeItems + node.optionPart).distinct()
                    } else {
                        activeItems - node.optionPart
                    }
                    onOptionChange(node.optionName, OptionValue.ListVal(next.map { OptionValue.StringVal(it) }))
                },
                enabled = enabled,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        val optSpec = optionsByName[node.name]
        val checked = (currentOptions[node.name] as? OptionValue.BoolVal)?.value ?: false
        val label = node.label.ifBlank { optSpec?.title?.ifBlank { node.name } ?: node.name }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) {
                    onOptionChange(node.name, OptionValue.BoolVal(!checked))
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onOptionChange(node.name, OptionValue.BoolVal(it)) },
                enabled = enabled,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ComboBoxOptionControl(
    node: UiNodeSpec,
    optionSpec: AnalysisOptionSpec,
    currentValue: OptionValue?,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val selectedKey = (currentValue as? OptionValue.StringVal)?.value.orEmpty()
    val choices = optionSpec.choices.map { it.name to it.title }
    val selectedLabel = choices.firstOrNull { it.first == selectedKey }?.second ?: selectedKey
    val title = node.label.ifBlank { optionSpec.title.ifBlank { optionSpec.name } }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (title.isNotBlank()) {
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        if (choices.isNotEmpty()) {
            SimplePairDropdown(
                selectedLabel = selectedLabel,
                choices = choices,
                enabled = enabled,
                onSelect = { onChange(OptionValue.StringVal(it)) },
            )
        }
    }
}

@Composable
private fun TextBoxOptionControl(
    node: UiNodeSpec,
    optionSpec: AnalysisOptionSpec,
    currentValue: OptionValue?,
    enabled: Boolean,
    onChange: (OptionValue) -> Unit,
) {
    val formattedVal = when (currentValue) {
        is OptionValue.IntVal -> currentValue.value.toString()
        is OptionValue.DoubleVal -> {
            val d = currentValue.value
            if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
        }
        is OptionValue.StringVal -> currentValue.value
        else -> ""
    }
    var draft by remember(optionSpec.name, formattedVal) { mutableStateOf(formattedVal) }
    var localErr by remember(optionSpec.name) { mutableStateOf<String?>(null) }

    fun commitText() {
        when (optionSpec.type) {
            "Integer" -> {
                val parsed = draft.trim().toIntOrNull()
                if (parsed == null) {
                    localErr = "Enter an integer"
                    return
                }
                val minI = optionSpec.min?.toInt()
                val maxI = optionSpec.max?.toInt()
                if ((minI != null && parsed < minI) || (maxI != null && parsed > maxI)) {
                    localErr = "Range: ${minI ?: "-∞"}..${maxI ?: "∞"}"
                    return
                }
                localErr = null
                onChange(OptionValue.IntVal(parsed))
            }
            "Number" -> {
                val parsed = parseFiniteDoubleOrNull(draft.trim())
                if (parsed == null) {
                    localErr = "Enter a number"
                    return
                }
                val minD = optionSpec.min
                val maxD = optionSpec.max
                if ((minD != null && parsed < minD) ||
                    (maxD != null && parsed > maxD)
                ) {
                    localErr = "Range: ${minD ?: "-∞"}..${maxD ?: "∞"}"
                    return
                }
                localErr = null
                onChange(OptionValue.DoubleVal(parsed))
            }
            else -> {
                localErr = null
                onChange(OptionValue.StringVal(draft))
            }
        }
    }

    val fieldLabel = buildString {
        append(node.label.ifBlank { optionSpec.title.ifBlank { optionSpec.name } })
        if (node.suffix.isNotBlank()) append(" (${node.suffix})")
    }

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    localErr = null
                },
                label = { Text(fieldLabel) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commitText() }),
                modifier = Modifier.weight(1f),
            )
            if (draft != formattedVal) {
                TextButton(
                    onClick = { commitText() },
                    enabled = enabled,
                ) {
                    Text("Set")
                }
            }
        }
        if (localErr != null) {
            Text(localErr!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SimpleStringDropdown(
    label: String,
    selected: String,
    choices: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text("$label: $selected ▾", style = MaterialTheme.typography.labelSmall)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (choice in choices) {
                DropdownMenuItem(
                    text = { Text(choice) },
                    onClick = {
                        expanded = false
                        onSelect(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun SimplePairDropdown(
    selectedLabel: String,
    choices: List<Pair<String, String>>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text("$selectedLabel ▾", style = MaterialTheme.typography.labelSmall)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for ((key, lbl) in choices) {
                DropdownMenuItem(
                    text = { Text(lbl) },
                    onClick = {
                        expanded = false
                        onSelect(key)
                    },
                )
            }
        }
    }
}

private fun candidateVariablesForTerms(
    spec: AnalysisSpec,
    optionName: String,
    currentOptions: Map<String, OptionValue>,
): List<String> {
    return when {
        spec.name == "anovaRM" && optionName == "rmTerms" ->
            AnalysisOptionSynchronizer.extractRmFactors(currentOptions["rm"]).map { it.first }
        spec.name == "anovaRM" && optionName == "bsTerms" ->
            AnalysisOptionSynchronizer.extractStringList(currentOptions["bs"]) +
                AnalysisOptionSynchronizer.extractStringList(currentOptions["cov"])
        spec.name == "anovaRM" && optionName == "postHoc" ->
            AnalysisOptionSynchronizer.extractRmFactors(currentOptions["rm"]).map { it.first } +
                AnalysisOptionSynchronizer.extractStringList(currentOptions["bs"])
        else ->
            AnalysisOptionSynchronizer.extractStringList(currentOptions["factors"]) +
                AnalysisOptionSynchronizer.extractStringList(currentOptions["covs"])
    }.distinct()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnalysisCatalogPickerSheet(
    externalAnalyses: List<ExternalModuleAnalysisSummary>,
    onSelectAnalysis: (AnalysisSpec) -> Unit,
    onSelectExternalModule: (ExternalModuleAnalysisSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val grouped = remember {
        JamoviGeneratedCatalog.allAnalyses
            .filter { !(it.ns == "jmv" && (it.name == "empty" || it.name == "weights")) }
            .groupBy { spec ->
                when {
                    spec.ns == "scatr" -> "Plots (scatr)"
                    spec.menuGroup.isNotBlank() -> spec.menuGroup
                    else -> "Other"
                }
            }
    }
    val groupNames = remember(grouped, externalAnalyses) {
        val base = grouped.keys.toList()
        if (externalAnalyses.isNotEmpty()) base + "External (.jmo)" else base
    }
    var activeGroup by remember { mutableStateOf(groupNames.firstOrNull().orEmpty()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Add Statistical Analysis or Plot",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (grp in groupNames) {
                    FilterChip(
                        selected = activeGroup == grp,
                        onClick = { activeGroup = grp },
                        label = { Text(grp) },
                    )
                }
            }
            HorizontalDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (activeGroup == "External (.jmo)") {
                    for (ext in externalAnalyses) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectExternalModule(ext) },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ext.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${ext.ns}::${ext.name} • Custom-JS module fallback",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                Text("Fallback Guard", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else {
                    for (spec in grouped[activeGroup].orEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectAnalysis(spec) },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = spec.menuTitle.ifBlank { spec.title },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (spec.menuSubgroup.isNotBlank()) {
                                    Text(
                                        text = spec.menuSubgroup,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
