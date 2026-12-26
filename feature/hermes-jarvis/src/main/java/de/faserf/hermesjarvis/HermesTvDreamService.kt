package de.faserf.hermesjarvis

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.UnifiedWallpaperStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

/**
 * Full-parity Android TV Screensaver:
 * - HA WebView Kiosk Dashboard mode with Shadow DOM popup suppression & healthy-view readiness probe.
 * - 60s offline grace period keeping the frozen HA view visible before crossfading to native fallback.
 * - 1:1 ambient fallback UI with conditional HA-offline pill, 30s health probe & flash-free recovery.
 */
class HermesTvDreamService : DreamService() {
    companion object {
        private val _isDreaming = MutableStateFlow(false)
        val isDreaming: StateFlow<Boolean> = _isDreaming.asStateFlow()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val dreamScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val refreshPool = Executors.newSingleThreadExecutor()
    private val wallpaperPool = Executors.newSingleThreadExecutor()
    private var nowPlayingBar: DreamNowPlayingBar? = null
    private var mediaHeroView: HermesTvDreamMediaHeroView? = null
    private var nowPlayingJob: Job? = null
    private var inboxJob: Job? = null
    private var activeStage: de.faserf.notify.feed.ScreensaverStageSelection = de.faserf.notify.feed.ScreensaverStageSelection()

    private var settings = TvDreamSettings()
    private var intelligence = TvDreamIntelligence(wallpapers = HermesTvDreamConfig.FALLBACK_WALLPAPERS)
    private var sessionStartMs = 0L

    private lateinit var ui: TvDreamViews
    private var kenBurnsAnim: AnimatorSet? = null
    private var showingA = true
    private var haWebView: WebView? = null
    private var webViewModeActive = false
    private var webViewLoaded = false
    private var webViewFallbackTried = false
    private var webViewAuthInjected = false
    private var webViewSilentReloading = false
    private var haDisconnectedSinceMs: Long = 0L
    private var visualPhase = DreamVisualPhase.HA_LOADING_SHELL

    private var wallpaperIdx = 0
    private var hasRemoteWallpaper = false
    private var hasFreshLiveWallpaper = false
    private var mediaCoordinator: HermesTvDreamMediaCoordinator? = null
    private var spatialController: DreamSpatialStageController? = null
    private var wallpaperStoreJob: Job? = null
    private var deckIdx = 0
    private var kpiPage = 0
    private var clockTickCount = 0
    private var consecutiveRefreshFailures = 0

    private fun animatorScale(): Float = runCatching {
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

    private val webWatchdog = Runnable { if (webViewModeActive && !webViewLoaded) switchToNativeFallback() }
    private val silentReloadTimeout = Runnable { if (webViewSilentReloading) webViewSilentReloading = false }

    private val haConnPollTick = object : Runnable {
        override fun run() {
            if (!webViewModeActive || !webViewLoaded) return
            val wv = haWebView ?: return
            wv.evaluateJavascript(KIOSK_CSS_JS, null)
            wv.evaluateJavascript(HA_CONNECTION_PROBE_JS) { raw ->
                if (!webViewModeActive || !webViewLoaded) return@evaluateJavascript
                when {
                    raw != null && raw.contains("ERROR") -> switchToNativeFallback()
                    raw != null && raw.contains("DISCONNECTED") -> handleHaDisconnected()
                    raw != null && raw.contains("CONNECTED") -> {
                        if (haDisconnectedSinceMs != 0L) {
                            haDisconnectedSinceMs = 0L
                            wv.evaluateJavascript(buildSetHaOfflineJs(false), null)
                        }
                    }
                }
            }
            handler.postDelayed(this, HA_CONNECTION_POLL_MS)
        }
    }

    private val haHealthProbeTick = object : Runnable {
        override fun run() {
            if (visualPhase != DreamVisualPhase.NATIVE_AMBIENT_FALLBACK || !settings.useHaWebViewDream || settings.haUrl.isBlank()) return
            if (!webViewSilentReloading) {
                refreshPool.execute {
                    val healthy = probeHaHealthHttp(settings)
                    if (healthy) handler.post { startSilentWebViewRecovery() }
                }
            }
            handler.postDelayed(this, HA_HEALTH_PROBE_MS)
        }
    }

    private val clockTick = object : Runnable {
        override fun run() {
            val now = Date()
            ui.clockTv.text = OsDateTimeFormat.formatTime(this@HermesTvDreamService, now)
            ui.secTv.visibility = if (settings.showSeconds) View.VISIBLE else View.GONE
            if (settings.showSeconds) ui.secTv.text = OsDateTimeFormat.formatSecondsSuffix(now)
            ui.dateTv.text = OsDateTimeFormat.formatFullDate(this@HermesTvDreamService, now)
            if (clockTickCount % 10 == 0) {
                settings = HermesTvDreamConfig.getSettings(this@HermesTvDreamService)
                updateStatusChrome()
                if (settings.oledShiftEnabled) {
                    val dx = dreamDp((-6..6).random()); val dy = dreamDp((-4..4).random())
                    ui.contentColumn.setPadding(dreamDp(48) + dx, dreamDp(36) + dy, dreamDp(48) - dx, dreamDp(36) - dy)
                }
            }
            clockTickCount++
            handler.postDelayed(this, if (settings.showSeconds) 1000L else (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1000L))
        }
    }

    private val dimmingTick = object : Runnable {
        override fun run() {
            val elapsedMs = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)
            mediaCoordinator?.applyDimming(elapsedMs, settings, visualPhase, ui, window, kenBurnsAnim)
            syncSpatialDepth(elapsedMs)
            handler.postDelayed(this, 5_000L)
        }
    }

    private fun syncSpatialDepth(elapsedMs: Long = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)) {
        val (dimFactor, deepSave) = mediaCoordinator?.computeDimming(elapsedMs, settings) ?: (1f to false)
        val scenario = currentScenario()
        spatialController?.applyEffectiveState(settings.spatialDepthMode, scenario, dimFactor, deepSave, animatorScale())
        if (webViewModeActive && webViewLoaded) haWebView?.evaluateJavascript(buildSetSpatialDepthJs(settings.spatialDepthMode, dimFactor, scenario == "night-clock" || deepSave), null)
    }

