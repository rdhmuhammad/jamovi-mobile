package org.jamovi.mobile

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jamovi_mobile.composeapp.generated.resources.Res
import jamovi_mobile.composeapp.generated.resources.app_title
import jamovi_mobile.composeapp.generated.resources.gateway_track_subtitle
import jamovi_mobile.composeapp.generated.resources.wire_contract_ready
import org.jamovi.mobile.shared.currentPlatformName
import org.jamovi.mobile.shared.files.CachedSessionMetadata
import org.jamovi.mobile.ui.analysis.JamoviAnalysisFormPanel
import org.jamovi.mobile.ui.datagrid.JamoviDataGrid
import org.jamovi.mobile.ui.results.JamoviResultsView
import org.jetbrains.compose.resources.stringResource

private val JamoviLightColors = lightColorScheme()
private val JamoviDarkColors = darkColorScheme()

private enum class TabletWorkspacePane(val label: String) {
    DATA_GRID("Data"),
    ANALYSES("Analyses"),
    RESULTS("Results"),
    SPLIT("Split View"),
}

/**
 * Root Compose Multiplatform application shell integrating Phase 2 networking & SAF controls,
 * Phase 3 virtualized tablet spreadsheet & variable/formula editors (`JM-301`..`JM-304`), and
 * Phase 4/5 YAML analysis forms, native `ResultsView`, plot/HTML rendering, `.jmo` guard, and
 * offline `.omv` cache + edit replay (`JM-401`..`JM-405`, `JM-501`).
 */
