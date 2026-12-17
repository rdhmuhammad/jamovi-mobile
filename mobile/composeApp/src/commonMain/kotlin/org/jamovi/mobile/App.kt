package org.jamovi.mobile

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jamovi_mobile.composeapp.generated.resources.Res
import jamovi_mobile.composeapp.generated.resources.app_title
import jamovi_mobile.composeapp.generated.resources.gateway_track_subtitle
import jamovi_mobile.composeapp.generated.resources.wire_contract_ready
import org.jamovi.mobile.shared.currentPlatformName
import org.jetbrains.compose.resources.stringResource

private val JamoviLightColors = lightColorScheme()
private val JamoviDarkColors = darkColorScheme()

/**
 * Root Compose Multiplatform application shell integrating Phase 2 networking, recovery status, and SAF document controls.
 */
@Composable
fun JamoviApp(
    controller: JamoviWorkspaceController? = null,
    onPickDocumentClick: () -> Unit = {},
    onExportOmvClick: () -> Unit = {},
) {
    val colorScheme = if (isSystemInDarkTheme()) JamoviDarkColors else JamoviLightColors
    MaterialTheme(colorScheme = colorScheme) {
        Scaffold { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(Res.string.app_title),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(
                    text = stringResource(Res.string.gateway_track_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(Res.string.wire_contract_ready, currentPlatformName()),
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (controller != null) {
                    val state by controller.uiState.collectAsState()
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Session Status: ${state.connectionState.statusText}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            OutlinedTextField(
                                value = state.serverUrl,
                                onValueChange = { controller.updateServerCredentials(it, state.bearerToken) },
                                label = { Text("Server HTTPS URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = state.bearerToken,
                                onValueChange = { controller.updateServerCredentials(state.serverUrl, it) },
                                label = { Text("Bearer JWT") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onPickDocumentClick,
                                    enabled = state.busyMessage == null,
                                ) {
                                    Text("Open File")
                                }
                                OutlinedButton(
                                    onClick = { controller.saveWorkspaceProject() },
                                    enabled = state.busyMessage == null && state.activeInstanceId != null,
                                ) {
                                    Text("Save Server")
                                }
                                OutlinedButton(
                                    onClick = onExportOmvClick,
                                    enabled = state.busyMessage == null && state.activeInstanceId != null,
                                ) {
                                    Text("Export .omv")
                                }
                                OutlinedButton(
                                    onClick = { controller.reconnectNow() },
                                    enabled = state.activeInstanceId != null,
                                ) {
                                    Text("Reconnect")
                                }
                            }
                            if (state.busyMessage != null) {
                                Text(
                                    text = state.busyMessage!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (state.lastActionStatus != null) {
                                Text(
                                    text = state.lastActionStatus!!,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            val cached = state.cachedMetadata
                            if (cached != null) {
                                Text(
                                    text = "Local cache: ${cached.fileName} (session ${cached.instanceId})",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
