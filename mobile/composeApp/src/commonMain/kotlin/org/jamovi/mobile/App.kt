package org.jamovi.mobile

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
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
 * Root Compose Multiplatform application shell for the Jamovi Mobile Phase 1 contract scaffold.
 */
@Composable
fun JamoviApp() {
    val colorScheme = if (isSystemInDarkTheme()) JamoviDarkColors else JamoviLightColors
    MaterialTheme(colorScheme = colorScheme) {
        Scaffold { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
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
            }
        }
    }
}
