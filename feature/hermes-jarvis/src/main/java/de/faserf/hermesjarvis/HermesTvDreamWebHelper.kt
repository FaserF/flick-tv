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
import de.faserf.ecosystem.http.FaserfHttpPool
import okhttp3.Request

private const val KIOSK_HIDDEN_CSS =
    "app-header,ha-top-app-bar-fixed,.header,#ha-launch-screen,.launch-screen," +
        "notification-manager,ha-toast,mwc-snackbar,ha-connection-status,.connection-status" +
        "{display:none!important;height:0!important;opacity:0!important;visibility:hidden!important;pointer-events:none!important;}" +
        "html,body,home-assistant{background:#020617!important;color-scheme:dark!important;}"

internal const val KIOSK_CSS_JS =
    "(function(){" +
        "var css='" + KIOSK_HIDDEN_CSS + "';" +
        "var id='faserf-tv-kiosk-css';" +
        "function inject(root){try{if(!root||root.getElementById&&root.getElementById(id))return;" +
        "if(root.querySelector&&root.querySelector('#'+id))return;" +
        "var s=document.createElement('style');s.id=id;s.textContent=css;root.appendChild(s);}catch(e){}}" +
        "try{if(document.head)inject(document.head);}catch(e){}" +
        "try{var ha=document.querySelector('home-assistant');" +
        "if(ha&&ha.shadowRoot){inject(ha.shadowRoot);" +
        "var nmIn=ha.shadowRoot.querySelector('notification-manager');" +
        "if(nmIn&&nmIn.shadowRoot)inject(nmIn.shadowRoot);}}catch(e){}" +
        "try{var nm=document.querySelector('notification-manager');" +
        "if(nm&&nm.shadowRoot)inject(nm.shadowRoot);}catch(e){}" +
        "})();"

internal const val HA_READY_PROBE_JS =
    "(function(){" +
        "try{" +
        "var seen=0;" +
        "function scanError(root,depth){" +
        "if(!root||depth>8||seen>800)return false;seen++;" +
        "if(root.querySelector&&root.querySelector('hui-error-card'))return true;" +
        "var list=root.querySelectorAll?root.querySelectorAll('*'):[];" +
        "for(var i=0;i<list.length&&seen<800;i++){" +
        "var el=list[i];var tag=(el.tagName||'').toUpperCase();" +
        "if(tag==='HUI-ERROR-CARD')return true;" +
        "if(tag==='HA-ALERT'||tag==='MWA-ALERT'||tag==='MWC-DIALOG'){" +
        "var t=el.textContent||'';" +
        "if(t.indexOf(\"Custom element doesn't exist\")!==-1||t.indexOf('Unable to connect')!==-1)return true;}" +
        "if(el.shadowRoot&&scanError(el.shadowRoot,depth+1))return true;}" +
        "return false;}" +
        "function findTag(root,tagName,depth){" +
        "if(!root||depth>8)return null;" +
        "var direct=root.querySelector?root.querySelector(tagName):null;" +
        "if(direct)return direct;" +
        "var list=root.querySelectorAll?root.querySelectorAll('*'):[];" +
        "for(var i=0;i<list.length;i++){" +
        "var sr=list[i].shadowRoot;" +
        "if(sr){var hit=findTag(sr,tagName,depth+1);if(hit)return hit;}}" +
        "return null;}" +
        "var ls=document.getElementById('ha-launch-screen');" +
        "var lsVisible=ls&&getComputedStyle(ls).display!=='none'&&ls.offsetHeight>0;" +
        "var bodyTxt=(document.body&&document.body.innerText)||'';" +
        "if(bodyTxt.indexOf(\"Custom element doesn't exist\")!==-1||bodyTxt.indexOf('Unable to connect')!==-1)return 'ERROR';" +
        "var ha=document.querySelector('home-assistant');" +
        "if(ha&&ha.shadowRoot&&scanError(ha.shadowRoot,0))return 'ERROR';" +
        "var main=ha&&ha.shadowRoot&&ha.shadowRoot.querySelector('home-assistant-main');" +
        "var panel=main&&main.shadowRoot&&main.shadowRoot.querySelector('ha-panel-lovelace');" +
        "var pr=panel&&panel.shadowRoot;" +
        "var view=pr&&pr.querySelector('hui-root,hui-view,hui-sections-view');" +
        "if(!view||view.offsetHeight<=0)return 'WAIT';" +
        "if(scanError(pr,0))return 'ERROR';" +
        "var vt=view.textContent||'';" +
        "if(vt.indexOf(\"Custom element doesn't exist\")!==-1||vt.indexOf('Unable to connect')!==-1)return 'ERROR';" +
        "if(lsVisible||!panel)return 'WAIT';" +
        "var ambientCard=findTag(pr,'smarthome-launcher-ambient-card',0);" +
        "if(ambientCard)return (window.__faserfAmbientReady===true)?'READY':'WAIT';" +
        "if(findTag(pr,'ha-circular-progress',0))return 'WAIT';" +
        "var hasCard=!!findTag(pr,'hui-card,ha-card',0)||view.childElementCount>0;" +
        "return hasCard?'READY':'WAIT';" +
        "}catch(e){return 'WAIT';}})()"