    private val refreshTick = object : Runnable {
        override fun run() {
            refreshPool.execute {
                val fresh = HermesTvDreamConfig.fetchLiveDreamState(this@HermesTvDreamService)
                handler.post {
                    val hasLive = !intelligence.isFallback && (intelligence.weatherFormatted.isNotBlank() || intelligence.insights.size > 1)
                    if (fresh.isFallback) consecutiveRefreshFailures++ else consecutiveRefreshFailures = 0
                    if (!fresh.isFallback || !hasLive) {
                        intelligence = fresh
                        renderIntelligence()
                    }
                    if (!hasFreshLiveWallpaper && fresh.wallpapers.isNotEmpty() && mediaCoordinator?.mediaOverrideActive != true) {
                        hasFreshLiveWallpaper = true
                        loadAndSwapWallpaper(0)
                    }
                    handler.postDelayed(this, HermesTvDreamLiveHelper.computeRefreshDelayMs(consecutiveRefreshFailures))
                }
            }
        }
    }

    private fun mergedWallpaperPool(): List<TvDreamWallpaper> = HermesTvDreamLiveHelper.mergeWallpaperPool(intelligence.wallpapers)
    private fun handleHaDisconnected() {
        val now = System.currentTimeMillis()
        if (haDisconnectedSinceMs == 0L) haDisconnectedSinceMs = now
        haWebView?.evaluateJavascript(buildSetHaOfflineJs(true), null)
        if (shouldFallbackAfterOutage(haDisconnectedSinceMs, now, HA_OFFLINE_FALLBACK_MS)) switchToNativeFallback()
    }

    private val wallpaperTick = object : Runnable {
        override fun run() {
            if (mediaCoordinator?.mediaOverrideActive != true) {
                val pool = mergedWallpaperPool()
                loadAndSwapWallpaper((wallpaperIdx + 1) % pool.size.coerceAtLeast(1))
            }
            handler.postDelayed(this, settings.intervalSeconds.coerceIn(15, 900) * 1000L)
        }
    }

    private val cardTick = object : Runnable {
        override fun run() {
            val rotating = activeStage.rotatingItems
            val activeItem = activeStage.primaryCard
            val advanced = de.faserf.common.notify.LauncherNotificationHub.rotation.autoAdvanceIfDue(
                itemCount = rotating.size,
                activeItem = activeItem,
                baseIntervalSec = 18,
            )
            if (advanced) {
                renderIntelligence()
            }
            handler.postDelayed(this, 3_000L)
        }
    }

