package org.jamovi.mobile.ui.results

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jamovi.coms.AnalysisStatus
import jamovi.coms.ResultsArray
import jamovi.coms.ResultsElement
import jamovi.coms.ResultsNotice
import jamovi.coms.Sort
import org.jamovi.mobile.shared.analysis.ActiveAnalysisItem
import org.jamovi.mobile.shared.analysis.AnalysisWorkspaceSnapshot
import org.jamovi.mobile.shared.results.ApaReferenceRegistry
import org.jamovi.mobile.shared.results.HydratedResultsTable
import org.jamovi.mobile.shared.results.JamoviResultsFormatter
import org.jamovi.mobile.shared.results.PlotAssetFormat
import org.jamovi.mobile.shared.results.PlotAssetState
import org.jamovi.mobile.shared.results.ResultsResourceRepository
import org.jamovi.mobile.shared.results.ResultsTableHydrator
import org.jamovi.mobile.shared.results.SanitizedHtmlBuilder

/**
 * Native Compose Multiplatform `ResultsView` (`JM-403` & `JM-404`) rendering `ResultsElement`
 * Protobuf trees: `ResultsTable`, `ResultsGroup`, `ResultsArray`, `ResultsNotice`, `ResultsText`,
 * `ResultsSyntax`, `ResultsImage`/`ResultsSvg` plots (HTTPS + offline cache + zoom/pan + export),
 * sandboxed `ResultsHtml` fallback, and deduplicated APA `References`.
 */
@Composable
fun JamoviResultsView(
    snapshot: AnalysisWorkspaceSnapshot,
    onToggleSyntaxMode: (Boolean) -> Unit,
    onToggleReferences: (Boolean) -> Unit,
    onSelectAnalysis: (Int) -> Unit,
    modifier: Modifier = Modifier,
    instanceId: String = "",
    resourceRepository: ResultsResourceRepository? = null,
    onExportResource: ((fileName: String, bytes: ByteArray) -> Unit)? = null,
) {
    val referenceLookup = remember(snapshot.analyses) {
        ApaReferenceRegistry.buildForAnalyses(snapshot.analyses)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium),
    ) {
        // Results toolbar (R Syntax mode toggle + APA References toggle)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Results Viewer",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("R Syntax", style = MaterialTheme.typography.labelSmall)
                        Switch(
                            checked = snapshot.syntaxMode,
                            onCheckedChange = onToggleSyntaxMode,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("References", style = MaterialTheme.typography.labelSmall)
                        Switch(
                            checked = snapshot.showReferences,
                            onCheckedChange = onToggleReferences,
                        )
                    }
                }
            }
        }

        HorizontalDivider()

        if (snapshot.analyses.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Statistical output tables, notices, R syntax, and APA citations will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            for (analysis in snapshot.analyses) {
                val isSelected = snapshot.selectedAnalysis?.analysisId == analysis.analysisId
                AnalysisResultBlockCard(
                    analysis = analysis,
                    isSelected = isSelected,
                    syntaxMode = snapshot.syntaxMode,
                    referenceLookup = referenceLookup,
                    instanceId = instanceId,
                    resourceRepository = resourceRepository,
                    onExportResource = onExportResource,
                    onSelect = { onSelectAnalysis(analysis.analysisId) },
                )
            }

            if (snapshot.showReferences && referenceLookup.entries.isNotEmpty()) {
                ApaReferencesCard(entries = referenceLookup.entries)
            }
        }
    }
}

