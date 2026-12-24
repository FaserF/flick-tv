package app.flick.tv.ambilight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import de.faserf.ambilight.DynamicBrightnessEngine
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialFrameAnalyzer
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig
import de.faserf.common.TuningConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import de.faserf.ambilight.RgbColor as CoreRgbColor

/**
 * Spatial screen-to-HA Ambilight controller:
 * - Drives configured room lamps using `:core:ambilight-core` zones, distances, and dynamic brightness.
 * - Strictly enforces per-lamp min-brightness floors and night/sleep ceilings.
 * - Auto-turns on configured lamps when dark/evening (if enabled) and restores exact pre-session states.
 * - Coordinates with HA via `input_boolean.launcher_ambilight_active` and room Adaptive Lighting switch.
 */
class AmbilightController(
    private val context: Context,
    private val ecosystemStore: EcosystemConfigStore,
    private val tuningStore: TuningConfigStore,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val haClient = HaLightClient(ecosystemStore)
    private val musicSync = MusicPaletteSync(haClient)
    private val artworkResolver = MediaArtworkColorResolver(appContext)
    private val budget = BudgetGuard(appContext)
    private val brightnessEngine = DynamicBrightnessEngine()
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val frameChannel = Channel<CapturedFrame>(capacity = Channel.CONFLATED)

    private val snapshots = ConcurrentHashMap<String, LightSnapshot>()
    private val activeLights = ConcurrentHashMap<String, Boolean>()
    private val lastSentRgb = ConcurrentHashMap<String, RgbColor>()
    private val lastSentBrightness = ConcurrentHashMap<String, Int>()
    private val lastSendMsByEntity = ConcurrentHashMap<String, Long>()
    private val smoothedRgbByEntity = ConcurrentHashMap<String, RgbColor>()

    @Volatile private var active = false
    @Volatile private var calibrating = false
    @Volatile private var mode = "off"
    @Volatile private var lastUpdateMs = 0L
    @Volatile private var blackSinceMs = 0L
    @Volatile private var backoffUntilMs = 0L
    @Volatile private var lastStateRefreshMs = 0L
    @Volatile private var lastEnvRefreshMs = 0L
    @Volatile private var nightModeActive = false
    @Volatile private var lastError = ""
    private var workerJob: Job? = null
    private var calibrationJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    FaserfLogger.i("Ambilight", "Screen off -> restoring lights")
                    scope.launch { stopAndRestore("standby") }
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (tuningStore.current.ambilightEnabled) scope.launch { startSync() }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(screenReceiver, filter)
        }
        ScreenCaptureService.onFrame = { frame -> frameChannel.trySend(frame) }
        scope.launch {
            tuningStore.state.collectLatest { cfg ->
                ScreenCaptureService.targetFps = cfg.ambilightCaptureFps
                if (cfg.ambilightEnabled && (power?.isInteractive != false)) {
                    if (!active && !calibrating) startSync()
                } else if (active && !calibrating) {
                    stopAndRestore("disabled")
                }
            }
        }
    }

    private fun configuredLamps(cfg: TuningConfig): List<SpatialLampSpec> =
        RoomPresets.resolveLamps(cfg.ambilightRoomProfile, cfg.ambilightLampsJson).filter { it.enabled }

    private fun resolveAdaptiveLightingSwitch(cfg: TuningConfig, lamp: SpatialLampSpec? = null): String =
        cfg.ambilightAdaptiveLightingSwitch.ifBlank {
            lamp?.adaptiveLightingSwitch?.takeIf { it.isNotBlank() }
                ?: RoomPresets.defaultAdaptiveLightingSwitch(cfg.ambilightRoomProfile)
        }

    private suspend fun startSync() {
        val cfg = tuningStore.current
        if (!cfg.ambilightEnabled || active) return
        active = true
        mode = "starting"
        lastError = ""
        snapshots.clear()
        activeLights.clear()
        lastSentRgb.clear()
        lastSentBrightness.clear()
        lastSendMsByEntity.clear()
        smoothedRgbByEntity.clear()
        brightnessEngine.reset()
        blackSinceMs = 0L
        val now = SystemClock.elapsedRealtime()
        lastStateRefreshMs = now
        lastEnvRefreshMs = now

        val lamps = configuredLamps(cfg)
        val darkOutside = haClient.isDarkOutside()
        nightModeActive = haClient.isSleepModeActive()
        haClient.setInputBoolean(HA_AMBI_HELPER, turnOn = true)

        for (lamp in lamps) {
            haClient.getState(lamp.entityId, quiet404 = true)?.let { snap ->
                snapshots[lamp.entityId] = snap
                if (snap.isOn) {
                    activeLights[lamp.entityId] = true
                } else if (cfg.ambilightAutoTurnOnDark && darkOutside) {
                    val startBri = lamp.minBrightnessPct.coerceIn(1, 100)
                    val ok = haClient.setLightState(lamp.entityId, brightnessPct = startBri, colorTempKelvin = 2700, transitionSeconds = 2.0)
                    if (ok) {
                        activeLights[lamp.entityId] = true
                        lastSentBrightness[lamp.entityId] = startBri
                        FaserfLogger.i("Ambilight", "Auto-turned ON ${lamp.entityId} at min $startBri% (dark outside)")
                    }
                }
            }
        }

        val activeIds = activeLights.keys.toList()
        if (activeIds.isEmpty()) {
            mode = "waiting_lights_on"
        } else {
            mode = "capturing"
            pauseAdaptiveLighting(cfg, lamps, activeIds, manualControl = true)
        }

        val isPhone = de.faserf.common.DeviceModeHelper.isPhoneMode(appContext, ecosystemStore.current.formFactorOverride)
        if (!isPhone && activeIds.isNotEmpty() && !ScreenCaptureService.running) {
            CapturePermissionActivity.launch(appContext)
        }
        workerJob?.cancel()
        workerJob = scope.launch { processLoop() }
    }

    private suspend fun pauseAdaptiveLighting(
        cfg: TuningConfig,
        lamps: List<SpatialLampSpec>,
        entityIds: List<String>,
        manualControl: Boolean,
    ) {
        val grouped = entityIds.groupBy { id ->
            resolveAdaptiveLightingSwitch(cfg, lamps.firstOrNull { it.entityId.equals(id, ignoreCase = true) })
        }
        for ((sw, ids) in grouped) {
            if (sw.isNotBlank() && ids.isNotEmpty()) {
                haClient.setAdaptiveLightingManualControl(sw, ids, manualControl)
            }
        }
    }

    private suspend fun processLoop() {
        for (frame in frameChannel) {
            if (!active || calibrating) continue
            val now = SystemClock.elapsedRealtime()
            if (now < backoffUntilMs) continue
            val cfg = tuningStore.current
            if (!cfg.ambilightEnabled) continue

            val lamps = configuredLamps(cfg)
            refreshEnvIfDue(now)
            refreshTrackedStatesIfDue(now, cfg, lamps)
            if (activeLights.isEmpty()) {
                mode = "waiting_lights_on"
                continue
            }

            val profile = AmbilightProfile.resolve(cfg)
            val analysis = SpatialFrameAnalyzer.analyze(frame.pixels, frame.width, frame.height)
            if (analysis.isBlackFrame) {
                if (blackSinceMs == 0L) blackSinceMs = now
                if (now - blackSinceMs >= 2_000L) {
                    val artColor = artworkResolver.resolve()
                    if (artColor != null) {
                        mode = "artwork_fallback"
                        pushArtworkFallback(cfg, lamps, profile, artColor, now)
                    } else {
                        mode = "drm_hold"
                    }
                }
                continue
            }
            blackSinceMs = 0L
            mode = "capturing"

            val targets = SpatialFrameAnalyzer.resolveTargets(
                analysis = analysis,
                lamps = lamps,
                brightnessEngine = brightnessEngine,
                dynamicBrightness = cfg.ambilightDynamicBrightness,
                nightModeActive = nightModeActive,
                nightMaxBrightnessPct = cfg.ambilightNightMaxBrightness,
                saturationBoost = profile.saturationBoost,
                warmthBias = cfg.ambilightWarmthBias,
                smoothing = profile.smoothing,
            )

            for (target in targets) {
                val id = target.spec.entityId
                if (activeLights[id] != true) continue
                val minInterval = if (target.spec.zone == de.faserf.ambilight.LampZone.BEHIND_TV) {
                    profile.segmentIntervalMs
                } else {
                    profile.wholeIntervalMs
                }
                val lastMs = lastSendMsByEntity[id] ?: 0L
                if (now - lastMs < minInterval) continue

                val rawRgb = RgbColor(target.rgb.r, target.rgb.g, target.rgb.b)
                val smoothFactor = (profile.smoothing + target.spec.distance.smoothingBonus).coerceIn(0f, 0.95f)
                val smoothed = smoothedRgbByEntity[id]?.let { ColorMath.ema(it, rawRgb, smoothFactor) } ?: rawRgb
                smoothedRgbByEntity[id] = smoothed

                val prevRgb = lastSentRgb[id]
                val prevBri = lastSentBrightness[id]
                val colorChanged = prevRgb == null || ColorMath.deltaE76(prevRgb, smoothed) >= profile.deltaE
                val briChanged = cfg.ambilightDynamicBrightness && target.spec.dynamicBrightness &&
                    brightnessEngine.shouldSend(prevBri, target.brightnessPct)

                if ((colorChanged || briChanged) && budget.canConsume(cfg.ambilightDailyBudget, 1)) {
                    val sendBri = if (cfg.ambilightDynamicBrightness || prevBri == null) {
                        target.brightnessPct.coerceAtLeast(target.spec.minBrightnessPct)
                    } else null
                    val ok = haClient.setColor(
                        entities = listOf(id),
                        color = smoothed,
                        transitionSeconds = profile.transitionSeconds,
                        brightnessPct = sendBri,
                    )
                    if (ok) {
                        lastSentRgb[id] = smoothed
                        if (sendBri != null) lastSentBrightness[id] = sendBri
                        lastSendMsByEntity[id] = now
                        lastUpdateMs = System.currentTimeMillis()
                        budget.record(1)
                    } else {
                        handleHaFailure()
                        break
                    }
                }
            }
        }
    }

    private suspend fun pushArtworkFallback(
        cfg: TuningConfig,
        lamps: List<SpatialLampSpec>,
        profile: ResolvedAmbilightProfile,
        artColor: RgbColor,
        now: Long,
    ) {
        val calibrated = ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(artColor, profile.saturationBoost), cfg.ambilightWarmthBias)
        for (lamp in lamps) {
            val id = lamp.entityId
            if (activeLights[id] != true) continue
            if (now - (lastSendMsByEntity[id] ?: 0L) < profile.wholeIntervalMs) continue
            val prev = lastSentRgb[id]
            if (prev != null && ColorMath.deltaE76(prev, calibrated) < profile.deltaE) continue
            val minSafeBri = lamp.minBrightnessPct.coerceAtLeast(1)
            if (haClient.setColor(listOf(id), calibrated, transitionSeconds = profile.transitionSeconds, brightnessPct = minSafeBri)) {
                lastSentRgb[id] = calibrated
                lastSentBrightness[id] = minSafeBri
                lastSendMsByEntity[id] = now
                lastUpdateMs = System.currentTimeMillis()
            } else {
                handleHaFailure()
                break
            }
        }
    }

    private suspend fun refreshEnvIfDue(now: Long) {
        if (now - lastEnvRefreshMs < ENV_REFRESH_INTERVAL_MS) return
        lastEnvRefreshMs = now
        nightModeActive = haClient.isSleepModeActive()
    }

    private suspend fun refreshTrackedStatesIfDue(now: Long, cfg: TuningConfig, lamps: List<SpatialLampSpec>) {
        if (now - lastStateRefreshMs < STATE_REFRESH_INTERVAL_MS) return
        lastStateRefreshMs = now
        val newlyOn = mutableListOf<String>()
        for (lamp in lamps) {
            val id = lamp.entityId
            val live = haClient.getState(id, quiet404 = true) ?: continue
            val wasActive = activeLights[id] == true
            if (wasActive && !live.isOn) {
                activeLights.remove(id)
                lastSentRgb.remove(id)
                lastSentBrightness.remove(id)
                smoothedRgbByEntity.remove(id)
                brightnessEngine.resetEntity(id)
                FaserfLogger.i("Ambilight", "Light $id turned OFF externally — leaving OFF")
            } else if (!wasActive && live.isOn) {
                snapshots.putIfAbsent(id, live)
                activeLights[id] = true
                newlyOn.add(id)
                FaserfLogger.i("Ambilight", "Light $id turned ON mid-session — adopted into Ambilight")
            }
        }
        if (newlyOn.isNotEmpty()) {
            pauseAdaptiveLighting(cfg, lamps, newlyOn, manualControl = true)
        }
    }

    private fun handleHaFailure() {
        lastError = haClient.lastError
        backoffUntilMs = SystemClock.elapsedRealtime() + 6_000L
    }

    fun setMusicPalette(dominant: Int, vibrant: Int) {
        if (active || calibrating || ScreenCaptureService.running || SystemClock.elapsedRealtime() < backoffUntilMs) return
        scope.launch {
            musicSync.push(dominant, vibrant, tuningStore.current) { active || calibrating || ScreenCaptureService.running }
                ?.let { ts -> lastUpdateMs = ts; mode = "cover_music" }
        }
    }

    fun restoreAndPause() {
        scope.launch {
            stopAndRestore("manual_restore")
            tuningStore.update { it.copy(ambilightEnabled = false) }
        }
    }

    private suspend fun stopAndRestore(reason: String) {
        active = false
        workerJob?.cancel()
        workerJob = null
        ScreenCaptureService.stop(appContext)
        mode = "restoring"
        val cfg = tuningStore.current
        val lamps = configuredLamps(cfg)
        val toRestore = snapshots.values.toList()
        for (snap in toRestore) haClient.restore(snap)
        pauseAdaptiveLighting(cfg, lamps, toRestore.map { it.entityId }, manualControl = false)
        haClient.setInputBoolean(HA_AMBI_HELPER, turnOn = false)
        snapshots.clear()
        activeLights.clear()
        lastSentRgb.clear()
        lastSentBrightness.clear()
        lastSendMsByEntity.clear()
        smoothedRgbByEntity.clear()
        brightnessEngine.reset()
        mode = "off"
        FaserfLogger.i("Ambilight", "Stopped & restored ${toRestore.size} light snapshots ($reason)")
    }

    fun startCalibration() {
        if (calibrating) return
        calibrating = true
        calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                val lamps = configuredLamps(tuningStore.current)
                val saved = lamps.mapNotNull { haClient.getState(it.entityId, quiet404 = true) }
                mode = "calibrating"
                val red = RgbColor(255, 0, 0)
                val dimWhite = RgbColor(60, 60, 60)
                for (i in lamps.indices) {
                    val lamp = lamps[i]
                    FaserfLogger.i("Ambilight", "Calibrating lamp ${i + 1}/${lamps.size}: ${lamp.label} (${lamp.zone.label}/${lamp.distance.label})")
                    lamps.forEachIndexed { idx, other ->
                        if (idx != i) haClient.setColor(listOf(other.entityId), dimWhite, brightnessPct = other.minBrightnessPct)
                    }
                    haClient.setColor(listOf(lamp.entityId), red, brightnessPct = lamp.maxBrightnessPct.coerceAtLeast(lamp.minBrightnessPct))
                    delay(2_500L)
                }
                for (snap in saved) haClient.restore(snap)
            } finally {
                calibrating = false
                if (!active) mode = "off"
            }
        }
    }

    fun status(): JSONObject {
        val cfg = tuningStore.current
        val profile = AmbilightProfile.resolve(cfg)
        val controller = when {
            calibrating -> "Calibration"
            active -> "Ambilight (${profile.label} · ${cfg.ambilightRoomProfile})"
            mode == "cover_music" -> "Cover Art (Calm)"
            else -> "Idle / HA Controlled"
        }
        return JSONObject()
            .put("ok", true)
            .put("enabled", cfg.ambilightEnabled)
            .put("room_profile", cfg.ambilightRoomProfile)
            .put("dynamic_brightness", cfg.ambilightDynamicBrightness)
            .put("night_max_brightness", cfg.ambilightNightMaxBrightness)
            .put("night_mode_active", nightModeActive)
            .put("profile", profile.id)
            .put("controller", controller)
            .put("running", ScreenCaptureService.running && active)
            .put("calibrating", calibrating)
            .put("mode", mode)
            .put("budget_used", budget.used())
            .put("budget_remaining", budget.remaining(cfg.ambilightDailyBudget))
            .put("budget_daily", cfg.ambilightDailyBudget)
            .put("active_lights", activeLights.size)
            .put("last_update_ms", lastUpdateMs)
            .put("last_error", lastError.ifBlank { haClient.lastError })
    }

    companion object {
        internal const val STATE_REFRESH_INTERVAL_MS = 10_000L
        private const val ENV_REFRESH_INTERVAL_MS = 60_000L
        const val HA_AMBI_HELPER = "input_boolean.launcher_ambilight_active"
    }
}
