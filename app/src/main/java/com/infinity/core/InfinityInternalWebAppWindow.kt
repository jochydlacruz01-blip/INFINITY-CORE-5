package com.infinity.core

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Hosts only apps that explicitly publish a signed-manifest HTTPS surface.
 * No JavaScript bridge, file/content access or mixed content is enabled.
 */
@SuppressLint("SetJavaScriptEnabled") // Required by the opted-in HTTPS web-surface contract; no JS bridge or local-file access.
@Composable
internal fun InfinityInternalWebAppWindow(
    packageName: String,
    url: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val safeUrl = remember(url) { infinityValidateInternalAppWebUrl(url) }
    val contentModifier = modifier.fillMaxSize()
    if (safeUrl == null) {
        Box(contentModifier, contentAlignment = Alignment.Center) {
            Text("Esta aplicación ya no ofrece una superficie interna segura.", color = MaterialTheme.colorScheme.onSurface)
        }
        return
    }
    val origin = remember(safeUrl) { Uri.parse(safeUrl) }
    val webView = remember(packageName, safeUrl) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val target = request.url
                    val targetPort = if (target.port == -1 && target.scheme.equals("https", true)) 443 else target.port
                    val originPort = if (origin.port == -1 && origin.scheme.equals("https", true)) 443 else origin.port
                    val sameOrigin = target.scheme.equals("https", true) &&
                        target.host.equals(origin.host, true) && targetPort == originPort
                    if (sameOrigin) return false
                    if (target.scheme.equals("https", true)) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target)) }
                    }
                    return true
                }
            }
            loadUrl(safeUrl)
        }
    }
    DisposableEffect(webView) {
        onDispose {
            runCatching { webView.stopLoading() }
            runCatching { webView.loadUrl("about:blank") }
            runCatching { webView.destroy() }
        }
    }
    AndroidView(
        factory = { webView },
        modifier = contentModifier
    )
}