@Composable
private fun AnalysisResultBlockCard(
    analysis: ActiveAnalysisItem,
    isSelected: Boolean,
    syntaxMode: Boolean,
    referenceLookup: ApaReferenceRegistry.ReferenceLookup,
    instanceId: String,
    resourceRepository: ResultsResourceRepository?,
    onExportResource: ((fileName: String, bytes: ByteArray) -> Unit)?,
    onSelect: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium,
            )
            .clickable { onSelect() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = analysis.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                StatusPill(status = analysis.status)
            }

            if (analysis.isRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }

            val topErr = analysis.error?.message?.takeIf { it.isNotBlank() }
            if (topErr != null) {
                NoticeBannerCard(
                    noticeType = ResultsNotice.NoticeType.ERROR,
                    title = "Analysis Error",
                    content = JamoviResultsFormatter.stripRichMarkup(topErr),
                )
            }

            val rootResults = analysis.results
            if (rootResults != null) {
                RenderResultsElementTree(
                    element = rootResults,
                    moduleNs = analysis.ns,
                    headingDepth = 0,
                    isRootElement = true,
                    syntaxMode = syntaxMode,
                    referenceLookup = referenceLookup,
                    instanceId = instanceId,
                    analysisId = analysis.analysisId,
                    resourceRepository = resourceRepository,
                    onExportResource = onExportResource,
                )
            } else if (!analysis.isRunning && topErr == null) {
                Text(
                    text = "Assign variables in the options panel to compute ${analysis.title}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusPill(status: AnalysisStatus) {
    val (bg, fg, label) = when (status) {
        AnalysisStatus.ANALYSIS_COMPLETE -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Complete",
        )
        AnalysisStatus.ANALYSIS_RUNNING, AnalysisStatus.ANALYSIS_RENDERING -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "Computing…",
        )
        AnalysisStatus.ANALYSIS_ERROR -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Error",
        )
        AnalysisStatus.ANALYSIS_INITED, AnalysisStatus.ANALYSIS_NONE -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Ready",
        )
    }
    Surface(color = bg, shape = MaterialTheme.shapes.extraSmall) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun RenderResultsElementTree(
    element: ResultsElement,
    moduleNs: String,
    headingDepth: Int,
    isRootElement: Boolean,
    syntaxMode: Boolean,
    referenceLookup: ApaReferenceRegistry.ReferenceLookup,
    instanceId: String,
    analysisId: Int,
    resourceRepository: ResultsResourceRepository?,
    onExportResource: ((fileName: String, bytes: ByteArray) -> Unit)?,
) {
    if (!isRootElement && !ResultsTableHydrator.isElementVisible(element, syntaxMode)) {
        return
    }

    val elemErr = element.error?.message?.takeIf { it.isNotBlank() && !isRootElement }
    if (elemErr != null) {
        NoticeBannerCard(
            noticeType = ResultsNotice.NoticeType.ERROR,
            title = element.title.ifBlank { element.name },
            content = JamoviResultsFormatter.stripRichMarkup(elemErr),
        )
    }

    val group = element.group
    val arr = element.array
    val notice = element.notice
    val pre = element.preformatted
    val txtRaw = element.text
    val img = element.image
    val svg = element.svg
    val html = element.html

    when {
        element.table != null -> {
            ResultsTableComposable(
                element = element,
                moduleNs = moduleNs,
                referenceLookup = referenceLookup,
            )
        }

        group != null -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val cleanTitle = JamoviResultsFormatter.stripRichMarkup(element.title)
                if (!isRootElement && cleanTitle.isNotEmpty()) {
                    Text(
                        text = cleanTitle,
                        style = if (headingDepth <= 1) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                for (child in group.elements) {
                    RenderResultsElementTree(
                        element = child,
                        moduleNs = moduleNs,
                        headingDepth = headingDepth + 1,
                        isRootElement = false,
                        syntaxMode = syntaxMode,
                        referenceLookup = referenceLookup,
                        instanceId = instanceId,
                        analysisId = analysisId,
                        resourceRepository = resourceRepository,
                        onExportResource = onExportResource,
                    )
                }
            }
        }

        arr != null -> {
            ResultsArrayComposable(
                element = element,
                array = arr,
                moduleNs = moduleNs,
                headingDepth = headingDepth,
                syntaxMode = syntaxMode,
                referenceLookup = referenceLookup,
                instanceId = instanceId,
                analysisId = analysisId,
                resourceRepository = resourceRepository,
                onExportResource = onExportResource,
            )
        }

        notice != null -> {
            NoticeBannerCard(
                noticeType = notice.type,
                title = JamoviResultsFormatter.stripRichMarkup(element.title),
                content = JamoviResultsFormatter.stripRichMarkup(notice.content),
            )
        }

        element.syntax != null || (element.name == "syntax" && pre != null) -> {
            val code = element.syntax ?: pre.orEmpty()
            if (code.isNotBlank()) {
                SyntaxCodeCard(
                    title = element.title.ifBlank { "R Syntax" },
                    code = code,
                    isStale = element.stale,
                )
            }
        }

        pre != null -> {
            if (pre.isNotBlank()) {
                SyntaxCodeCard(
                    title = JamoviResultsFormatter.stripRichMarkup(element.title),
                    code = pre,
                    isStale = element.stale,
                )
            }
        }

        txtRaw != null -> {
            val txt = JamoviResultsFormatter.stripRichMarkup(txtRaw)
            if (txt.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val ttl = JamoviResultsFormatter.stripRichMarkup(element.title)
                    if (ttl.isNotEmpty()) {
                        Text(ttl, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Text(txt, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        img != null -> {
            ResultsPlotCard(
                title = JamoviResultsFormatter.stripRichMarkup(element.title).ifBlank { element.name },
                instanceId = instanceId,
                analysisId = analysisId,
                resourcePath = img.path,
                widthHint = img.width,
                heightHint = img.height,
                inlineSvgContent = "",
                isStale = element.stale,
                resourceRepository = resourceRepository,
                onExportResource = onExportResource,
            )
        }

        svg != null -> {
            ResultsPlotCard(
                title = JamoviResultsFormatter.stripRichMarkup(element.title).ifBlank { element.name },
                instanceId = instanceId,
                analysisId = analysisId,
                resourcePath = svg.path,
                widthHint = 0,
                heightHint = 0,
                inlineSvgContent = svg.content,
                isStale = element.stale,
                resourceRepository = resourceRepository,
                onExportResource = onExportResource,
            )
        }

        html != null -> {
            if (html.content.isNotBlank()) {
                SandboxedHtmlCard(
                    title = JamoviResultsFormatter.stripRichMarkup(element.title),
                    rawHtml = html.content,
                    scriptsDetected = html.scripts.isNotEmpty(),
                )
            }
        }
    }
}

@Composable
private fun ResultsArrayComposable(
    element: ResultsElement,
    array: ResultsArray,
    moduleNs: String,
    headingDepth: Int,
    syntaxMode: Boolean,
    referenceLookup: ApaReferenceRegistry.ReferenceLookup,
    instanceId: String,
    analysisId: Int,
    resourceRepository: ResultsResourceRepository?,
    onExportResource: ((fileName: String, bytes: ByteArray) -> Unit)?,
) {
    val visibleChildren = remember(array.elements, syntaxMode) {
        array.elements.filter { ResultsTableHydrator.isElementVisible(it, syntaxMode) }
    }
    val arrayHeader = array.header_
    if (visibleChildren.isEmpty() && (!array.hasHeader || arrayHeader == null)) return

    val showHeading = element.title.isNotBlank() &&
        (!array.hideHeadingOnlyChild || visibleChildren.size > 1)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showHeading) {
            Text(
                text = JamoviResultsFormatter.stripRichMarkup(element.title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (array.hasHeader && arrayHeader != null && ResultsTableHydrator.isElementVisible(arrayHeader, syntaxMode)) {
            RenderResultsElementTree(
                element = arrayHeader,
                moduleNs = moduleNs,
                headingDepth = headingDepth + 1,
                isRootElement = false,
                syntaxMode = syntaxMode,
                referenceLookup = referenceLookup,
                instanceId = instanceId,
                analysisId = analysisId,
                resourceRepository = resourceRepository,
                onExportResource = onExportResource,
            )
        }

        if (array.layout == ResultsArray.LayoutType.LIST_SELECT && visibleChildren.size > 1) {
            var selectedName by remember(visibleChildren) {
                mutableStateOf(visibleChildren.last().name)
            }
            val activeChild = visibleChildren.firstOrNull { it.name == selectedName } ?: visibleChildren.last()

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (ch in visibleChildren) {
                    val label = JamoviResultsFormatter.stripRichMarkup(ch.title).ifBlank { ch.name }
                    FilterChip(
                        selected = activeChild.name == ch.name,
                        onClick = { selectedName = ch.name },
                        label = { Text(label) },
                    )
                }
            }
            RenderResultsElementTree(
                element = activeChild,
                moduleNs = moduleNs,
                headingDepth = headingDepth + 1,
                isRootElement = false,
                syntaxMode = syntaxMode,
                referenceLookup = referenceLookup,
                instanceId = instanceId,
                analysisId = analysisId,
                resourceRepository = resourceRepository,
                onExportResource = onExportResource,
            )
        } else {
            for (ch in visibleChildren) {
                RenderResultsElementTree(
                    element = ch,
                    moduleNs = moduleNs,
                    headingDepth = headingDepth + 1,
                    isRootElement = false,
                    syntaxMode = syntaxMode,
                    referenceLookup = referenceLookup,
                    instanceId = instanceId,
                    analysisId = analysisId,
                    resourceRepository = resourceRepository,
                    onExportResource = onExportResource,
                )
            }
        }
    }
}

@Composable
private fun ResultsTableComposable(
    element: ResultsElement,
    moduleNs: String,
    referenceLookup: ApaReferenceRegistry.ReferenceLookup,
) {
    val tablePb = element.table ?: return
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var sortOverride by remember(element.name) { mutableStateOf<Sort?>(null) }

    val hydrated = remember(element, moduleNs, referenceLookup, sortOverride) {
        ResultsTableHydrator.hydrateTable(
            element = element,
            table = tablePb,
            moduleNs = moduleNs,
            referenceLookup = referenceLookup,
            sortOverride = sortOverride,
        )
    }

    if (hydrated.headers.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Caption + Copy TSV action
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hydrated.title.isNotEmpty()) {
                Text(
                    text = hydrated.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(formatTableAsTsv(hydrated)))
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(26.dp),
            ) {
                Text("Copy TSV", style = MaterialTheme.typography.labelSmall)
            }
        }

        // Responsive APA table container: expands proportionally on wide screens, scrolls cleanly without clipping on narrow screens
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val rawTotalDp = hydrated.columnWidthsDp.sum().coerceAtLeast(1)
            val cardWidthDpVal = maxWidth.value.toInt().coerceAtLeast(240)
            val resolvedWidths: List<Dp> = remember(hydrated.columnWidthsDp, cardWidthDpVal) {
                if (rawTotalDp < cardWidthDpVal) {
                    val scale = cardWidthDpVal.toFloat() / rawTotalDp.toFloat()
                    hydrated.columnWidthsDp.map { (it * scale).dp }
                } else {
                    hydrated.columnWidthsDp.map { it.dp }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                // Top APA double/thick rule
                HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.onSurface)

                // Super-header row (multi-column spanning headers, e.g. "95% Confidence Interval")
                if (hydrated.superHeaders.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        var colCursor = 0
                        for (sup in hydrated.superHeaders) {
                            val spanWidth = (colCursor until (colCursor + sup.colSpan).coerceAtMost(resolvedWidths.size))
                                .fold(0.dp) { acc, idx -> acc + resolvedWidths[idx] }
                            colCursor += sup.colSpan

                            Column(
                                modifier = Modifier
                                    .width(spanWidth)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = sup.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (sup.title.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }

                // Main column header row
                Row(
                    modifier = Modifier.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    hydrated.headers.forEachIndexed { idx, head ->
                        val activeSort = hydrated.sortSelected
                        val sortSuffix = when {
                            !head.sortable -> ""
                            activeSort?.sortBy == head.name && activeSort.sortDesc -> " ↓"
                            activeSort?.sortBy == head.name && !activeSort.sortDesc -> " ↑"
                            else -> " ⇅"
                        }
                        Box(
                            modifier = Modifier
                                .width(resolvedWidths[idx])
                                .then(
                                    if (head.sortable) {
                                        Modifier.clickable {
                                            val desc = if (activeSort?.sortBy == head.name) !activeSort.sortDesc else false
                                            sortOverride = Sort(sortBy = head.name, sortDesc = desc)
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = if (head.isNumeric) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            Text(
                                text = head.title + sortSuffix,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = if (head.isNumeric) TextAlign.End else TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Header bottom rule
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                // Body rows
                if (hydrated.rows.isEmpty()) {
                    Box(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "—",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    hydrated.rows.forEachIndexed { rIdx, rowCells ->
                        val hasGroupStart = rIdx > 0 && rowCells.firstOrNull()?.beginGroup == true
                        if (hasGroupStart) {
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        Row(
                            modifier = Modifier.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            rowCells.forEachIndexed { cIdx, cell ->
                                val colWidth = resolvedWidths.getOrElse(cIdx) { 96.dp }
                                val leftPad = if (cell.isIndented) 20.dp else 8.dp
                                Box(
                                    modifier = Modifier
                                        .width(colWidth)
                                        .padding(start = leftPad, end = 8.dp, top = 2.dp, bottom = 2.dp),
                                    contentAlignment = if (cell.isNumeric && !cell.isRowHeader) {
                                        Alignment.CenterEnd
                                    } else {
                                        Alignment.CenterStart
                                    },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = cell.text.ifEmpty { "\u00A0" },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = if (cell.isNumeric && !cell.isRowHeader) {
                                                FontFamily.Monospace
                                            } else {
                                                FontFamily.Default
                                            },
                                            fontWeight = if (cell.isRowHeader) FontWeight.Medium else FontWeight.Normal,
                                            color = if (cell.isNegativeHighlight) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            textAlign = if (cell.isNumeric && !cell.isRowHeader) {
                                                TextAlign.End
                                            } else {
                                                TextAlign.Start
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (cell.superscripts.isNotEmpty()) {
                                            Text(
                                                text = cell.superscripts,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (rowCells.firstOrNull()?.endGroup == true && rIdx < hydrated.rows.lastIndex) {
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }

                // Bottom APA rule
                HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.onSurface)
            }
        }

        // Table Footer: Notes (`Note. ...`), Footnotes (`ᵃ ...`), and Citation numbers (`[1] [3]`)
        for (note in hydrated.notes) {
            Text(
                text = "Note. $note",
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        for (fn in hydrated.footnotes) {
            Text(
                text = "${fn.symbol} ${fn.text}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hydrated.citationNumbers.isNotEmpty()) {
            Text(
                text = hydrated.citationNumbers.joinToString(" ") { "[$it]" },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NoticeBannerCard(
    noticeType: ResultsNotice.NoticeType,
    title: String,
    content: String,
) {
    val (bg, fg, prefix) = when (noticeType) {
        ResultsNotice.NoticeType.ERROR -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Error",
        )
        ResultsNotice.NoticeType.STRONG_WARNING, ResultsNotice.NoticeType.WARNING -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "Warning",
        )
        ResultsNotice.NoticeType.INFO -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Note",
        )
    }
    Surface(
        color = bg,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (title.isNotEmpty()) "$prefix: $title" else prefix,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
            if (content.isNotEmpty()) {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodySmall,
                    color = fg,
                )
            }
        }
    }
}

@Composable
private fun SyntaxCodeCard(
    title: String,
    code: String,
    isStale: Boolean,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append(title.ifBlank { "Syntax" })
                        if (isStale) append(" (updating…)")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(code)) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(26.dp),
                ) {
                    Text("Copy R", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                text = code.trimEnd(),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun ResultsPlotCard(
    title: String,
    instanceId: String,
    analysisId: Int,
    resourcePath: String,
    widthHint: Int,
    heightHint: Int,
    inlineSvgContent: String,
    isStale: Boolean,
    resourceRepository: ResultsResourceRepository?,
    onExportResource: ((fileName: String, bytes: ByteArray) -> Unit)?,
) {
    var loadState by remember(instanceId, analysisId, resourcePath, inlineSvgContent) {
        mutableStateOf<PlotAssetState?>(null)
    }

    LaunchedEffect(instanceId, analysisId, resourcePath, inlineSvgContent, resourceRepository) {
        loadState = if (resourceRepository != null) {
            resourceRepository.loadResource(
                instanceId = instanceId,
                analysisId = analysisId,
                resourcePath = resourcePath,
                inlineSvgContent = inlineSvgContent,
            )
        } else if (inlineSvgContent.isNotBlank()) {
            PlotAssetState.Ready(
                bytes = inlineSvgContent.encodeToByteArray(),
                format = PlotAssetFormat.SVG,
                fromCache = false,
            )
        } else {
            PlotAssetState.Unavailable("Plot renderer not configured for '$resourcePath'.")
        }
    }

    val aspectRatio = remember(widthHint, heightHint) {
        if (widthHint > 0 && heightHint > 0) {
            (widthHint.toFloat() / heightHint.toFloat()).coerceIn(0.4f, 3.0f)
        } else {
            null
        }
    }

    var scale by remember(resourcePath, analysisId) { mutableFloatStateOf(1f) }
    var offset by remember(resourcePath, analysisId) { mutableStateOf(Offset.Zero) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title.ifBlank { "Plot" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = buildString {
                        if (widthHint > 0 && heightHint > 0) append("${widthHint}×${heightHint}")
                        when (val current = loadState) {
                            is PlotAssetState.Ready -> {
                                if (isNotEmpty()) append(" • ")
                                append(current.format.name)
                                append(if (current.fromCache) " (cached)" else " (HTTPS)")
                            }
                            is PlotAssetState.Unavailable -> {
                                if (isNotEmpty()) append(" • ")
                                append("Unavailable")
                            }
                            null -> {
                                if (isNotEmpty()) append(" • ")
                                append("Loading…")
                            }
                        }
                        if (isStale) append(" • Updating…")
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val ready = loadState as? PlotAssetState.Ready
                if (ready != null && onExportResource != null) {
                    OutlinedButton(
                        onClick = {
                            val fileName = ResultsResourceRepository.suggestPlotExportFileName(
                                title = title,
                                resourcePath = resourcePath,
                                format = ready.format,
                            )
                            onExportResource(fileName, ready.bytes)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text(
                            text = "Export ${ready.format.extension.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            when (val current = loadState) {
                null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    }
                }

                is PlotAssetState.Unavailable -> {
                    Text(
                        text = current.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is PlotAssetState.Ready -> {
                    if (current.format == PlotAssetFormat.SVG) {
                        val svgHtml = remember(current.bytes) {
                            SanitizedHtmlBuilder.wrapSandboxedSvgDocument(current.bytes.decodeToString())
                        }
                        PlatformSandboxedHtmlPanel(
                            htmlDocument = svgHtml,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspectRatio ?: 1.33f)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        )
                    } else {
                        // Zoom/pan toolbar for raster PNG/JPEG plots (pinch, double-tap, or button steps)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    val next = (scale - 0.5f).coerceAtLeast(1f)
                                    scale = next
                                    if (next <= 1.01f) offset = Offset.Zero
                                },
                                enabled = scale > 1f,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("−", style = MaterialTheme.typography.labelLarge)
                            }
                            Text(
                                text = "${(scale * 100f).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                            )
                            TextButton(
                                onClick = { scale = (scale + 0.5f).coerceAtMost(5f) },
                                enabled = scale < 5f,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text("+", style = MaterialTheme.typography.labelLarge)
                            }
                            if (scale > 1.01f || offset != Offset.Zero) {
                                TextButton(
                                    onClick = {
                                        scale = 1f
                                        offset = Offset.Zero
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clipToBounds()
                                .background(androidx.compose.ui.graphics.Color.White)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                .pointerInput(resourcePath, analysisId) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                        scale = nextScale
                                        if (nextScale <= 1.01f) {
                                            offset = Offset.Zero
                                        } else {
                                            val maxX = size.width * (nextScale - 1f) / 2f
                                            val maxY = size.height * (nextScale - 1f) / 2f
                                            offset = Offset(
                                                x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                                y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                            )
                                        }
                                    }
                                }
                                .pointerInput(resourcePath, analysisId) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (scale > 1.2f) {
                                                scale = 1f
                                                offset = Offset.Zero
                                            } else {
                                                scale = 2.5f
                                            }
                                        },
                                    )
                                },
                        ) {
                            PlatformRasterImage(
                                bytes = current.bytes,
                                contentDescription = title.ifBlank { "Analysis plot" },
                                aspectRatio = aspectRatio,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer(
                                        scaleX = scale,
                                        scaleY = scale,
                                        translationX = offset.x,
                                        translationY = offset.y,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SandboxedHtmlCard(
    title: String,
    rawHtml: String,
    scriptsDetected: Boolean,
) {
    var plainTextFallback by remember(rawHtml) { mutableStateOf(false) }
    val sandboxedDoc = remember(rawHtml, title) {
        SanitizedHtmlBuilder.wrapSandboxedHtmlDocument(
            rawBodyHtml = rawHtml,
            title = title,
        )
    }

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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (title.isNotEmpty()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(
                            text = if (scriptsDetected) "Sandboxed (JS blocked)" else "Sandboxed HTML",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                TextButton(
                    onClick = { plainTextFallback = !plainTextFallback },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(26.dp),
                ) {
                    Text(
                        text = if (plainTextFallback) "HTML View" else "Plain Text",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            if (plainTextFallback) {
                Text(
                    text = JamoviResultsFormatter.stripRichMarkup(rawHtml),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                PlatformSandboxedHtmlPanel(
                    htmlDocument = sandboxedDoc,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }
    }
}

@Composable
private fun ApaReferencesCard(
    entries: List<org.jamovi.mobile.shared.results.HydratedReferenceEntry>,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "References",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            HorizontalDivider()
            for (entry in entries) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "[${entry.number}]",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = entry.formattedApaText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun formatTableAsTsv(table: HydratedResultsTable): String = buildString {
    if (table.title.isNotEmpty()) {
        appendLine(table.title)
    }
    if (table.superHeaders.isNotEmpty()) {
        val expanded = table.superHeaders.flatMap { sup -> List(sup.colSpan) { sup.title } }
        appendLine(expanded.joinToString("\t"))
    }
    appendLine(table.headers.joinToString("\t") { it.title })
    for (row in table.rows) {
        appendLine(row.joinToString("\t") { it.fullDisplayText })
    }
    for (note in table.notes) {
        appendLine("Note. $note")
    }
    for (fn in table.footnotes) {
        appendLine("${fn.symbol} ${fn.text}")
    }
}.trimEnd()