internal const val DOUBLE_RAF_SETTLE_JS =
    "(function(){requestAnimationFrame(function(){requestAnimationFrame(function(){return true;});});})()"

internal const val HA_CONNECTION_PROBE_JS =
    "(function(){" +
        "try{" +
        "var seen=0;" +
        "function scanError(root,depth){" +
        "if(!root||depth>8||seen>800)return null;seen++;" +
        "if(root.querySelector&&root.querySelector('hui-error-card'))return 'ERROR';" +
        "var list=root.querySelectorAll?root.querySelectorAll('*'):[];" +
        "for(var i=0;i<list.length&&seen<800;i++){" +
        "var el=list[i];var tag=(el.tagName||'').toUpperCase();" +
        "if(tag==='HUI-ERROR-CARD')return 'ERROR';" +
        "if(tag==='HA-ALERT'||tag==='MWA-ALERT'){" +
        "var t=el.textContent||'';" +
        "if(t.indexOf(\"Custom element doesn't exist\")!==-1)return 'ERROR';" +
        "if(t.indexOf('Unable to connect')!==-1)return 'DISCONNECTED';}" +
        "if(el.shadowRoot){var sub=scanError(el.shadowRoot,depth+1);if(sub)return sub;}}" +
        "return null;}" +
        "var bodyTxt=(document.body&&document.body.innerText)||'';" +
        "if(bodyTxt.indexOf(\"Custom element doesn't exist\")!==-1)return 'ERROR';" +
        "if(bodyTxt.indexOf('Unable to connect')!==-1)return 'DISCONNECTED';" +
        "var ha=document.querySelector('home-assistant');" +
        "var err=ha&&ha.shadowRoot?scanError(ha.shadowRoot,0):null;" +
        "if(err==='ERROR')return 'ERROR';" +
        "if(!ha||!ha.hass)return 'DISCONNECTED';" +
        "if(ha.hass.connected===false)return 'DISCONNECTED';" +
        "if(ha.hass.connection&&ha.hass.connection.connected===false)return 'DISCONNECTED';" +
        "function hasReconnectToast(root){" +
        "if(!root||!root.querySelectorAll)return false;" +
        "var els=root.querySelectorAll('ha-toast,mwc-snackbar,ha-connection-status,.connection-status');" +
        "for(var j=0;j<els.length;j++){" +
        "var e=els[j];var tag=(e.tagName||'').toUpperCase();" +
        "var isOpen=e.open===true||e.opened===true||(e.hasAttribute&&(e.hasAttribute('open')||e.hasAttribute('opened')));" +
        "var txt=((e.textContent||'')+' '+((e.getAttribute&&(e.getAttribute('labelText')||e.getAttribute('text')))||'')).toLowerCase();" +
        "var warns=txt.indexOf('reconnect')!==-1||txt.indexOf('connection lost')!==-1||txt.indexOf('unable to connect')!==-1||txt.indexOf('offline')!==-1;" +
        "if((tag==='HA-CONNECTION-STATUS'&&txt.trim().length>0)||(isOpen&&warns))return true;}" +
        "return false;}" +
        "var nm=document.querySelector('notification-manager')||(ha.shadowRoot&&ha.shadowRoot.querySelector('notification-manager'));" +
        "if(hasReconnectToast(document)||hasReconnectToast(ha.shadowRoot)||(nm&&hasReconnectToast(nm.shadowRoot)))return 'DISCONNECTED';" +
        "if(err==='DISCONNECTED')return 'DISCONNECTED';" +
        "return (ha.hass.connected===true||(ha.hass.connection&&ha.hass.connection.connected===true))?'CONNECTED':'DISCONNECTED';" +
        "}catch(e){return 'DISCONNECTED';}})()"

internal fun buildSetHaOfflineJs(offline: Boolean): String =
    "(function(){try{window.__faserfHaOffline=$offline;" +
        "window.dispatchEvent(new CustomEvent('faserf-ha-offline-change',{detail:{offline:$offline}}));" +
        "}catch(e){}})();"

internal fun buildSetSpatialDepthJs(mode: String, dimFactor: Float, nightFlat: Boolean): String {
    val safeMode = de.faserf.tokens.SpatialDepthMode.fromWire(mode).wireValue
    val safeDim = String.format(java.util.Locale.US, "%.2f", dimFactor.coerceIn(0f, 1f))
    return "(function(){try{var d={mode:'$safeMode',dimFactor:$safeDim,nightFlat:$nightFlat};" +
        "window.__faserfSpatialDepth=d;" +
        "window.dispatchEvent(new CustomEvent('faserf-spatial-depth-change',{detail:d}));" +
        "}catch(e){}})();"
}

