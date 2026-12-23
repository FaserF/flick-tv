package de.faserf.hermesjarvis

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.UnifiedWallpaperStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Date
import java.util.concurrent.Executors

/**
 * Full-parity Android TV Screensaver ported from Jarvis `HermesTvDreamService.kt`:
 * - HA WebView Kiosk Dashboard mode by default (LLAT `hassTokens` injection + fallback URL + 30s watchdog + 60s retry).
 * - Full 4K cross-fading Ambient Dashboard fallback with Ken Burns, progressive OLED dimming, pixel-shift,
 *   Weather + hourly forecast chips + warnings, Commute, Active Media card, 30s rotating Insight Cards, and 12s KPI strip.
 */
class HermesTvDreamService : DreamService() {
    private val handler = Handler(Looper.getMainLooper())
    private val dreamScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val refreshPool = Executors.newSingleThreadExecutor()
    private val wallpaperPool = Executors.newSingleThreadExecutor()
    private var nowPlayingBar: DreamNowPlayingBar? = null
    private var nowPlayingJob: Job? = null

    private var settings = TvDreamSettings()
    private var intelligence = TvDreamIntelligence(wallpapers = HermesTvDreamConfig.FALLBACK_WALLPAPERS)
    private var sessionStartMs = 0L

    private lateinit var bgImageA: ImageView
    private lateinit var bgImageB: ImageView
    private var showingA = true
    private var kenBurnsAnim: AnimatorSet? = null
    private lateinit var vignetteView: View
    private lateinit var powerSaveView: View
    private lateinit var contentColumn: LinearLayout
    private var haWebView: WebView? = null
    private var webViewModeActive = false
    private var webViewLoaded = false
    private var webViewFallbackTried = false
    private var webViewAuthInjected = false
    private var visualPhase = DreamVisualPhase.HA_LOADING_SHELL