@Composable
fun JamoviApp(
    controller: JamoviWorkspaceController? = null,
    onPickDocumentClick: () -> Unit = {},
    onExportOmvClick: () -> Unit = {},
    onExportResourceClick: (fileName: String, bytes: ByteArray) -> Unit = { _, _ -> },
) {
    val colorScheme = if (isSystemInDarkTheme()) JamoviDarkColors else JamoviLightColors
    MaterialTheme(colorScheme = colorScheme) {
        Scaffold { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Top),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                var showConnectionDrawer by remember { mutableStateOf(false) }
                var showCachedDialog by remember { mutableStateOf(false) }
                var activePane by remember { mutableStateOf(TabletWorkspacePane.SPLIT) }

                if (controller == null) {
                    Text(
                        text = stringResource(Res.string.app_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = stringResource(Res.string.gateway_track_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(Res.string.wire_contract_ready, currentPlatformName()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    val state by controller.uiState.collectAsState()

                    // Compact tablet header bar + collapsible server credentials card
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(Res.string.app_title),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "• ${state.connectionState.statusText}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Button(
                                        onClick = onPickDocumentClick,
                                        enabled = state.busyMessage == null,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text("Open File")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            controller.refreshCachedSnapshots()
                                            showCachedDialog = true
                                        },
                                        enabled = state.busyMessage == null && (state.cachedSnapshots.isNotEmpty() || state.cachedMetadata != null),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Text("Offline Cache (${state.cachedSnapshots.size})")
                                    }
                                    OutlinedButton(
                                        onClick = { controller.saveWorkspaceProject() },
                                        enabled = state.busyMessage == null && state.activeInstanceId != null && !state.offlineBanner.viewingCachedSnapshot,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Text("Save")
                                    }
                                    OutlinedButton(
                                        onClick = onExportOmvClick,
                                        enabled = state.busyMessage == null && state.activeInstanceId != null && !state.offlineBanner.viewingCachedSnapshot,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Text("Export .omv")
                                    }
                                    TextButton(onClick = { showConnectionDrawer = !showConnectionDrawer }) {
                                        Text(if (showConnectionDrawer) "Hide Server ▴" else "Server ▾")
                                    }
                                }
                            }

                            if (showConnectionDrawer || state.activeInstanceId == null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = state.serverUrl,
                                        onValueChange = { controller.updateServerCredentials(it, state.bearerToken) },
                                        label = { Text("Server HTTPS URL") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = state.bearerToken,
                                        onValueChange = { controller.updateServerCredentials(state.serverUrl, it) },
                                        label = { Text("Bearer JWT") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        onClick = { controller.reconnectNow() },
                                        enabled = state.activeInstanceId != null,
                                    ) {
                                        Text("Reconnect")
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (pane in TabletWorkspacePane.entries) {
                                    val label = when (pane) {
                                        TabletWorkspacePane.ANALYSES ->
                                            "Analyses (${state.analysisState.analyses.size})"
                                        else -> pane.label
                                    }
                                    FilterChip(
                                        selected = activePane == pane,
                                        onClick = { activePane = pane },
                                        label = { Text(label) },
                                    )
                                }
                                val statusMsg = state.busyMessage ?: state.lastActionStatus
                                if (!statusMsg.isNullOrBlank()) {
                                    Text(
                                        text = statusMsg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (state.offlineBanner.shouldShowBanner) {
                        val banner = state.offlineBanner
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val bannerMessage = when {
                                    banner.isReplayingQueue ->
                                        banner.lastSyncMessage ?: "Syncing ${banner.pendingEditCount} queued edits..."
                                    banner.isOffline || banner.viewingCachedSnapshot ->
                                        if (banner.pendingEditCount > 0) {
                                            "Offline: ${banner.pendingEditCount} edit(s) queued / analyses require server connection"
                                        } else {
                                            "Offline: edits queued / analyses require server connection (${banner.cachedSnapshotTitle.ifBlank { "Cached .omv" }})"
                                        }
                                    else -> banner.lastSyncMessage ?: "Sync status updated"
                                }
                                Text(
                                    text = bannerMessage,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = { controller.reconnectNow() },
                                    enabled = !banner.isReplayingQueue,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Sync / Reconnect", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    if (showCachedDialog) {
                        CachedSnapshotsDialog(
                            snapshots = state.cachedSnapshots.ifEmpty {
                                listOfNotNull(state.cachedMetadata)
                            },
                            onSelectSnapshot = { snap ->
                                showCachedDialog = false
                                controller.openOfflineSnapshot(snap.instanceId)
                            },
                            onDismiss = { showCachedDialog = false },
                        )
                    }

                    val gridStore = controller.activeGridStore
                    val analysisStore = controller.activeAnalysisStore
                    if (gridStore != null && analysisStore != null) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            val isWideLandscape = maxWidth >= 880.dp
                            val datasetColumns = state.gridState.dataAndDerivedColumns

                            when (activePane) {
                                TabletWorkspacePane.DATA_GRID -> {
                                    JamoviDataGrid(
                                        state = state.gridState,
                                        gridStore = gridStore,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }

                                TabletWorkspacePane.ANALYSES -> {
                                    if (isWideLandscape) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            JamoviAnalysisFormPanel(
                                                snapshot = state.analysisState,
                                                analysisStore = analysisStore,
                                                datasetColumns = datasetColumns,
                                                serverBaseUrl = state.serverUrl,
                                                modifier = Modifier
                                                    .weight(0.45f)
                                                    .fillMaxHeight(),
                                            )
                                            JamoviResultsView(
                                                snapshot = state.analysisState,
                                                onToggleSyntaxMode = { analysisStore.setSyntaxMode(it) },
                                                onToggleReferences = { analysisStore.setShowReferences(it) },
                                                onSelectAnalysis = { analysisStore.selectAnalysis(it) },
                                                instanceId = state.activeInstanceId.orEmpty(),
                                                resourceRepository = controller.activeResourceRepository,
                                                onExportResource = onExportResourceClick,
                                                modifier = Modifier
                                                    .weight(0.55f)
                                                    .fillMaxHeight(),
                                            )
                                        }
                                    } else {
                                        JamoviAnalysisFormPanel(
                                            snapshot = state.analysisState,
                                            analysisStore = analysisStore,
                                            datasetColumns = datasetColumns,
                                            serverBaseUrl = state.serverUrl,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }

                                TabletWorkspacePane.RESULTS -> {
                                    JamoviResultsView(
                                        snapshot = state.analysisState,
                                        onToggleSyntaxMode = { analysisStore.setSyntaxMode(it) },
                                        onToggleReferences = { analysisStore.setShowReferences(it) },
                                        onSelectAnalysis = { analysisStore.selectAnalysis(it) },
                                        instanceId = state.activeInstanceId.orEmpty(),
                                        resourceRepository = controller.activeResourceRepository,
                                        onExportResource = onExportResourceClick,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }

                                TabletWorkspacePane.SPLIT -> {
                                    if (isWideLandscape) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            JamoviDataGrid(
                                                state = state.gridState,
                                                gridStore = gridStore,
                                                modifier = Modifier
                                                    .weight(0.52f)
                                                    .fillMaxHeight(),
                                            )
                                            JamoviResultsView(
                                                snapshot = state.analysisState,
                                                onToggleSyntaxMode = { analysisStore.setSyntaxMode(it) },
                                                onToggleReferences = { analysisStore.setShowReferences(it) },
                                                onSelectAnalysis = { analysisStore.selectAnalysis(it) },
                                                instanceId = state.activeInstanceId.orEmpty(),
                                                resourceRepository = controller.activeResourceRepository,
                                                onExportResource = onExportResourceClick,
                                                modifier = Modifier
                                                    .weight(0.48f)
                                                    .fillMaxHeight(),
                                            )
                                        }
                                    } else {
                                        // Portrait 1320x2112 split: vertical top/bottom split prevents horizontal squeezing/clipping
                                        Column(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            JamoviDataGrid(
                                                state = state.gridState,
                                                gridStore = gridStore,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .weight(0.5f),
                                            )
                                            JamoviResultsView(
                                                snapshot = state.analysisState,
                                                onToggleSyntaxMode = { analysisStore.setSyntaxMode(it) },
                                                onToggleReferences = { analysisStore.setShowReferences(it) },
                                                onSelectAnalysis = { analysisStore.selectAnalysis(it) },
                                                instanceId = state.activeInstanceId.orEmpty(),
                                                resourceRepository = controller.activeResourceRepository,
                                                onExportResource = onExportResourceClick,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .weight(0.5f),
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
    }
}

@Composable
private fun CachedSnapshotsDialog(
    snapshots: List<CachedSessionMetadata>,
    onSelectSnapshot: (CachedSessionMetadata) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cached Offline Snapshots (.omv)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (snapshots.isEmpty()) {
                    Text(
                        text = "No cached .omv snapshots saved yet. Open a workbook while online to cache it automatically.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    for (snap in snapshots) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSnapshot(snap) },
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = snap.title.ifBlank { snap.fileName },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "${snap.fileName} • Session ${snap.instanceId.take(12)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}
