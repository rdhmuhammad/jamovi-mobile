package org.jamovi.mobile.ui.results

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

@Composable
actual fun PlatformRasterImage(
    bytes: ByteArray,
    contentDescription: String,
    aspectRatio: Float?,
    modifier: Modifier,
) {
    val bitmap = remember(bytes) {
        if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
    if (bitmap != null) {
        val ratioModifier = if (aspectRatio != null && aspectRatio > 0f) {
            Modifier.fillMaxWidth().aspectRatio(aspectRatio)
        } else {
            val naturalRatio = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else 1.33f
            Modifier.fillMaxWidth().aspectRatio(naturalRatio.coerceIn(0.4f, 3.0f))
        }
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier.then(ratioModifier),
        )
    } else {
        Box(
            modifier = modifier.fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Unable to decode raster plot image (${bytes.size} bytes).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun PlatformSandboxedHtmlPanel(
    htmlDocument: String,
    modifier: Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(Color.WHITE)
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    blockNetworkLoads = true
                    loadsImagesAutomatically = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean = true

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val scheme = request?.url?.scheme?.lowercase()
                        return if (scheme == "about" || scheme == "data") {
                            null
                        } else {
                            WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                ByteArrayInputStream(ByteArray(0)),
                            )
                        }
                    }
                }
            }
        },
        update = { webView ->
            if (webView.tag != htmlDocument) {
                webView.tag = htmlDocument
                webView.loadDataWithBaseURL(
                    "about:blank",
                    htmlDocument,
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        },
    )
}
