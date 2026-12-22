package de.faserf.hermesjarvis

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.Gravity
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAuthManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hermes Agent Android TV DreamService:
 * - Defaults to Home Assistant WebView kiosk mode (URL + auth token injected dynamically, zero hardcoding).
 * - Automatically falls back after 30s timeout or error to Native ambient clock/status cards
 *   with OLED pixel-shift burn-in protection.
 */
class HermesTvDreamService : DreamService() {
    private val handler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("EEEE, d. MMMM yyyy", Locale.getDefault())

    private var webView: WebView? = null
    private var nativeFallback: LinearLayout? = null
    private var clockTv: TextView? = null
    private var dateTv: TextView? = null
    private var statusTv: TextView? = null
    private var webLoaded = false
    private var tickCount = 0

    private val watchdog = Runnable {
        if (!webLoaded) showNativeFallback("HA dashboard timeout — ambient fallback active")
    }

    private val clockTick = object : Runnable {
        override fun run() {
            val now = Date()
            clockTv?.text = timeFmt.format(now)
            dateTv?.text = dateFmt.format(now)
            tickCount++
            // Subtle OLED burn-in pixel shift every minute
            val dx = ((tickCount % 5) - 2) * 6f
            val dy = (((tickCount / 5) % 3) - 1) * 5f
            nativeFallback?.translationX = dx
            nativeFallback?.translationY = dy
            handler.postDelayed(this, 15_000L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false

        val configStore = EcosystemConfigStore(this)
        val cfg = configStore.current
        val auth = HaAuthManager(configStore)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#020617")) }
        val fallback = buildNativeAmbientView()
        nativeFallback = fallback
        root.addView(fallback, FrameLayout.LayoutParams(-1, -1))

        val targetPath = cfg.haScreensaverPath.ifBlank { "/lovelace/0?kiosk" }
        val fullUrl = if (cfg.haUrl.isNotBlank()) "${cfg.haUrl.trimEnd('/')}${if (targetPath.startsWith("/")) targetPath else "/$targetPath"}" else ""

        if (cfg.useHaWebViewDream && fullUrl.isNotBlank()) {
            fallback.visibility = View.GONE
            val wv = WebView(this).apply {
                setBackgroundColor(Color.parseColor("#020617"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                webViewClient = object : WebViewClient() {
                    private var injected = false
                    override fun onPageFinished(view: WebView, url: String) {
                        if (!injected && cfg.haToken.isNotBlank() && url.contains("/auth/authorize")) {
                            injected = true
                            val js = auth.buildHassTokensScript(cfg.haUrl, cfg.haToken)
                            if (js.isNotBlank()) {
                                view.evaluateJavascript(js) { view.loadUrl(fullUrl) }
                                return
                            }
                        }
                        webLoaded = true
                        handler.removeCallbacks(watchdog)
                    }

                    override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame) showNativeFallback("HA unreachable — ambient fallback active")
                    }
                }
            }
            webView = wv
            root.addView(wv, FrameLayout.LayoutParams(-1, -1))
            wv.loadUrl(fullUrl)
            handler.postDelayed(watchdog, 30_000L)
        } else {
            showNativeFallback("Ambient Mode")
        }

        setContentView(root)
        handler.post(clockTick)
    }

    private fun buildNativeAmbientView(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor("#020617"))
        setPadding(96, 64, 96, 64)
        clockTv = TextView(context).apply {
            textSize = 92f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        dateTv = TextView(context).apply {
            textSize = 24f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 24)
        }
        statusTv = TextView(context).apply {
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        addView(clockTv)
        addView(dateTv)
        addView(statusTv)
    }

    private fun showNativeFallback(label: String) {
        handler.removeCallbacks(watchdog)
        webView?.visibility = View.GONE
        statusTv?.text = label
        nativeFallback?.visibility = View.VISIBLE
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        webView?.destroy()
        webView = null
        super.onDetachedFromWindow()
    }
}
