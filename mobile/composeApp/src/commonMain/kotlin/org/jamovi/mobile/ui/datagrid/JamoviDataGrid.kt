package org.jamovi.mobile.ui.datagrid

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jamovi.coms.ColumnType
import jamovi.coms.DataSetSchema
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jamovi.mobile.shared.datagrid.DataGridSnapshotState
import org.jamovi.mobile.shared.datagrid.DataSetGridStore
import org.jamovi.mobile.shared.datagrid.GridColumnMeta
import org.jamovi.mobile.shared.datagrid.GridSelectionRange
import org.jamovi.mobile.shared.datagrid.GridViewport
import org.jamovi.mobile.shared.datagrid.computeVisibleColumnWindow
import org.jamovi.mobile.ui.variables.DerivedEditorTab
import org.jamovi.mobile.ui.variables.DerivedVariableEditorsSheet
import org.jamovi.mobile.ui.variables.VariableEditorSheet
import kotlin.math.max
import kotlin.math.min

private val ROW_HEADER_WIDTH = 58.dp
private val HEADER_HEIGHT = 46.dp
private val ROW_HEIGHT = 36.dp

private data class DerivedEditorLaunch(
    val tab: DerivedEditorTab,
    val columnId: Int? = null,
)

/**
 * 2D virtualized tablet spreadsheet grid (`JM-301`..`JM-304`) synced with `DataSetGridStore`.
 *
 * Supports touch & S-Pen cell focus, multi-cell range selection, inline value & level editing,
 * clipboard TSV Copy/Paste, server-synced `UNDO` / `REDO`, variable/measure-type drawer editing,
 * and Computed (`fx`), Recoded (`Transform`), & Filter formula editors.
 */
