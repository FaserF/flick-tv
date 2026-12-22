package de.faserf.hermesjarvis

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAuthManager

/**
 * Full-parity HA Kiosk WebView helper ported from Jarvis `HermesTvDreamWebHelper.kt`:
 * - Injects kiosk CSS hiding HA headers
 * - Injects `hassTokens` on `/auth/authorize`
 * - Fails over primary -> fallback URL -> native 4K ambient cards
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun createConfiguredHaWebView(
    context: Context,
    settings: TvDreamSettings,
    base0: String,
    path: String,
    kioskCssJs: String,
    isFallbackTried: () -> Boolean,
    markFallbackTried: () -> Unit,
    isAuthInjected: () -> Boolean,
    markAuthInjected: (Boolean) -> Unit,
    onLoaded: () -> Unit,
    onNativeFallback: () -> Unit,
): WebView {
    val auth = HaAuthManager(EcosystemConfigStore(context))
    return WebView(context).apply {
        setBackgroundColor(Color.parseColor("#020617"))
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        this.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                view.evaluateJavascript(kioskCssJs, null)
            }

            override fun onPageFinished(view: WebView, url: String) {
                val activeBase = if (isFallbackTried() && settings.haFallbackUrl.isNotBlank()) settings.haFallbackUrl else base0
                view.evaluateJavascript(kioskCssJs, null)
                if (!isAuthInjected() && settings.haToken.isNotBlank() && url.contains("/auth/authorize")) {
                    markAuthInjected(true)
                    val js = auth.buildHassTokensScript(activeBase, settings.haToken)
                    if (js.isNotBlank()) {
                        view.evaluateJavascript(js) { view.loadUrl("${activeBase.trimEnd('/')}$path") }
                        return
                    }
                }
                if (!url.contains("/auth/authorize")) onLoaded()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                if (!isFallbackTried() && settings.haFallbackUrl.isNotBlank()) {
                    markFallbackTried()
                    markAuthInjected(false)
                    view.loadUrl("${settings.haFallbackUrl.trimEnd('/')}$path")
                } else {
                    onNativeFallback()
                }
            }
        }
    }
}
