package org.jamovi.mobile.ui.results

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Decodes raster image bytes (PNG/JPEG/WebP) into a platform bitmap and draws it with `ContentScale.Fit`.
 */
@Composable
expect fun PlatformRasterImage(
    bytes: ByteArray,
    contentDescription: String,
    aspectRatio: Float?,
    modifier: Modifier = Modifier,
)

/**
 * Renders sanitized HTML or inline SVG inside a network-blocked, JavaScript-disabled sandboxed view (`JM-404`).
 */
@Composable
expect fun PlatformSandboxedHtmlPanel(
    htmlDocument: String,
    modifier: Modifier = Modifier,
)