    private fun animatorScale(): Float = runCatching {
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

    private val kioskCssJs = "(function(){var s=document.getElementById('faserf-tv-kiosk-css');if(!s){s=document.createElement('style');s.id='faserf-tv-kiosk-css';s.textContent='app-header,ha-top-app-bar-fixed,.header,#ha-launch-screen,.launch-screen{display:none!important;height:0!important;opacity:0!important;visibility:hidden!important;}html,body,home-assistant{background:#020617!important;color-scheme:dark!important;}';document.head&&document.head.appendChild(s);}})();"
    private val webWatchdog = Runnable { if (webViewModeActive && !webViewLoaded) switchToNativeFallback() }
    private val webRetryTick = Runnable {
        if (!webViewModeActive && settings.useHaWebViewDream && settings.haUrl.isNotBlank()) {
            haWebView?.let { wv ->
                webViewFallbackTried = false; webViewAuthInjected = false; webViewLoaded = false; webViewModeActive = true
                wv.visibility = View.INVISIBLE
                wv.alpha = 0f
                val path = settings.tvScreensaverPath.let { if (it.startsWith("/")) it else "/$it" }
                wv.loadUrl("${settings.haUrl.trimEnd('/')}$path")
                handler.postDelayed(webWatchdog, 20_000L)
            }
        }
    }

    private lateinit var weatherSection: LinearLayout
    private lateinit var weatherMainTv: TextView
    private lateinit var weatherLocTv: TextView
    private lateinit var weatherSubTv: TextView
    private lateinit var hourlyRow: LinearLayout
    private lateinit var warningTv: TextView
    private lateinit var commuteTv: TextView
    private lateinit var mediaCard: LinearLayout
    private lateinit var mediaBodyTv: TextView
    private lateinit var clockTv: TextView
    private lateinit var secTv: TextView
    private lateinit var dateTv: TextView
    private lateinit var insightsRow: LinearLayout
    private lateinit var kpiStripRow: LinearLayout
    private lateinit var wallpaperCreditTv: TextView

    private var wallpaperIdx = 0
    private var hasRemoteWallpaper = false
    private var deckIdx = 0
    private var kpiPage = 0
    private var clockTickCount = 0

    private val clockTick = object : Runnable {
        override fun run() {
            val now = Date()
            clockTv.text = de.faserf.common.OsDateTimeFormat.formatTime(this@HermesTvDreamService, now)
            secTv.visibility = if (settings.showSeconds) View.VISIBLE else View.GONE
            if (settings.showSeconds) secTv.text = de.faserf.common.OsDateTimeFormat.formatSecondsSuffix(now)
            dateTv.text = de.faserf.common.OsDateTimeFormat.formatFullDate(this@HermesTvDreamService, now)
            if (clockTickCount % 10 == 0) {
                settings = HermesTvDreamConfig.getSettings(this@HermesTvDreamService)
                if (settings.oledShiftEnabled) {
                    val dx = dreamDp((-6..6).random())
                    val dy = dreamDp((-4..4).random())
                    contentColumn.setPadding(dreamDp(48) + dx, dreamDp(36) + dy, dreamDp(48) - dx, dreamDp(36) - dy)
                }
            }
            clockTickCount++
            val stepMs = if (settings.showSeconds) 1000L else (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1000L)
            handler.postDelayed(this, stepMs)
        }
    }

    private val dimmingTick = object : Runnable {
        override fun run() {
            val elapsedMin = (System.currentTimeMillis() - sessionStartMs) / 60_000f
            val factor = when {
                elapsedMin < 10f -> 1.0f
                elapsedMin < 30f -> 1.0f - (0.5f * ((elapsedMin - 10f) / 20f))
                else -> 0.30f
            }
            powerSaveView.alpha = ((1.0f - factor) * 0.70f).coerceIn(0f, 0.70f)
            contentColumn.alpha = 0.45f + 0.55f * factor
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = (0.95f * factor).coerceIn(0.05f, 1.0f) } }
            handler.postDelayed(this, 5_000L)
        }
    }

    private val refreshTick = object : Runnable {
        override fun run() {
            refreshPool.execute {
                val fresh = HermesTvDreamConfig.fetchLiveDreamState(this@HermesTvDreamService)
                handler.post {
                    val hasLive = !intelligence.isFallback && (intelligence.weatherFormatted.isNotBlank() || intelligence.insights.size > 1)
                    if (!fresh.isFallback || !hasLive) { intelligence = fresh; renderIntelligence() }
                    if (!hasRemoteWallpaper) loadAndSwapWallpaper(0)
                }
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    private val wallpaperTick = object : Runnable {
        override fun run() {
            val pool = intelligence.wallpapers.ifEmpty { HermesTvDreamConfig.FALLBACK_WALLPAPERS }
            loadAndSwapWallpaper((wallpaperIdx + 1) % pool.size.coerceAtLeast(1))
            handler.postDelayed(this, settings.intervalSeconds.coerceIn(15, 900) * 1000L)
        }
    }

    private val cardTick = object : Runnable {
        override fun run() {
            val count = intelligence.insights.size
            if (count > 2) deckIdx = (deckIdx + 2) % count else if (count == 2) deckIdx = (deckIdx + 1) % count
            renderDreamInsights(insightsRow, intelligence.insights, deckIdx)
            handler.postDelayed(this, 30_000L)
        }
    }

    private val kpiTick = object : Runnable {
        override fun run() {
            val pages = ((intelligence.kpis.size + 4) / 5).coerceAtLeast(1)
            if (pages > 1) kpiPage = (kpiPage + 1) % pages
            renderDreamKpis(kpiStripRow, intelligence.kpis, kpiPage)
            handler.postDelayed(this, 12_000L)
        }
    }

    private fun loadAndSwapWallpaper(startIdx: Int) {
        val pool = (intelligence.wallpapers + HermesTvDreamConfig.FALLBACK_WALLPAPERS).distinctBy { it.url }
        if (pool.isEmpty()) return
        wallpaperPool.execute {
            for (offset in 0 until minOf(6, pool.size)) {
                val idx = (startIdx + offset) % pool.size
                val meta = pool[idx]
                val bmp = HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, meta.url)
                if (bmp != null) {
                    handler.post { wallpaperIdx = idx; swapWallpaper(bmp, meta) }
                    val preloadIdx = (idx + 1) % pool.size
                    if (preloadIdx != idx) HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, pool[preloadIdx].url)
                    return@execute
                }
            }
        }
    }

    private fun swapWallpaper(bmp: Bitmap, meta: TvDreamWallpaper? = null) {
        if (bmp.isRecycled) return
        val incoming = if (showingA) bgImageB else bgImageA
        val outgoing = if (showingA) bgImageA else bgImageB
        incoming.setImageBitmap(bmp); incoming.alpha = 0f
        incoming.animate().alpha(1f).setDuration(1600L).start()
        outgoing.animate().alpha(0f).setDuration(1600L).start()
        showingA = !showingA
        hasRemoteWallpaper = true
        if (meta != null) {
            val credit = listOf(meta.title, meta.source).filter { it.isNotBlank() }.joinToString(" • ")
            wallpaperCreditTv.text = credit
            val showCredit = dreamLayerVisibility(visualPhase, animatorScale()).showAmbientExtras && credit.isNotBlank()
            wallpaperCreditTv.visibility = if (showCredit) View.VISIBLE else View.GONE
            UnifiedWallpaperStore.setCurrent(this, meta.url, meta.title, meta.source)
        }
        val animScale = runCatching {
            android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (animScale <= 0f) {
            incoming.animate().cancel(); outgoing.animate().cancel()
            incoming.alpha = 1f; outgoing.alpha = 0f
        }
        kenBurnsAnim?.cancel()
        if (!settings.energySaver && settings.kenBurnsEnabled) {
            incoming.scaleX = 1.0f; incoming.scaleY = 1.0f
            kenBurnsAnim = AnimatorSet().apply {
                val sx = ObjectAnimator.ofFloat(incoming, View.SCALE_X, 1f, 1.07f).apply { duration = 32_000L; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = LinearInterpolator() }
                val sy = ObjectAnimator.ofFloat(incoming, View.SCALE_Y, 1f, 1.07f).apply { duration = 32_000L; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = LinearInterpolator() }
                playTogether(sx, sy); start()
            }
        }
    }

    private fun renderIntelligence() {
        val vis = dreamLayerVisibility(visualPhase, animatorScale())
        weatherSection.visibility = if (settings.showWeather && intelligence.weatherFormatted.isNotBlank()) View.VISIBLE else View.GONE
        weatherMainTv.text = intelligence.weatherFormatted
        weatherLocTv.text = if (intelligence.location.isNotBlank()) "  •  ${intelligence.location}" else ""
        weatherSubTv.text = if (vis.showAmbientExtras) intelligence.weatherSubtitle else ""
        weatherSubTv.visibility = if (vis.showAmbientExtras && intelligence.weatherSubtitle.isNotBlank()) View.VISIBLE else View.GONE
        hourlyRow.removeAllViews()
        if (vis.showHourlyForecast) {
            intelligence.hourlyForecast.take(4).forEach { slot ->
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = dreamRoundedBg(Color.argb(102, 30, 41, 59), 8)
                    setPadding(dreamDp(7), dreamDp(3), dreamDp(7), dreamDp(3))
                }
                chip.addView(TextView(this).apply { text = "${slot.time} ${slot.icon} "; textSize = 10f; setTextColor(Color.parseColor("#CBD5E1")) })
                chip.addView(TextView(this).apply { text = slot.temp; textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE) })
                hourlyRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
            }
        }
        hourlyRow.visibility = if (vis.showHourlyForecast && hourlyRow.childCount > 0) View.VISIBLE else View.GONE
        warningTv.text = intelligence.warning
        warningTv.visibility = if (vis.showAmbientExtras && intelligence.warning.isNotBlank()) View.VISIBLE else View.GONE
        commuteTv.text = intelligence.commuteStatus
        commuteTv.visibility = if (vis.showAmbientExtras && intelligence.commuteStatus.isNotBlank()) View.VISIBLE else View.GONE
        mediaCard.visibility = if (vis.showAmbientExtras && settings.showMedia && intelligence.mediaPlaying.isNotEmpty()) View.VISIBLE else View.GONE
        mediaBodyTv.text = intelligence.mediaPlaying.firstOrNull().orEmpty()
        if (vis.showAmbientExtras) {
            renderDreamInsights(insightsRow, intelligence.insights, deckIdx)
            renderDreamKpis(kpiStripRow, intelligence.kpis, kpiPage)
        } else {
            insightsRow.visibility = View.GONE
            kpiStripRow.visibility = View.GONE
            wallpaperCreditTv.visibility = View.GONE
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        settings = HermesTvDreamConfig.getSettings(this)
        sessionStartMs = System.currentTimeMillis()
        isInteractive = false; isFullscreen = true; isScreenBright = !settings.energySaver
        val ui = buildTvDreamViews(settings)
        bgImageA = ui.bgImageA; bgImageB = ui.bgImageB; vignetteView = ui.vignetteView; powerSaveView = ui.powerSaveView; contentColumn = ui.contentColumn
        weatherSection = ui.weatherSection; weatherMainTv = ui.weatherMainTv; weatherLocTv = ui.weatherLocTv; weatherSubTv = ui.weatherSubTv; hourlyRow = ui.hourlyRow
        warningTv = ui.warningTv; commuteTv = ui.commuteTv; mediaCard = ui.mediaCard; mediaBodyTv = ui.mediaBodyTv
        clockTv = ui.clockTv; secTv = ui.secTv; dateTv = ui.dateTv; insightsRow = ui.insightsRow; kpiStripRow = ui.kpiStripRow; wallpaperCreditTv = ui.wallpaperCreditTv
        visualPhase = if (settings.useHaWebViewDream && settings.haUrl.isNotBlank()) {
            DreamVisualPhase.HA_LOADING_SHELL
        } else {
            DreamVisualPhase.NATIVE_AMBIENT_FALLBACK
        }
        if (visualPhase == DreamVisualPhase.HA_LOADING_SHELL) attachHaWebView(ui.root)
        val npBar = DreamNowPlayingBar(this).also { nowPlayingBar = it }
        ui.root.addView(npBar.view, ui.root.indexOfChild(powerSaveView).coerceAtLeast(0), npBar.layoutParams())
        ui.root.alpha = 1f
        setContentView(ui.root)
    }

    private fun attachHaWebView(root: FrameLayout) {
        val base0 = settings.haUrl.trimEnd('/')
        val path = settings.tvScreensaverPath.let { if (it.startsWith("/")) it else "/$it" }
        val wv = createConfiguredHaWebView(
            context = this, settings = settings, base0 = base0, path = path, kioskCssJs = kioskCssJs,
            isFallbackTried = { webViewFallbackTried }, markFallbackTried = { webViewFallbackTried = true },
            isAuthInjected = { webViewAuthInjected }, markAuthInjected = { webViewAuthInjected = it },
            onLoaded = {
                webViewLoaded = true
                visualPhase = DreamVisualPhase.HA_WEBVIEW_ACTIVE
                handler.removeCallbacks(webWatchdog); handler.removeCallbacks(webRetryTick)
                haWebView?.let { activeWv ->
                    val vis = dreamLayerVisibility(visualPhase, animatorScale())
                    activeWv.animate().cancel()
                    bgImageA.animate().cancel(); bgImageB.animate().cancel()
                    vignetteView.animate().cancel(); contentColumn.animate().cancel()
                    activeWv.visibility = View.VISIBLE
                    if (vis.crossfadeDurationMs <= 0L) {
                        activeWv.alpha = 1f
                        bgImageA.visibility = View.GONE; bgImageB.visibility = View.GONE
                        vignetteView.visibility = View.GONE; contentColumn.visibility = View.GONE
                    } else {
                        val interp = DecelerateInterpolator()
                        val dur = vis.crossfadeDurationMs
                        activeWv.alpha = 0f
                        activeWv.animate().alpha(1f).setDuration(dur).setInterpolator(interp).start()
                        bgImageA.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
                        bgImageB.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
                        vignetteView.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
                        contentColumn.animate().alpha(0f).setDuration(dur).setInterpolator(interp).withEndAction {
                            bgImageA.visibility = View.GONE; bgImageB.visibility = View.GONE
                            vignetteView.visibility = View.GONE; contentColumn.visibility = View.GONE
                        }.start()
                    }
                }
            },
            onNativeFallback = { switchToNativeFallback() },
        )
        haWebView = wv; webViewModeActive = true
        wv.visibility = View.INVISIBLE
        wv.alpha = 0f
        // Keep dark native 4K ambient visible while HA loads silently behind the scenes (no white splash!).
        bgImageA.visibility = View.VISIBLE; bgImageB.visibility = View.VISIBLE
        vignetteView.visibility = View.VISIBLE; contentColumn.visibility = View.VISIBLE
        root.addView(wv, root.indexOfChild(powerSaveView).coerceAtLeast(0), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        wv.loadUrl("$base0$path")
    }

    private fun startNativeDreamLoops() {
        HermesTvDreamConfig.loadCachedDreamState(this)?.let { intelligence = it }
        renderIntelligence()
        wallpaperPool.execute {
            val cached = HermesTvDreamConfig.getAnyCachedWallpaperBitmap(this@HermesTvDreamService)
            if (cached != null) {
                handler.post { if (!hasRemoteWallpaper) swapWallpaper(cached, intelligence.wallpapers.firstOrNull()) }
            } else {
                loadAndSwapWallpaper(0)
            }
        }
        handler.post(clockTick); handler.post(refreshTick)
        handler.postDelayed(wallpaperTick, settings.intervalSeconds.coerceIn(15, 900) * 1000L)
        handler.postDelayed(cardTick, 30_000L); handler.postDelayed(kpiTick, 12_000L)
    }

    private fun switchToNativeFallback() {
        webViewModeActive = false
        visualPhase = DreamVisualPhase.NATIVE_AMBIENT_FALLBACK
        val vis = dreamLayerVisibility(visualPhase, animatorScale())
        haWebView?.visibility = View.INVISIBLE; haWebView?.alpha = 0f
        bgImageA.visibility = View.VISIBLE; bgImageB.visibility = View.VISIBLE
        vignetteView.visibility = View.VISIBLE; contentColumn.visibility = View.VISIBLE
        if (vis.crossfadeDurationMs > 0L) {
            vignetteView.alpha = 1f
            contentColumn.alpha = 0f
            contentColumn.animate().alpha(1f).setDuration(vis.crossfadeDurationMs).setInterpolator(DecelerateInterpolator()).start()
        } else {
            vignetteView.alpha = 1f; contentColumn.alpha = 1f
        }
        startNativeDreamLoops()
        handler.postDelayed(webRetryTick, 60_000L)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) { finish(); return true }
        return super.dispatchKeyEvent(event)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        window?.decorView?.animate()?.cancel()
        window?.decorView?.let { v ->
            val animScale = runCatching {
                android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            if (animScale <= 0f) {
                v.alpha = 1f
            } else {
                v.alpha = 0f
                v.animate().alpha(1f).setDuration(420L).setInterpolator(DecelerateInterpolator()).start()
            }
        }
        handler.post(dimmingTick)
        startNativeDreamLoops()
        nowPlayingJob?.cancel()
        nowPlayingBar?.let { npBar ->
            nowPlayingJob = dreamScope.launch {
                NowPlayingDreamBus.state.collect { snap ->
                    val fetchArtUrl = npBar.bind(snap, settings.showDreamLyrics)
                    if (fetchArtUrl != null) {
                        runCatching {
                            wallpaperPool.execute {
                                val bmp = HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, fetchArtUrl)
                                handler.post { npBar.setArtworkBitmap(fetchArtUrl, bmp) }
                            }
                        }
                    }
                }
            }
        }
        if (webViewModeActive) handler.postDelayed(webWatchdog, 16_000L)
    }

    override fun onDreamingStopped() {
        nowPlayingJob?.cancel(); nowPlayingJob = null
        kenBurnsAnim?.cancel()
        window?.decorView?.animate()?.alpha(0f)?.setDuration(220L)?.start()
        handler.removeCallbacksAndMessages(null)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        nowPlayingJob?.cancel(); nowPlayingJob = null
        super.onDetachedFromWindow()
    }

    override fun onDestroy() {
        dreamScope.cancel()
        runCatching { haWebView?.destroy() }; haWebView = null
        refreshPool.shutdownNow(); wallpaperPool.shutdownNow(); super.onDestroy()
    }
}
