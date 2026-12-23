package app.flick.tv.ambilight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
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

/**
 * Opt-in screen-to-HA Ambilight sync: snapshots ON lights only, EMA + ΔE gate, budget guard,
 * media artwork fallback on black/DRM frames, and lossless restore on standby/disable.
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
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val frameChannel = Channel<CapturedFrame>(capacity = Channel.CONFLATED)

    private val snapshots = ConcurrentHashMap<String, LightSnapshot>()
    private val lastSent = ConcurrentHashMap<String, RgbColor>()
    private var smoothedSegments: List<RgbColor> = emptyList()
    private var smoothedDominant: RgbColor? = null

    @Volatile private var active = false
    @Volatile private var calibrating = false
    @Volatile private var mode = "off"
    @Volatile private var lastUpdateMs = 0L
    @Volatile private var lastSegmentSendMs = 0L
    @Volatile private var lastWholeSendMs = 0L
    @Volatile private var blackSinceMs = 0L
    @Volatile private var backoffUntilMs = 0L
    @Volatile private var lastStateRefreshMs = 0L
    @Volatile private var lastError = ""
    private var consecutiveWholeChanges = 0
    private var consecutiveSegChanges = 0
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
                    if (tuningStore.current.ambilightEnabled) {
                        scope.launch { startSync() }
                    }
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

    private suspend fun startSync() {
        val cfg = tuningStore.current
        if (!cfg.ambilightEnabled || active) return
        active = true
        mode = "starting"
        lastError = ""
        snapshots.clear()
        lastSent.clear()
        smoothedSegments = emptyList()
        smoothedDominant = null
        blackSinceMs = 0L
        lastStateRefreshMs = SystemClock.elapsedRealtime()

        val primaryEntities = (cfg.wholeEntityList() + cfg.ambilightParentEntity)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        for (entity in primaryEntities) {
            haClient.getState(entity)?.let { snap -> snapshots[entity] = snap }
        }
        val segmentEntities = cfg.segmentEntityList().map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (segmentEntities.isNotEmpty()) {
            val probe = haClient.getState(segmentEntities.first(), quiet404 = true)
            if (probe != null) {
                snapshots[segmentEntities.first()] = probe
                for (entity in segmentEntities.drop(1)) {
                    haClient.getState(entity, quiet404 = true)?.let { snap -> snapshots[entity] = snap }
                }
            } else {
                FaserfLogger.i("Ambilight", "Segment entities unavailable — using smooth whole-strip mode")
            }
        }
        val onCount = snapshots.values.count { it.isOn }
        FaserfLogger.i("Ambilight", "Snapshot captured: ${snapshots.size} entities, $onCount currently ON")
        if (onCount == 0) {
            mode = "waiting_lights_on"
        } else {
            mode = "capturing"
            val onLights = snapshots.values.filter { it.isOn }.map { it.entityId }
            haClient.setAdaptiveLightingManualControl(AL_SWITCH_WOHNZIMMER, onLights, manualControl = true)
            if (snapshots[cfg.ambilightParentEntity]?.isOn == true && cfg.ambilightParentEntity == "light.fernseher_leds") {
                haClient.setSwitch(DREAMVIEW_SWITCH, turnOn = false)
            }
        }

        val isPhone = de.faserf.common.DeviceModeHelper.isPhoneMode(appContext, ecosystemStore.current.formFactorOverride)
        if (!isPhone && onCount > 0 && !ScreenCaptureService.running) {
            CapturePermissionActivity.launch(appContext)
        }
        workerJob?.cancel()
        workerJob = scope.launch { processLoop() }
    }

    private suspend fun processLoop() {
        for (frame in frameChannel) {
            if (!active || calibrating) continue
            val now = SystemClock.elapsedRealtime()
            if (now < backoffUntilMs) continue
            val cfg = tuningStore.current
            if (!cfg.ambilightEnabled) continue

            // Re-verify live HA power state periodically so lights turned off externally
            // (by user or HA automation) are never forced back ON by Ambilight.
            refreshTrackedStatesIfDue(now)
            if (snapshots.values.none { it.isOn }) {
                mode = "waiting_lights_on"
                continue
            }

            val layout = AmbilightLayoutSpec.parse(cfg.ambilightLayout)
            val segEntities = cfg.segmentEntityList()
            val analysis = FrameAnalyzer.analyze(
                pixels = frame.pixels,
                width = frame.width,
                height = frame.height,
                layout = layout,
                expectedSegments = segEntities.size.coerceAtLeast(layout.totalSegments),
            )

            val profile = AmbilightProfile.resolve(cfg)
            val warmth = cfg.ambilightWarmthBias
            if (analysis.isBlackFrame) {
                if (blackSinceMs == 0L) blackSinceMs = now
                if (now - blackSinceMs >= 2_000L) {
                    val artColor = artworkResolver.resolve()
                    if (artColor != null) {
                        mode = "artwork_fallback"
                        val calibrated = ColorMath.applyWarmWhiteBalance(
                            ColorMath.boostSaturation(artColor, profile.saturationBoost),
                            warmth,
                        )
                        sendWholeColorFallback(cfg, profile, calibrated, now)
                    } else {
                        mode = "drm_hold"
                    }
                }
                continue
            }
            blackSinceMs = 0L

            val boost = profile.saturationBoost
            val smooth = profile.smoothing
            val targetSegs = analysis.segmentColors.map {
                ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(it, boost), warmth)
            }
            smoothedSegments = if (smoothedSegments.size == targetSegs.size) {
                smoothedSegments.zip(targetSegs) { prev, cur -> ColorMath.ema(prev, cur, smooth) }
            } else {
                targetSegs
            }
            val targetDom = ColorMath.applyWarmWhiteBalance(
                ColorMath.boostSaturation(analysis.dominantColor, boost),
                warmth,
            )
            smoothedDominant = smoothedDominant?.let { ColorMath.ema(it, targetDom, smooth) } ?: targetDom

            val wholeEntities = cfg.wholeEntityList().filter { snapshots[it]?.isOn == true }
            if (wholeEntities.isNotEmpty() && now - lastWholeSendMs >= profile.wholeIntervalMs) {
                val dom = smoothedDominant ?: targetDom
                val changedWhole = wholeEntities.filter { ent ->
                    val prev = lastSent[ent]
                    prev == null || ColorMath.deltaE76(prev, dom) >= profile.deltaE
                }
                if (changedWhole.isNotEmpty()) {
                    consecutiveWholeChanges++
                    val isInitial = wholeEntities.any { lastSent[it] == null }
                    if (isInitial || consecutiveWholeChanges >= 2) {
                        val stillOnWhole = confirmStillOn(changedWhole, isInitial || now - lastWholeSendMs >= STATE_REFRESH_INTERVAL_MS)
                        if (stillOnWhole.isNotEmpty()) {
                            val ok = haClient.setColor(stillOnWhole, dom, transitionSeconds = profile.transitionSeconds)
                            if (ok) {
                                stillOnWhole.forEach { lastSent[it] = dom }
                                lastWholeSendMs = now
                                lastUpdateMs = System.currentTimeMillis()
                                consecutiveWholeChanges = 0
                            } else handleHaFailure()
                        } else consecutiveWholeChanges = 0
                    }
                } else consecutiveWholeChanges = 0
            }

            val activeSegs = segEntities.filter { snapshots[it]?.isOn == true }
            val parentOn = snapshots[cfg.ambilightParentEntity]?.isOn == true
            if ((activeSegs.isNotEmpty() || parentOn) && now - lastSegmentSendMs >= profile.segmentIntervalMs) {
                val useWholeStrip = activeSegs.isEmpty() && parentOn
                val effectiveMode = if (useWholeStrip) BudgetMode.WholeFallback else budget.mode(cfg.ambilightDailyBudget)
                when (effectiveMode) {
                    BudgetMode.Paused -> mode = "budget_paused"
                    BudgetMode.WholeFallback -> {
                        mode = if (useWholeStrip) "whole_smooth" else "budget_fallback"
                        if (parentOn && budget.canConsume(cfg.ambilightDailyBudget, 1)) {
                            val dom = smoothedDominant ?: targetDom
                            val prev = lastSent[cfg.ambilightParentEntity]
                            if (prev == null || ColorMath.deltaE76(prev, dom) >= profile.deltaE) {
                                consecutiveSegChanges++
                                if (prev == null || consecutiveSegChanges >= 2) {
                                    val stillOnParent = confirmStillOn(
                                        listOf(cfg.ambilightParentEntity),
                                        prev == null || now - lastSegmentSendMs >= STATE_REFRESH_INTERVAL_MS,
                                    )
                                    if (stillOnParent.isNotEmpty()) {
                                        if (haClient.setColor(stillOnParent, dom, transitionSeconds = profile.transitionSeconds)) {
                                            lastSent[cfg.ambilightParentEntity] = dom
                                            budget.record(1)
                                            lastSegmentSendMs = now
                                            lastUpdateMs = System.currentTimeMillis()
                                            consecutiveSegChanges = 0
                                        } else handleHaFailure()
                                    } else consecutiveSegChanges = 0
                                }
                            } else consecutiveSegChanges = 0
                        }
                    }
                    BudgetMode.FullSegments -> {
                        mode = "segments"
                        val alignedColors = segEntities.mapIndexedNotNull { idx, ent ->
                            if (snapshots[ent]?.isOn == true) smoothedSegments.getOrNull(idx) else null
                        }
                        val groups = SegmentPlanner.plan(
                            entities = activeSegs,
                            targetColors = alignedColors,
                            lastSent = lastSent,
                            deltaEThreshold = cfg.ambilightDeltaE,
                            mergeDeltaEThreshold = cfg.ambilightMergeDeltaE,
                        )
                        if (groups.isNotEmpty()) {
                            consecutiveSegChanges++
                            val isInitial = activeSegs.any { lastSent[it] == null }
                            if (isInitial || consecutiveSegChanges >= 2) {
                                var sentAny = false
                                for (group in groups) {
                                    val cost = group.entities.size
                                    if (!budget.canConsume(cfg.ambilightDailyBudget, cost)) break
                                    if (haClient.setColor(group.entities, group.color)) {
                                        group.entities.forEach { lastSent[it] = group.color }
                                        budget.record(cost)
                                        sentAny = true
                                    } else {
                                        handleHaFailure()
                                        break
                                    }
                                }
                                if (sentAny) {
                                    lastSegmentSendMs = now
                                    lastUpdateMs = System.currentTimeMillis()
                                    consecutiveSegChanges = 0
                                }
                            }
                        } else {
                            consecutiveSegChanges = 0
                        }
                    }
                }
            }
        }
    }

    private suspend fun sendWholeColorFallback(
        cfg: TuningConfig,
        profile: ResolvedAmbilightProfile,
        color: RgbColor,
        now: Long,
    ) {
        val targets = buildList {
            if (snapshots[cfg.ambilightParentEntity]?.isOn == true) add(cfg.ambilightParentEntity)
            addAll(cfg.wholeEntityList().filter { snapshots[it]?.isOn == true })
        }.distinct()
        if (targets.isEmpty() || now - lastWholeSendMs < profile.wholeIntervalMs) return
        val changed = targets.filter { ent ->
            val prev = lastSent[ent]
            prev == null || ColorMath.deltaE76(prev, color) >= profile.deltaE
        }
        if (changed.isEmpty()) return
        val stillOn = confirmStillOn(changed, now - lastWholeSendMs >= STATE_REFRESH_INTERVAL_MS)
        if (stillOn.isEmpty()) return
        if (haClient.setColor(stillOn, color, transitionSeconds = profile.transitionSeconds)) {
            stillOn.forEach { lastSent[it] = color }
            lastWholeSendMs = now
            lastUpdateMs = System.currentTimeMillis()
        } else {
            handleHaFailure()
        }
    }

    private suspend fun refreshTrackedStatesIfDue(now: Long) {
        if (now - lastStateRefreshMs < STATE_REFRESH_INTERVAL_MS) return
        lastStateRefreshMs = now
        val activeEntities = snapshots.entries.filter { it.value.isOn }.map { it.key }
        if (activeEntities.isEmpty()) return
        confirmStillOn(activeEntities, forceCheck = true)
    }

    private suspend fun confirmStillOn(entities: List<String>, forceCheck: Boolean): List<String> {
        if (!forceCheck) return entities.filter { snapshots[it]?.isOn == true }
        val kept = mutableListOf<String>()
        for (ent in entities) {
            val current = snapshots[ent] ?: continue
            if (!current.isOn) continue
            val live = haClient.getState(ent, quiet404 = ent.contains("_segment_"))
            if (live == null) {
                // Transient network error — keep snapshot without spamming turn_on on unknown state
                continue
            }
            if (!live.isOn) {
                snapshots[ent] = current.copy(isOn = false)
                lastSent.remove(ent)
                FaserfLogger.i("Ambilight", "Light $ent turned off externally — leaving it OFF for this session")
            } else {
                kept.add(ent)
            }
        }
        return kept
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
        val toRestore = snapshots.values.toList()
        for (snap in toRestore) {
            haClient.restore(snap)
        }
        snapshots.clear()
        lastSent.clear()
        mode = "off"
        FaserfLogger.i("Ambilight", "Stopped & restored ${toRestore.size} light snapshots ($reason)")
    }

    /** Sequentially lights each segment red for 3s so the user can verify physical placement. */
    fun startCalibration() {
        if (calibrating) return
        calibrating = true
        calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                val cfg = tuningStore.current
                val segments = cfg.segmentEntityList()
                val saved = segments.mapNotNull { haClient.getState(it) }
                mode = "calibrating"
                val red = RgbColor(255, 0, 0)
                val dimWhite = RgbColor(40, 40, 40)
                for (i in segments.indices) {
                    FaserfLogger.i("Ambilight", "Calibrating segment ${i + 1}/${segments.size}: ${segments[i]}")
                    val others = segments.filterIndexed { idx, _ -> idx != i }
                    if (others.isNotEmpty()) haClient.setColor(others, dimWhite)
                    haClient.setColor(listOf(segments[i]), red)
                    delay(3_000L)
                }
                for (snap in saved) haClient.restore(snap)
                FaserfLogger.i("Ambilight", "Calibration finished; restored ${saved.size} segments")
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
            active -> "Ambilight (${profile.label})"
            mode == "cover_music" -> "Cover Art (Calm)"
            else -> "Idle / HA Controlled"
        }
        return JSONObject()
            .put("ok", true)
            .put("enabled", cfg.ambilightEnabled)
            .put("profile", profile.id)
            .put("controller", controller)
            .put("running", ScreenCaptureService.running && active)
            .put("calibrating", calibrating)
            .put("mode", mode)
            .put("budget_used", budget.used())
            .put("budget_remaining", budget.remaining(cfg.ambilightDailyBudget))
            .put("budget_daily", cfg.ambilightDailyBudget)
            .put("active_lights", snapshots.values.count { it.isOn })
            .put("last_update_ms", lastUpdateMs)
            .put("last_error", lastError.ifBlank { haClient.lastError })
    }

    companion object {
        internal const val STATE_REFRESH_INTERVAL_MS = 10_000L
        private const val AL_SWITCH_WOHNZIMMER = "switch.adaptive_lighting_wohnzimmer"
        private const val DREAMVIEW_SWITCH = "switch.fernseher_leds_dreamview"
    }
}