@Composable
fun JamoviDataGrid(
    state: DataGridSnapshotState,
    gridStore: DataSetGridStore,
    modifier: Modifier = Modifier,
    onCellSelected: (displayRow: Int, displayCol: Int) -> Unit = { _, _ -> },
) {
    val coroutineScope = rememberCoroutineScope()
    var derivedEditorLaunch by remember(state.instanceId) { mutableStateOf<DerivedEditorLaunch?>(null) }
    var derivedFormulaError by remember(state.instanceId) { mutableStateOf<String?>(null) }

    val columns = state.visibleColumns
    if (state.totalRows <= 0 || columns.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (state.instanceId.isBlank()) {
                        "Open a .csv, .sav, or .omv file to view the spreadsheet."
                    } else {
                        "No visible variables or rows in active filter (${state.rowCountExFiltered}/${state.rawRowCount})."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.instanceId.isNotBlank() && state.filterColumns.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = {
                            derivedFormulaError = null
                            derivedEditorLaunch = DerivedEditorLaunch(DerivedEditorTab.FILTERS)
                        },
                    ) {
                        Text("Manage Filters (${state.activeFilterCount} active)")
                    }
                }
            }
        }
        val emptyLaunch = derivedEditorLaunch
        if (emptyLaunch != null) {
            DerivedVariableEditorsSheetHost(
                state = state,
                gridStore = gridStore,
                launch = emptyLaunch,
                afterDisplayCol = null,
                formulaError = derivedFormulaError,
                onFormulaError = { derivedFormulaError = it },
                onDismiss = {
                    derivedEditorLaunch = null
                    derivedFormulaError = null
                },
            )
        }
        return
    }

    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val editorFocusRequester = remember { FocusRequester() }
    val gridContainerFocusRequester = remember { FocusRequester() }

    val selection = state.selection
    var rangeSelectMode by remember(state.instanceId) { mutableStateOf(false) }
    var variableEditorColIndex by remember(state.instanceId) { mutableStateOf<Int?>(null) }

    val focusedRow = selection?.focusRow
    val focusedCol = selection?.focusCol
    val focusedColMeta = focusedCol?.let { columns.getOrNull(it) }
    val focusedCellText = remember(focusedRow, focusedCol, state.revision) {
        if (focusedRow != null && focusedCol != null) {
            val cell = gridStore.cellAt(focusedRow, focusedCol)
            if (cell.isLoaded) cell.value.formatForEdit() else ""
        } else {
            ""
        }
    }
    var draftEditText by remember(state.instanceId, focusedRow, focusedCol, state.revision) {
        mutableStateOf(focusedCellText)
    }

    val colOffsetsDp = remember(columns) {
        val offsets = IntArray(columns.size + 1)
        var acc = 0
        for (i in columns.indices) {
            offsets[i] = acc
            acc += columns[i].widthDp
        }
        offsets[columns.size] = acc
        offsets
    }
    val totalColsWidthDp = colOffsetsDp[columns.size].dp

    val lazyListState = rememberLazyListState()
    val horizontalScrollState = rememberScrollState()
    val density = LocalDensity.current

    fun commitDraft(advanceRow: Boolean = false) {
        val targetSel = selection ?: return
        val valueToCommit = draftEditText
        coroutineScope.launch {
            val result = gridStore.editRange(targetSel, valueToCommit)
            if (result.isSuccess && advanceRow && targetSel.focusRow + 1 < state.totalRows) {
                val nextRow = targetSel.focusRow + 1
                gridStore.selectCellImmediate(nextRow, targetSel.focusCol)
                onCellSelected(nextRow, targetSel.focusCol)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(gridContainerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val modCtrl = event.isCtrlPressed || event.isMetaPressed
                if (modCtrl && event.key == Key.Z && !event.isShiftPressed) {
                    if (state.canUndo && !state.isSyncing) {
                        coroutineScope.launch { gridStore.undo() }
                    }
                    return@onPreviewKeyEvent true
                }
                if ((modCtrl && event.key == Key.Y) || (modCtrl && event.isShiftPressed && event.key == Key.Z)) {
                    if (state.canRedo && !state.isSyncing) {
                        coroutineScope.launch { gridStore.redo() }
                    }
                    return@onPreviewKeyEvent true
                }
                if (modCtrl && event.key == Key.C && selection != null) {
                    coroutineScope.launch {
                        val tsv = gridStore.copySelectionAsTsv(selection)
                        clipboardManager.setText(AnnotatedString(tsv))
                    }
                    return@onPreviewKeyEvent true
                }
                if (modCtrl && event.key == Key.V && selection != null) {
                    val clip = clipboardManager.getText()?.text
                    if (!clip.isNullOrEmpty()) {
                        coroutineScope.launch { gridStore.pasteClipboardText(selection, clip) }
                    }
                    return@onPreviewKeyEvent true
                }
                if (selection != null && (event.key == Key.DirectionUp || event.key == Key.DirectionDown || event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    val dRow = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> 0
                    }
                    val dCol = when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> 0
                    }
                    val targetRow = (selection.focusRow + dRow).coerceIn(0, state.totalRows - 1)
                    val targetCol = (selection.focusCol + dCol).coerceIn(0, columns.lastIndex)
                    if (event.isShiftPressed) {
                        gridStore.extendSelectionTo(targetRow, targetCol)
                    } else {
                        gridStore.selectCellImmediate(targetRow, targetCol)
                    }
                    onCellSelected(targetRow, targetCol)
                    return@onPreviewKeyEvent true
                }
                false
            },
    ) {
        GridMetaStatusBar(state = state)

        GridEditToolbar(
            state = state,
            selection = selection,
            focusedColumn = focusedColMeta,
            draftText = draftEditText,
            onDraftChange = { draftEditText = it },
            rangeSelectMode = rangeSelectMode,
            onToggleRangeMode = { rangeSelectMode = !rangeSelectMode },
            editorFocusRequester = editorFocusRequester,
            onCommitEdit = { commitDraft(advanceRow = false) },
            onQuickSelectLevel = { levelLabel ->
                draftEditText = levelLabel
                val sel = selection ?: return@GridEditToolbar
                coroutineScope.launch {
                    gridStore.editRange(sel, levelLabel)
                }
            },
            onUndo = { coroutineScope.launch { gridStore.undo() } },
            onRedo = { coroutineScope.launch { gridStore.redo() } },
            onClear = {
                val sel = selection ?: return@GridEditToolbar
                coroutineScope.launch { gridStore.clearRange(sel) }
            },
            onCopy = {
                val sel = selection ?: return@GridEditToolbar
                coroutineScope.launch {
                    val tsv = gridStore.copySelectionAsTsv(sel)
                    clipboardManager.setText(AnnotatedString(tsv))
                }
            },
            onPaste = {
                val sel = selection ?: return@GridEditToolbar
                val clip = clipboardManager.getText()?.text ?: return@GridEditToolbar
                coroutineScope.launch { gridStore.pasteClipboardText(sel, clip) }
            },
            onEditVariable = {
                variableEditorColIndex = focusedCol ?: 0
            },
            onOpenComputeRecode = {
                derivedFormulaError = null
                derivedEditorLaunch = when (focusedColMeta?.columnType) {
                    ColumnType.COMPUTED -> DerivedEditorLaunch(DerivedEditorTab.COMPUTED, focusedColMeta.id)
                    ColumnType.RECODED -> DerivedEditorLaunch(DerivedEditorTab.RECODED, focusedColMeta.id)
                    else -> DerivedEditorLaunch(DerivedEditorTab.COMPUTED)
                }
            },
            onOpenFilters = {
                derivedFormulaError = null
                val focusedFilterId = focusedColMeta?.takeIf { it.columnType == ColumnType.FILTER }?.id
                derivedEditorLaunch = DerivedEditorLaunch(DerivedEditorTab.FILTERS, focusedFilterId)
            },
        )

        if (!state.lastError.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = state.lastError!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            val dataViewportWidthDp = (maxWidth - ROW_HEADER_WIDTH).coerceAtLeast(120.dp)
            val dataViewportWidthPx = with(density) { dataViewportWidthDp.toPx() }
            val scrollOffsetPx = horizontalScrollState.value.toFloat()
            val scrollOffsetDp = with(density) { scrollOffsetPx.toDp().value }
            val viewportRightDp = scrollOffsetDp + with(density) { dataViewportWidthPx.toDp().value }

            val visibleColWindow = remember(columns, scrollOffsetDp, viewportRightDp) {
                computeVisibleColumnWindow(
                    colOffsetsDp = colOffsetsDp,
                    visibleLeftDp = scrollOffsetDp,
                    visibleRightDp = viewportRightDp,
                    colCount = columns.size,
                )
            }

            LaunchedEffect(gridStore, state.instanceId, state.totalRows, columns.size, dataViewportWidthPx) {
                snapshotFlow {
                    val visibleRows = lazyListState.layoutInfo.visibleItemsInfo
                    val firstRow = visibleRows.firstOrNull()?.index ?: 0
                    val lastRow = visibleRows.lastOrNull()?.index ?: min(30, state.totalRows - 1)
                    val curLeftDp = with(density) { horizontalScrollState.value.toDp().value }
                    val curRightDp = curLeftDp + with(density) { dataViewportWidthPx.toDp().value }
                    val colsRange = computeVisibleColumnWindow(
                        colOffsetsDp = colOffsetsDp,
                        visibleLeftDp = curLeftDp,
                        visibleRightDp = curRightDp,
                        colCount = columns.size,
                    )
                    GridViewport(
                        firstRow = firstRow,
                        lastRow = max(firstRow, lastRow),
                        firstCol = colsRange.first,
                        lastCol = colsRange.last,
                    )
                }
                    .distinctUntilChanged()
                    .collect { viewport ->
                        gridStore.onViewportChanged(viewport)
                    }
            }

            val leadingSpacerDp: Dp = colOffsetsDp[visibleColWindow.first].dp
            val trailingSpacerDp: Dp = (colOffsetsDp[columns.size] - colOffsetsDp[visibleColWindow.last + 1]).coerceAtLeast(0).dp

            Column(modifier = Modifier.fillMaxSize()) {
                // Sticky top header row (corner gutter + horizontally scrolled visible variable headers)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HEADER_HEIGHT)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        modifier = Modifier
                            .width(ROW_HEADER_WIDTH)
                            .fillMaxHeight()
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            .clickable {
                                gridStore.selectCellImmediate(0, 0)
                                rangeSelectMode = false
                                onCellSelected(0, 0)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "#",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .horizontalScroll(horizontalScrollState),
                    ) {
                        Box(modifier = Modifier.width(totalColsWidthDp).fillMaxHeight()) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                if (leadingSpacerDp > 0.dp) {
                                    Spacer(modifier = Modifier.width(leadingSpacerDp))
                                }
                                for (colIdx in visibleColWindow) {
                                    val col = columns[colIdx]
                                    val isColSelected = selection != null && colIdx in selection.minCol..selection.maxCol
                                    ColumnHeaderCell(
                                        column = col,
                                        isSelected = isColSelected,
                                        onClick = {
                                            gridStore.selectColumn(colIdx)
                                            rangeSelectMode = false
                                            onCellSelected(0, colIdx)
                                        },
                                        onDoubleClick = {
                                            gridStore.selectColumn(colIdx)
                                            rangeSelectMode = false
                                            when (col.columnType) {
                                                ColumnType.COMPUTED -> {
                                                    derivedFormulaError = null
                                                    derivedEditorLaunch = DerivedEditorLaunch(DerivedEditorTab.COMPUTED, col.id)
                                                }
                                                ColumnType.RECODED -> {
                                                    derivedFormulaError = null
                                                    derivedEditorLaunch = DerivedEditorLaunch(DerivedEditorTab.RECODED, col.id)
                                                }
                                                ColumnType.FILTER -> {
                                                    derivedFormulaError = null
                                                    derivedEditorLaunch = DerivedEditorLaunch(DerivedEditorTab.FILTERS, col.id)
                                                }
                                                else -> variableEditorColIndex = colIdx
                                            }
                                            onCellSelected(0, colIdx)
                                        },
                                    )
                                }
                                if (trailingSpacerDp > 0.dp) {
                                    Spacer(modifier = Modifier.width(trailingSpacerDp))
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Vertically virtualized rows synced horizontally with the header scroll state
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    items(
                        count = state.totalRows,
                        key = { it },
                    ) { rowIdx ->
                        val revisionTag = state.revision
                        val rowMeta = remember(rowIdx, revisionTag) { gridStore.rowMetaAt(rowIdx) }
                        val hasGap = remember(rowIdx, revisionTag) { gridStore.hasFilterGapBefore(rowIdx) }
                        val isRowInSelection = selection != null && rowIdx in selection.minRow..selection.maxRow

                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (hasGap) {
                                HorizontalDivider(
                                    thickness = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(ROW_HEIGHT)
                                    .alpha(if (rowMeta.isFilteredOut) 0.45f else 1f),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(ROW_HEADER_WIDTH)
                                        .fillMaxHeight()
                                        .background(
                                            if (isRowInSelection) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                        )
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                        .clickable {
                                            gridStore.selectRow(rowIdx)
                                            rangeSelectMode = false
                                            onCellSelected(rowIdx, 0)
                                        }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        text = (rowMeta.datasetRowNum + 1).toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isRowInSelection) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = if (isRowInSelection) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .horizontalScroll(horizontalScrollState),
                                ) {
                                    Box(modifier = Modifier.width(totalColsWidthDp).fillMaxHeight()) {
                                        Row(modifier = Modifier.fillMaxSize()) {
                                            if (leadingSpacerDp > 0.dp) {
                                                Spacer(modifier = Modifier.width(leadingSpacerDp))
                                            }
                                            for (colIdx in visibleColWindow) {
                                                val col = columns[colIdx]
                                                val cell = gridStore.cellAt(rowIdx, colIdx)
                                                val isFocusedCell = selection?.focusRow == rowIdx && selection.focusCol == colIdx
                                                val isInSelection = selection?.contains(rowIdx, colIdx) == true
                                                DataGridBodyCell(
                                                    cellText = if (cell.isLoaded) cell.value.formatForDisplay() else "",
                                                    isNumeric = cell.value.isNumericAlignment,
                                                    isMissingFlag = cell.isTreatAsMissing,
                                                    isLoaded = cell.isLoaded,
                                                    isFocusedCell = isFocusedCell,
                                                    isInSelection = isInSelection,
                                                    widthDp = col.widthDp.dp,
                                                    onClick = {
                                                        if (rangeSelectMode && selection != null) {
                                                            gridStore.extendSelectionTo(rowIdx, colIdx)
                                                        } else if (isFocusedCell && selection?.isSingleCell == true && !col.isComputedOrFilter) {
                                                            editorFocusRequester.requestFocus()
                                                        } else {
                                                            gridStore.selectCellImmediate(rowIdx, colIdx)
                                                        }
                                                        onCellSelected(rowIdx, colIdx)
                                                    },
                                                    onDoubleClick = {
                                                        gridStore.selectCellImmediate(rowIdx, colIdx)
                                                        rangeSelectMode = false
                                                        onCellSelected(rowIdx, colIdx)
                                                        if (!col.isComputedOrFilter) {
                                                            editorFocusRequester.requestFocus()
                                                        }
                                                    },
                                                    onLongClick = {
                                                        if (selection == null) {
                                                            gridStore.selectCellImmediate(rowIdx, colIdx)
                                                        } else {
                                                            gridStore.extendSelectionTo(rowIdx, colIdx)
                                                        }
                                                        rangeSelectMode = true
                                                        onCellSelected(rowIdx, colIdx)
                                                    },
                                                )
                                            }
                                            if (trailingSpacerDp > 0.dp) {
                                                Spacer(modifier = Modifier.width(trailingSpacerDp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val openVarIdx = variableEditorColIndex
    if (openVarIdx != null && columns.isNotEmpty()) {
        VariableEditorSheet(
            columns = columns,
            initialColumnIndex = openVarIdx,
            isSyncing = state.isSyncing,
            serverError = state.lastError,
            onSelectColumnIndex = { nextIdx ->
                variableEditorColIndex = nextIdx
                gridStore.selectColumn(nextIdx)
            },
            onApplyUpdate = { updateReq ->
                coroutineScope.launch {
                    val result = gridStore.modifyVariable(updateReq)
                    if (result.isSuccess) {
                        variableEditorColIndex = null
                    }
                }
            },
            onInsertVariable = { afterCol ->
                coroutineScope.launch {
                    val result = gridStore.insertDataVariable(afterDisplayCol = afterCol)
                    if (result.isSuccess) {
                        variableEditorColIndex = (afterCol + 1).coerceIn(0, gridStore.state.value.visibleColumns.lastIndex)
                    }
                }
            },
            onDeleteVariable = { colId ->
                coroutineScope.launch {
                    val result = gridStore.deleteVariable(colId)
                    if (result.isSuccess) {
                        val remaining = gridStore.state.value.visibleColumns
                        variableEditorColIndex = if (remaining.isEmpty()) null else openVarIdx.coerceIn(0, remaining.lastIndex)
                    }
                }
            },
            onDismiss = { variableEditorColIndex = null },
        )
    }

    val activeDerivedLaunch = derivedEditorLaunch
    if (activeDerivedLaunch != null) {
        DerivedVariableEditorsSheetHost(
            state = state,
            gridStore = gridStore,
            launch = activeDerivedLaunch,
            afterDisplayCol = focusedCol,
            formulaError = derivedFormulaError,
            onFormulaError = { derivedFormulaError = it },
            onDismiss = {
                derivedEditorLaunch = null
                derivedFormulaError = null
            },
        )
    }
}

@Composable
private fun DerivedVariableEditorsSheetHost(
    state: DataGridSnapshotState,
    gridStore: DataSetGridStore,
    launch: DerivedEditorLaunch,
    afterDisplayCol: Int?,
    formulaError: String?,
    onFormulaError: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    DerivedVariableEditorsSheet(
        state = state,
        initialTab = launch.tab,
        initialColumnId = launch.columnId,
        afterDisplayCol = afterDisplayCol,
        formulaErrorFeedback = formulaError,
        onSubmitComputed = { req ->
            coroutineScope.launch {
                val res = gridStore.upsertComputedVariable(req)
                res.fold(
                    onSuccess = { outcome ->
                        if (outcome.hasFormulaError) {
                            onFormulaError(outcome.formulaError)
                        } else {
                            onFormulaError(null)
                            onDismiss()
                        }
                    },
                    onFailure = { err -> onFormulaError(err.message ?: "Computed variable failed") },
                )
            }
        },
        onSubmitRecoded = { req ->
            coroutineScope.launch {
                val res = gridStore.upsertRecodedVariable(req)
                res.fold(
                    onSuccess = { outcome ->
                        if (outcome.hasFormulaError) {
                            onFormulaError(outcome.formulaError)
                        } else {
                            onFormulaError(null)
                            onDismiss()
                        }
                    },
                    onFailure = { err -> onFormulaError(err.message ?: "Recoded variable failed") },
                )
            }
        },
        onSubmitFilter = { req ->
            coroutineScope.launch {
                val res = gridStore.upsertFilterRule(req)
                res.fold(
                    onSuccess = { outcome ->
                        if (outcome.hasFormulaError) {
                            onFormulaError(outcome.formulaError)
                        } else {
                            onFormulaError(null)
                        }
                    },
                    onFailure = { err -> onFormulaError(err.message ?: "Filter update failed") },
                )
            }
        },
        onToggleFilterActive = { filterId, active ->
            coroutineScope.launch {
                gridStore.setFilterActive(filterId, active)
            }
        },
        onToggleFiltersVisible = { visible ->
            coroutineScope.launch {
                gridStore.setFiltersVisible(visible)
            }
        },
        onDeleteColumn = { colId ->
            coroutineScope.launch {
                val res = gridStore.deleteVariable(colId)
                if (res.isSuccess && launch.columnId == colId) {
                    onDismiss()
                }
            }
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun GridEditToolbar(
    state: DataGridSnapshotState,
    selection: GridSelectionRange?,
    focusedColumn: GridColumnMeta?,
    draftText: String,
    onDraftChange: (String) -> Unit,
    rangeSelectMode: Boolean,
    onToggleRangeMode: () -> Unit,
    editorFocusRequester: FocusRequester,
    onCommitEdit: () -> Unit,
    onQuickSelectLevel: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onEditVariable: () -> Unit,
    onOpenComputeRecode: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    val columns = state.visibleColumns
    val selectionLabel = remember(selection, columns) {
        if (selection == null) {
            "—"
        } else {
            val anchorCol = columns.getOrNull(selection.minCol)?.name ?: "C${selection.minCol + 1}"
            val anchorRow = selection.minRow + 1
            if (selection.isSingleCell) {
                "$anchorCol[$anchorRow]"
            } else {
                val endCol = columns.getOrNull(selection.maxCol)?.name ?: "C${selection.maxCol + 1}"
                val endRow = selection.maxRow + 1
                "$anchorCol[$anchorRow]..$endCol[$endRow] (${selection.rowCount}×${selection.colCount})"
            }
        }
    }
    val canEditFocused = selection != null && focusedColumn != null && !focusedColumn.isComputedOrFilter

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onUndo,
                    enabled = state.canUndo && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Undo", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onRedo,
                    enabled = state.canRedo && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Redo", style = MaterialTheme.typography.labelMedium)
                }
                FilterChip(
                    selected = rangeSelectMode,
                    onClick = onToggleRangeMode,
                    label = { Text("Range", style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.height(34.dp),
                )
                OutlinedButton(
                    onClick = onCopy,
                    enabled = selection != null && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onPaste,
                    enabled = selection != null && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Paste", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onClear,
                    enabled = canEditFocused && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Clear", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = onEditVariable,
                    enabled = columns.isNotEmpty() && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Variable", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = onOpenComputeRecode,
                    enabled = columns.isNotEmpty() && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("fx / Recode", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = onOpenFilters,
                    enabled = state.instanceId.isNotBlank() && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    val filterLabel = if (state.activeFilterCount > 0) {
                        "Filters (${state.activeFilterCount})"
                    } else {
                        "Filters"
                    }
                    Text(filterLabel, style = MaterialTheme.typography.labelMedium)
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = selectionLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        maxLines = 1,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draftText,
                    onValueChange = onDraftChange,
                    enabled = canEditFocused && !state.isSyncing,
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = when {
                                focusedColumn == null -> "Tap any cell to edit"
                                focusedColumn.isComputedOrFilter -> "${focusedColumn.name} is read-only (${focusedColumn.columnType.name})"
                                else -> "Value for ${focusedColumn.name}..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCommitEdit() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(editorFocusRequester),
                )
                FilledTonalButton(
                    onClick = onCommitEdit,
                    enabled = canEditFocused && !state.isSyncing,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("Apply", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (selection != null &&
                focusedColumn != null &&
                !focusedColumn.isComputedOrFilter &&
                focusedColumn.levelsByValue.isNotEmpty() &&
                focusedColumn.measureType != DataSetSchema.MeasureType.CONTINUOUS
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Levels:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for (level in focusedColumn.levelsByValue.values.take(12)) {
                        TextButton(
                            onClick = { onQuickSelectLevel(level.label) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text(level.label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridMetaStatusBar(state: DataGridSnapshotState) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.title.ifBlank { "Dataset" }} • ${state.totalRows} rows (${state.rowCountExFiltered}/${state.rawRowCount}) • ${state.visibleColumns.size} vars",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "History ${max(0, state.changesPosition)}/${max(0, state.changesCount - 1)} • Tiles ${state.cachedTileCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.isSyncing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnHeaderCell(
    column: GridColumnMeta,
    isSelected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
) {
    val badge = when {
        column.columnType == ColumnType.FILTER -> "F"
        column.columnType == ColumnType.COMPUTED -> "fx"
        column.columnType == ColumnType.RECODED -> "T"
        column.measureType == DataSetSchema.MeasureType.CONTINUOUS -> "C"
        column.measureType == DataSetSchema.MeasureType.ORDINAL -> "O"
        column.measureType == DataSetSchema.MeasureType.NOMINAL -> "N"
        else -> "-"
    }
    Row(
        modifier = Modifier
            .width(column.widthDp.dp)
            .fillMaxHeight()
            .background(
                when {
                    column.hasFormulaError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                    isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                },
            )
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            .combinedClickable(
                onClick = onClick,
                onDoubleClick = onDoubleClick,
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            color = if (column.hasFormulaError) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            shape = MaterialTheme.shapes.extraSmall,
        ) {
            Text(
                text = if (column.hasFormulaError) "⚠" else badge,
                style = MaterialTheme.typography.labelSmall,
                color = if (column.hasFormulaError) {
                    MaterialTheme.colorScheme.onError
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        Text(
            text = column.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DataGridBodyCell(
    cellText: String,
    isNumeric: Boolean,
    isMissingFlag: Boolean,
    isLoaded: Boolean,
    isFocusedCell: Boolean,
    isInSelection: Boolean,
    widthDp: Dp,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val bgColor = when {
        isFocusedCell -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isInSelection -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        !isLoaded -> MaterialTheme.colorScheme.surfaceContainerLowest
        else -> MaterialTheme.colorScheme.surface
    }
    val borderWidth = when {
        isFocusedCell -> 2.dp
        isInSelection -> 1.dp
        else -> 0.5.dp
    }
    val borderColor = when {
        isFocusedCell -> MaterialTheme.colorScheme.primary
        isInSelection -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = Modifier
            .width(widthDp)
            .fillMaxHeight()
            .background(bgColor)
            .border(borderWidth, borderColor)
            .combinedClickable(
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 8.dp),
        contentAlignment = if (isNumeric) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            text = if (isLoaded) cellText else "…",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = if (isMissingFlag || !isLoaded) FontStyle.Italic else FontStyle.Normal,
            color = if (isMissingFlag || !isLoaded) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            textAlign = if (isNumeric) TextAlign.End else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
