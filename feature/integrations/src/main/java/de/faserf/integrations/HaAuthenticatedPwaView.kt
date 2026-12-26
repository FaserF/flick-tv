// SPDX-License-Identifier: MIT
package de.faserf.integrations

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.KeyEvent
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.faserf.feature.integrations.R
import de.faserf.integration.EmbeddedPwaChrome
import de.faserf.integration.PwaLaunchSpec
import de.faserf.integration.openInCustomTab
import org.json.JSONObject

/**
 * Home Assistant `hassTokens` localStorage injector for embedded Polymer/Lit panels
 * (`/finance-hub`, `/openwrt`, `/shielddns`, `/aegisbot`) so panels open authenticated
 * without redirecting to the login screen.
 * (Upstream support should also be synced to `repo-template`'s `integration-core` AAR.)
 */
internal object HaPwaAuthInjector {
    fun isHaPanelSpec(spec: PwaLaunchSpec): Boolean =
        !spec.haPanelPath.isNullOrBlank() && extractBearerToken(spec) != null && extractOrigin(spec.url) != null

    fun extractBearerToken(spec: PwaLaunchSpec): String? {
        val raw = spec.authHeaders.entries
            .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
            ?.value
            ?.trim()
            ?: return null
        return raw.removePrefix("Bearer ").removePrefix("bearer ").trim().takeIf { it.isNotEmpty() }
    }

    fun extractOrigin(url: String): String? = runCatching {
        val uri = java.net.URI(url.trim())
        val scheme = uri.scheme?.lowercase() ?: return@runCatching null
        val host = uri.host ?: return@runCatching null
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        "$scheme://$host$portPart"
    }.getOrNull()

    fun buildHassTokensJs(hassUrl: String, accessToken: String): String {
        val payload = JSONObject().apply {
            put("hassUrl", hassUrl.trim().trimEnd('/'))
            put("access_token", accessToken.trim())
            put("token_type", "Bearer")
        }
        val escaped = JSONObject.quote(payload.toString())
        return "try{localStorage.setItem('hassTokens',$escaped);}catch(e){console.warn('hassTokens',e);}"
    }

    fun buildBootstrapHtml(hassUrl: String, accessToken: String, targetUrl: String): String {
        val setJs = buildHassTokensJs(hassUrl, accessToken).replace("</", "<\\/")
        val quotedTarget = JSONObject.quote(targetUrl).replace("</", "<\\/")
        return "<!doctype html><html><head><meta charset='utf-8'></head><body>" +
            "<script>$setJs;window.location.replace($quotedTarget);</script>" +
            "</body></html>"
    }
}

/**
 * Renders Home Assistant custom panels with `localStorage.hassTokens` pre-seeded on the HA origin,
 * and delegates non-HA specs to [EmbeddedPwaChrome].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HaAuthenticatedPwaView(
    spec: PwaLaunchSpec,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    if (!HaPwaAuthInjector.isHaPanelSpec(spec)) {
        EmbeddedPwaChrome(spec = spec, modifier = modifier, onClose = onClose)
        return
    }

    val context = LocalContext.current
    val token = HaPwaAuthInjector.extractBearerToken(spec).orEmpty()
    val origin = HaPwaAuthInjector.extractOrigin(spec.url).orEmpty()
    val injectJs = remember(origin, token) { HaPwaAuthInjector.buildHassTokensJs(origin, token) }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.int_pwa_close), tint = Color.White)
                }
            }
            IconButton(onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.int_pwa_back), tint = Color.White)
            }
            Text(
                text = spec.title,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.int_pwa_reload), tint = Color.White)
            }
            IconButton(onClick = { openInCustomTab(context, webViewRef?.url ?: spec.url) }) {
                Icon(Icons.Rounded.OpenInBrowser, contentDescription = stringResource(R.string.int_pwa_open_browser), tint = Color.White)
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.databaseEnabled = true
                        settings.mixedContentMode = if (origin.startsWith("https://", ignoreCase = true)) {
                            WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        } else {
                            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (url != null && HaPwaAuthInjector.extractOrigin(url) == origin) {
                                    view?.evaluateJavascript(injectJs, null)
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        setOnKeyListener { v, keyCode, event ->
                            if (event.action == KeyEvent.ACTION_DOWN) {
                                when (keyCode) {
                                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                                        v.scrollBy(0, 140)
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_UP -> {
                                        v.scrollBy(0, -140)
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        val bootstrap = HaPwaAuthInjector.buildBootstrapHtml(origin, token, spec.url)
                        loadDataWithBaseURL(origin, bootstrap, "text/html", "utf-8", null)
                        webViewRef = this
                    }
                },
                onRelease = { it.stopLoading(); it.destroy(); if (webViewRef === it) webViewRef = null },
            )
        }
    }
}