internal fun extractUrlOrigin(url: String): String? = runCatching {
    val uri = java.net.URI(url.trim())
    val scheme = uri.scheme?.lowercase() ?: return@runCatching null
    val host = uri.host?.lowercase() ?: return@runCatching null
    val defaultPort = when (scheme) { "https", "wss" -> 443; "http", "ws" -> 80; else -> -1 }
    val port = if (uri.port > 0) uri.port else defaultPort
    if (port > 0 && port != defaultPort) "$scheme://$host:$port" else "$scheme://$host"
}.getOrNull()

private val healthHttpClient = FaserfHttpPool.client(
    connectTimeoutMs = 4_000,
    readTimeoutMs = 4_000,
    followRedirects = true,
)

internal fun probeHaHealthHttp(settings: TvDreamSettings): Boolean {
    val candidates = listOf(settings.haUrl, settings.haFallbackUrl)
        .map { it.trimEnd('/') }
        .filter { it.startsWith("http") }
        .distinct()
    if (candidates.isEmpty()) return false
    for (base in candidates) {
        val ok = runCatching {
            val req = Request.Builder()
                .url("$base/api/")
                .apply {
                    if (settings.haToken.isNotBlank()) {
                        header("Authorization", "Bearer ${settings.haToken}")
                    }
                }
                .build()
            healthHttpClient.newCall(req).execute().use { resp ->
                resp.code in 200..299 || (settings.haToken.isBlank() && resp.code == 401)
            }
        }.getOrDefault(false)
        if (ok) return true
    }
    return false
}

/**
 * Full-parity HA Kiosk WebView helper:
 * - Injects kiosk CSS hiding HA headers, white `#ha-launch-screen`, and reconnect/toast popups across Shadow DOM
 * - Injects `hassTokens` on `/auth/authorize`
 * - Polls Shadow DOM until `ha-panel-lovelace` mounts a healthy non-error view before invoking `onLoaded`
 * - Fails over immediately on error cards / missing custom elements, and supports post-load offline grace period
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun createConfiguredHaWebView(
    context: Context,
    settings: TvDreamSettings,
    base0: String,
    path: String,
    kioskCssJs: String = KIOSK_CSS_JS,
    isFallbackTried: () -> Boolean,
    markFallbackTried: () -> Unit,
    isAuthInjected: () -> Boolean,
    markAuthInjected: (Boolean) -> Unit,
    isInitialLoadComplete: () -> Boolean = { false },
    onDisconnectedAfterLoad: () -> Unit = {},
    onLoaded: () -> Unit,
    onNativeFallback: () -> Unit,
): WebView {
    val auth = HaAuthManager(EcosystemConfigStore.get(context))
    var readyEmitted = false
    var pollToken = 0

    fun pollUntilReady(view: WebView, token: Int, attempt: Int) {
        if (readyEmitted || token != pollToken) return
        if (attempt > 35) {
            readyEmitted = true
            onNativeFallback()
            return
        }
        view.evaluateJavascript(kioskCssJs, null)
        view.evaluateJavascript(HA_READY_PROBE_JS) { raw ->
            if (readyEmitted || token != pollToken) return@evaluateJavascript
            when {
                raw != null && raw.contains("ERROR") -> {
                    readyEmitted = true
                    onNativeFallback()
                }
                raw != null && raw.contains("READY") -> {
                    readyEmitted = true
                    // Double rAF settle so the first hardware WebView frame finishes compositing before fade-in.
                    view.evaluateJavascript(DOUBLE_RAF_SETTLE_JS) {
                        view.postDelayed({ if (token == pollToken) onLoaded() }, 120L)
                    }
                }
                else -> view.postDelayed({ pollUntilReady(view, token, attempt + 1) }, 350L)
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
            mixedContentMode = if (base0.startsWith("https://", ignoreCase = true)) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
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
                    val pageOrigin = extractUrlOrigin(url)
                    val baseOrigin = extractUrlOrigin(activeBase)
                    if (pageOrigin != null && pageOrigin == baseOrigin) {
                        markAuthInjected(true)
                        val js = auth.buildHassTokensScript(activeBase, settings.haToken)
                        if (js.isNotBlank()) {
                            view.evaluateJavascript(js) { view.loadUrl("${activeBase.trimEnd('/')}$path") }
                            return
                        }
                    }
                }
                if (!url.contains("/auth/authorize")) {
                    val token = ++pollToken
                    view.postDelayed({ pollUntilReady(view, token, 0) }, 250L)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                if (isInitialLoadComplete()) {
                    onDisconnectedAfterLoad()
                    return
                }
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