    private val kpiTick = object : Runnable {
        override fun run() {
            val pages = dreamKpiPageCount(intelligence.kpis.size)
            if (pages > 1) kpiPage = (kpiPage + 1) % pages
            renderDreamKpis(ui.kpiStripRow, intelligence.kpis, kpiPage)
            handler.postDelayed(this, 12_000L)
        }
    }

    private fun updateStatusChrome() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hasMedia = settings.showMedia && intelligence.mediaPlaying.isNotEmpty()
        ui.scenarioBadgeTv.text = resolveDreamScenarioBadge(hasMedia, settings.energySaver, hour)
        ui.haOfflinePill.visibility = if (shouldShowHaOfflinePill(visualPhase, settings.haUrl)) View.VISIBLE else View.GONE
    }

    private fun loadAndSwapWallpaper(startIdx: Int) {
        val pool = mergedWallpaperPool().ifEmpty { return }
        wallpaperPool.execute {
            for (offset in 0 until minOf(6, pool.size)) {
                val idx = (startIdx + offset) % pool.size
                val bmp = HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, pool[idx].url) ?: continue
                handler.post { wallpaperIdx = idx; swapWallpaper(bmp, pool[idx]) }
                val preloadIdx = (idx + 1) % pool.size
                if (preloadIdx != idx) HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, pool[preloadIdx].url)
                return@execute
            }
        }
    }

    private fun swapWallpaper(bmp: Bitmap, meta: TvDreamWallpaper? = null, isMediaOverride: Boolean = false) {
        if (bmp.isRecycled) return
        val incoming = if (showingA) ui.bgImageB else ui.bgImageA
        val outgoing = if (showingA) ui.bgImageA else ui.bgImageB
        if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE || isMediaOverride) {
            incoming.visibility = View.VISIBLE
            outgoing.visibility = View.VISIBLE
        }
        incoming.setImageBitmap(bmp); incoming.alpha = 0f
        incoming.animate().alpha(1f).setDuration(1200L).start()
        outgoing.animate().alpha(0f).setDuration(1200L).start()
        showingA = !showingA
        hasRemoteWallpaper = true
        if (meta != null) {
            val credit = listOf(meta.title, meta.source).filter { it.isNotBlank() }.joinToString(" • ")
            ui.wallpaperCreditTv.text = credit
            val showCredit = (isMediaOverride || dreamLayerVisibility(visualPhase, animatorScale()).showAmbientExtras) && credit.isNotBlank()
            ui.wallpaperCreditTv.visibility = if (showCredit) View.VISIBLE else View.GONE
            if (!isMediaOverride) UnifiedWallpaperStore.setCurrent(this, meta.url, meta.title, meta.source)
        }
        if (animatorScale() <= 0f) { incoming.animate().cancel(); outgoing.animate().cancel(); incoming.alpha = 1f; outgoing.alpha = 0f }
        kenBurnsAnim?.cancel()
        val deepSave = mediaCoordinator?.computeDimming((System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L), settings)?.second == true
        if (settings.kenBurnsEnabled && animatorScale() > 0f && !deepSave) {
            incoming.scaleX = 1.03f; incoming.scaleY = 1.03f
            kenBurnsAnim = AnimatorSet().apply {
                val sx = ObjectAnimator.ofFloat(incoming, View.SCALE_X, 1.03f, 1.09f).apply { duration = 32_000L; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = LinearInterpolator() }
                val sy = ObjectAnimator.ofFloat(incoming, View.SCALE_Y, 1.03f, 1.09f).apply { duration = 32_000L; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = LinearInterpolator() }
                playTogether(sx, sy); start()
            }
        }
    }

    private fun currentScenario(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hasMedia = settings.showMedia && (mediaCoordinator?.mediaOverrideActive == true || intelligence.mediaPlaying.isNotEmpty())
        return resolveDreamScenario(hasMedia, intelligence.warning.isNotBlank(), settings.energySaver, hour, intelligence.powerWatts, intelligence.scenarioOverride)
    }

    private fun renderIntelligence() {
        updateStatusChrome()
        activeStage = buildDreamSpotlightStage(this, intelligence)
        renderDreamIntelligence(ui, settings, intelligence, dreamLayerVisibility(visualPhase, animatorScale()), activeStage, de.faserf.common.notify.LauncherNotificationHub.rotation.index, currentScenario())
        spatialController?.refreshInsightCards()
        syncSpatialDepth()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        settings = HermesTvDreamConfig.getSettings(this)
        sessionStartMs = System.currentTimeMillis()
        isInteractive = true; isFullscreen = true; isScreenBright = !settings.energySaver
        de.faserf.common.notify.LauncherNotificationHub.ensureInitialized(this)
        ui = buildTvDreamViews(settings)
        visualPhase = if (settings.useHaWebViewDream && settings.haUrl.isNotBlank()) {
            DreamVisualPhase.HA_LOADING_SHELL
        } else {
            DreamVisualPhase.NATIVE_AMBIENT_FALLBACK
        }
        updateStatusChrome()
        if (visualPhase == DreamVisualPhase.HA_LOADING_SHELL) attachHaWebView(ui.root)
        val insertIdx = { ui.root.indexOfChild(ui.powerSaveView).coerceAtLeast(0) }
        val hero = HermesTvDreamMediaHeroView(this).also { mediaHeroView = it }
        ui.root.addView(hero.view, insertIdx(), hero.layoutParams())
        spatialController = DreamSpatialStageController(ui, hero)
        val npBar = DreamNowPlayingBar(this).also { nowPlayingBar = it }
        ui.root.addView(npBar.view, insertIdx(), npBar.layoutParams())
        mediaCoordinator = HermesTvDreamMediaCoordinator(
            context = this, handler = handler, wallpaperPool = wallpaperPool,
            onShowMediaBackdrop = { bmp, credit ->
                // When HA_WEBVIEW_ACTIVE, the HA card renders the identical Media-Hero itself.
                if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE) {
                    swapWallpaper(bmp, TvDreamWallpaper("", credit, "Now Playing"), isMediaOverride = true)
                    renderIntelligence()
                }
            },
            onClearMediaOverride = {
                mediaHeroView?.bind(null)
                if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE) {
                    loadAndSwapWallpaper(wallpaperIdx)
                    renderIntelligence()
                }
            },
        )
        ui.root.alpha = 1f
        setContentView(ui.root)
    }

    private fun attachHaWebView(root: FrameLayout) {
        val base0 = settings.haUrl.trimEnd('/')
        val path = settings.tvScreensaverPath.let { if (it.startsWith("/")) it else "/$it" }
        val wv = createConfiguredHaWebView(
            context = this, settings = settings, base0 = base0, path = path,
            isFallbackTried = { webViewFallbackTried }, markFallbackTried = { webViewFallbackTried = true },
            isAuthInjected = { webViewAuthInjected }, markAuthInjected = { webViewAuthInjected = it },
            isInitialLoadComplete = { webViewLoaded && !webViewSilentReloading },
            onDisconnectedAfterLoad = { handleHaDisconnected() },
            onLoaded = { transitionToHaWebViewActive() },
            onNativeFallback = { if (webViewSilentReloading) { webViewSilentReloading = false; handler.removeCallbacks(silentReloadTimeout) } else switchToNativeFallback() },
        )
        haWebView = wv; webViewModeActive = true; webViewLoaded = false; webViewSilentReloading = false
        wv.visibility = View.INVISIBLE; wv.alpha = 0f
        root.addView(wv, root.indexOfChild(ui.powerSaveView).coerceAtLeast(0), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        wv.loadUrl("$base0$path")
    }

    private fun startSilentWebViewRecovery() {
        if (visualPhase != DreamVisualPhase.NATIVE_AMBIENT_FALLBACK || webViewSilentReloading || !settings.useHaWebViewDream || settings.haUrl.isBlank()) return
        val existing = haWebView
        if (existing == null) { attachHaWebView(ui.root); webViewSilentReloading = true }
        else {
            webViewSilentReloading = true; webViewFallbackTried = false; webViewAuthInjected = false
            existing.visibility = View.INVISIBLE; existing.alpha = 0f
            existing.loadUrl("${settings.haUrl.trimEnd('/')}${settings.tvScreensaverPath.let { if (it.startsWith("/")) it else "/$it" }}")
        }
        handler.removeCallbacks(silentReloadTimeout); handler.postDelayed(silentReloadTimeout, 25_000L)
    }

    private fun transitionToHaWebViewActive() {
        webViewLoaded = true; webViewModeActive = true; webViewSilentReloading = false; haDisconnectedSinceMs = 0L
        visualPhase = DreamVisualPhase.HA_WEBVIEW_ACTIVE
        handler.removeCallbacks(webWatchdog); handler.removeCallbacks(haHealthProbeTick); handler.removeCallbacks(silentReloadTimeout)
        stopNativeDreamLoops()
        mediaHeroView?.bind(null)
        nowPlayingBar?.view?.visibility = View.GONE
        updateStatusChrome()
        val wv = haWebView ?: return
        wv.evaluateJavascript(buildSetHaOfflineJs(false), null)
        syncSpatialDepth()
        val vis = dreamLayerVisibility(visualPhase, animatorScale())
        wv.animate().cancel(); ui.bgImageA.animate().cancel(); ui.bgImageB.animate().cancel()
        ui.vignetteView.animate().cancel(); ui.contentColumn.animate().cancel()
        wv.visibility = View.VISIBLE
        if (vis.crossfadeDurationMs <= 0L) {
            wv.alpha = 1f; ui.bgImageA.visibility = View.GONE; ui.bgImageB.visibility = View.GONE; ui.vignetteView.visibility = View.GONE; ui.contentColumn.visibility = View.GONE
        } else {
            val interp = DecelerateInterpolator(); val dur = vis.crossfadeDurationMs
            wv.alpha = 0f; wv.animate().alpha(1f).setDuration(dur).setInterpolator(interp).start()
            ui.bgImageA.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
            ui.bgImageB.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
            ui.vignetteView.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
            ui.contentColumn.animate().alpha(0f).setDuration(dur).setInterpolator(interp).withEndAction {
                if (visualPhase == DreamVisualPhase.HA_WEBVIEW_ACTIVE) { ui.bgImageA.visibility = View.GONE; ui.bgImageB.visibility = View.GONE; ui.vignetteView.visibility = View.GONE; ui.contentColumn.visibility = View.GONE }
            }.start()
        }
        handler.removeCallbacks(haConnPollTick); handler.postDelayed(haConnPollTick, HA_CONNECTION_POLL_MS)
    }

    private fun startNativeDreamLoops() {
        stopNativeDreamLoops()
        HermesTvDreamConfig.loadCachedDreamState(this)?.let { intelligence = it }
        renderIntelligence()
        wallpaperPool.execute {
            val cached = HermesTvDreamConfig.getAnyCachedWallpaperBitmap(this@HermesTvDreamService)
            if (cached != null) handler.post { if (!hasRemoteWallpaper) swapWallpaper(cached, intelligence.wallpapers.firstOrNull()) }
            else loadAndSwapWallpaper(0)
        }
        handler.post(clockTick); handler.post(refreshTick)
        handler.postDelayed(wallpaperTick, settings.intervalSeconds.coerceIn(15, 900) * 1000L)
        handler.postDelayed(cardTick, 3_000L); handler.postDelayed(kpiTick, 12_000L)
    }

    private fun stopNativeDreamLoops() {
        handler.removeCallbacks(clockTick); handler.removeCallbacks(refreshTick)
        handler.removeCallbacks(wallpaperTick); handler.removeCallbacks(cardTick); handler.removeCallbacks(kpiTick)
    }

    private fun switchToNativeFallback() {
        webViewModeActive = false; webViewLoaded = false; webViewSilentReloading = false; haDisconnectedSinceMs = 0L
        visualPhase = DreamVisualPhase.NATIVE_AMBIENT_FALLBACK
        handler.removeCallbacks(webWatchdog); handler.removeCallbacks(haConnPollTick); handler.removeCallbacks(silentReloadTimeout)
        val vis = dreamLayerVisibility(visualPhase, animatorScale())
        haWebView?.visibility = View.INVISIBLE; haWebView?.alpha = 0f
        ui.bgImageA.visibility = View.VISIBLE; ui.bgImageB.visibility = View.VISIBLE
        ui.vignetteView.visibility = View.VISIBLE; ui.contentColumn.visibility = View.VISIBLE
        ui.bgImageA.alpha = if (showingA) 1f else 0f; ui.bgImageB.alpha = if (showingA) 0f else 1f
        ui.vignetteView.alpha = 1f
        if (vis.crossfadeDurationMs > 0L) {
            ui.contentColumn.alpha = 0f
            ui.contentColumn.animate().alpha(1f).setDuration(vis.crossfadeDurationMs).setInterpolator(DecelerateInterpolator()).start()
        } else {
            ui.contentColumn.alpha = 1f
        }
        startNativeDreamLoops()
        if (settings.useHaWebViewDream && settings.haUrl.isNotBlank()) {
            handler.removeCallbacks(haHealthProbeTick)
            handler.postDelayed(haHealthProbeTick, HA_HEALTH_PROBE_MS)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        handleDreamKeyEvent(event, visualPhase, activeStage, ::stepSpotlight, ::renderIntelligence, ::finish) ||
            super.dispatchKeyEvent(event)

    private fun stepSpotlight(dir: Int) {
        if (visualPhase == DreamVisualPhase.HA_WEBVIEW_ACTIVE) {
            haWebView?.evaluateJavascript("window.dispatchEvent(new CustomEvent('faserf-ambient-step',{detail:{dir:$dir}}));", null)
            return
        }
        val count = activeStage.rotatingItems.size.coerceAtLeast(1)
        de.faserf.common.notify.LauncherNotificationHub.rotation.step(dir, count)
        renderIntelligence()
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        _isDreaming.value = true
        window?.decorView?.animate()?.cancel()
        window?.decorView?.let { v ->
            if (animatorScale() <= 0f) v.alpha = 1f
            else { v.alpha = 0f; v.animate().alpha(1f).setDuration(420L).setInterpolator(DecelerateInterpolator()).start() }
        }
        handler.post(dimmingTick)
        startNativeDreamLoops()
        nowPlayingJob?.cancel(); nowPlayingBar?.let { npBar ->
            nowPlayingJob = dreamScope.launch {
                NowPlayingDreamBus.state.collect { snap ->
                    val allowNative = visualPhase == DreamVisualPhase.NATIVE_AMBIENT_FALLBACK
                    val heroModel = if (allowNative) buildMediaHeroUiModel(snap, settings.showMedia, settings.showDreamLyrics) else null
                    mediaHeroView?.bind(heroModel)?.let { u ->
                        runCatching { wallpaperPool.execute { HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, u).let { b -> handler.post { mediaHeroView?.setArtworkBitmap(u, b) } } } }
                    }
                    if (heroModel != null) npBar.view.visibility = View.GONE
                    else if (allowNative) npBar.bind(snap, settings.showDreamLyrics)?.let { u ->
                        runCatching { wallpaperPool.execute { HermesTvDreamConfig.loadBitmapCached(this@HermesTvDreamService, u).let { b -> handler.post { npBar.setArtworkBitmap(u, b) } } } }
                    } else npBar.view.visibility = View.GONE
                    mediaCoordinator?.evaluateMedia(settings)
                }
            }
        }
        wallpaperStoreJob?.cancel()
        wallpaperStoreJob = dreamScope.launch {
            UnifiedWallpaperStore.state.collect {
                val prev = settings.intervalSeconds; settings = HermesTvDreamConfig.getSettings(this@HermesTvDreamService)
                if (prev != settings.intervalSeconds && visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE) { handler.removeCallbacks(wallpaperTick); handler.postDelayed(wallpaperTick, settings.intervalSeconds.coerceIn(15, 900) * 1000L) }
            }
        }
        inboxJob?.cancel()
        inboxJob = dreamScope.launch {
            de.faserf.common.notify.LauncherNotificationHub.inbox.items.collect {
                if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE) renderIntelligence()
            }
        }
        if (webViewModeActive) {
            handler.postDelayed(webWatchdog, 16_000L)
        } else if (visualPhase == DreamVisualPhase.NATIVE_AMBIENT_FALLBACK && settings.useHaWebViewDream && settings.haUrl.isNotBlank()) {
            handler.postDelayed(haHealthProbeTick, HA_HEALTH_PROBE_MS)
        }
    }

    override fun onDreamingStopped() {
        _isDreaming.value = false
        nowPlayingJob?.cancel(); nowPlayingJob = null; wallpaperStoreJob?.cancel(); wallpaperStoreJob = null; inboxJob?.cancel(); inboxJob = null
        mediaCoordinator?.release(); spatialController?.release(); kenBurnsAnim?.cancel()
        window?.decorView?.animate()?.alpha(0f)?.setDuration(220L)?.start()
        handler.removeCallbacksAndMessages(null); super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() { nowPlayingJob?.cancel(); nowPlayingJob = null; super.onDetachedFromWindow() }

    override fun onDestroy() {
        _isDreaming.value = false; dreamScope.cancel()
        runCatching { haWebView?.destroy() }; haWebView = null
        refreshPool.shutdownNow(); wallpaperPool.shutdownNow(); super.onDestroy()
    }
}
