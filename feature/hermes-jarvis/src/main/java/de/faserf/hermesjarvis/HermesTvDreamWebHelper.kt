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
 * Full-parity HA Kiosk WebView helper:
 * - Injects kiosk CSS hiding HA headers AND white `#ha-launch-screen` splash
 * - Injects `hassTokens` on `/auth/authorize`
 * - Polls Shadow DOM until `ha-panel-lovelace` is mounted before invoking `onLoaded`
 *   so the white loading splash never flashes over the screensaver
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
    val readyProbeJs =
        "(function(){var ls=document.getElementById('ha-launch-screen');" +
            "var lsVisible=ls&&getComputedStyle(ls).display!=='none'&&ls.offsetHeight>0;" +
            "var ha=document.querySelector('home-assistant');" +
            "var main=ha&&ha.shadowRoot&&ha.shadowRoot.querySelector('home-assistant-main');" +
            "var panel=main&&main.shadowRoot&&main.shadowRoot.querySelector('ha-panel-lovelace');" +
            "var pr=panel&&panel.shadowRoot;" +
            "var view=pr&&pr.querySelector('hui-root,hui-view,hui-sections-view');" +
            "var rendered=!!(view&&view.offsetHeight>0);" +
            "return (!lsVisible&&!!panel&&rendered)?'READY':'WAIT';})()"
    var readyEmitted = false
    var pollToken = 0

    fun pollUntilReady(view: WebView, token: Int, attempt: Int) {
        if (readyEmitted || token != pollToken || attempt > 35) return
        view.evaluateJavascript(kioskCssJs, null)
        view.evaluateJavascript(readyProbeJs) { raw ->
            if (readyEmitted || token != pollToken) return@evaluateJavascript
            if (raw != null && raw.contains("READY")) {
                readyEmitted = true
                // Brief settle delay so the first hardware WebView frame finishes compositing before fade-in.
                view.postDelayed({ if (token == pollToken) onLoaded() }, 220L)
            } else {
                view.postDelayed({ pollUntilReady(view, token, attempt + 1) }, 350L)
            }
        }
    }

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
                if (!url.contains("/auth/authorize")) {
                    readyEmitted = false
                    pollToken++
                }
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
                if (!url.contains("/auth/authorize")) {
                    val token = ++pollToken
                    view.postDelayed({ pollUntilReady(view, token, 0) }, 250L)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                pollToken++
                if (!isFallbackTried() && settings.haFallbackUrl.isNotBlank()) {
                    markFallbackTried()
                    markAuthInjected(false)
                    readyEmitted = false
                    view.loadUrl("${settings.haFallbackUrl.trimEnd('/')}$path")
                } else {
                    onNativeFallback()
                }
            }
        }
    }
}
