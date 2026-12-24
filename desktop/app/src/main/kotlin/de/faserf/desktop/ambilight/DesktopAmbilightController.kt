// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ambilight

import de.faserf.ambilight.ColorMathCore
import de.faserf.ambilight.DynamicBrightnessEngine
import de.faserf.ambilight.HaLightSnapshot
import de.faserf.ambilight.RgbColor
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialFrameAnalyzer
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

enum class DesktopCaptureMode(val id: String, val label: String) {
    ALWAYS("always", "Immer wenn aktiv"),
    MEDIA_ONLY("media_only", "Nur bei Media-Playback"),
    MANUAL("manual", "Manuell"),
    ;

    companion object {
        fun fromId(raw: String?): DesktopCaptureMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: MEDIA_ONLY
    }
}

data class DesktopAmbilightConfig(
    val enabled: Boolean = false,
    val roomProfile: String = RoomPresets.PROFILE_SCHLAFZIMMER,
    val lampsJson: String = "",
    val monitorIndex: Int = 0,
    val captureMode: DesktopCaptureMode = DesktopCaptureMode.MEDIA_ONLY,
    val dynamicBrightness: Boolean = true,
    val nightMaxBrightness: Int = 45,
    val autoTurnOnDark: Boolean = true,
    val intervalMs: Long = 2_000L,
    val deltaEThreshold: Float = 12f,
    val smoothing: Float = 0.65f,
    val warmthBias: Float = 0.2f,
    val saturationBoost: Float = 1.05f,
) {
    fun resolvedLamps(): List<SpatialLampSpec> = RoomPresets.resolveLamps(roomProfile, lampsJson)
}

/**
 * Windows Desktop Spatial Room Ambilight engine reusing `:core:ambilight-core`.
 * Default preset on Desktop is `schlafzimmer` (`light.stehlampe_schlafzimmer` + `light.yeelink_bslamp2_22e2_light`).
 */
class DesktopAmbilightController(
    private val haClient: SpatialHaLightClient,
    private val isMediaPlaying: () -> Boolean = { false },
    private val frameProvider: (Int) -> CapturedDesktopFrame? = WindowsScreenCapture::captureFrame,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val brightnessEngine = DynamicBrightnessEngine()
    private val snapshots = ConcurrentHashMap<String, HaLightSnapshot>()
    private val activeLights = ConcurrentHashMap<String, Boolean>()
    private val lastSentRgb = ConcurrentHashMap<String, RgbColor>()
    private val lastSentBri = ConcurrentHashMap<String, Int>()
    private val smoothedRgb = ConcurrentHashMap<String, RgbColor>()

    private val _config = MutableStateFlow(DesktopAmbilightConfig())
    val config: StateFlow<DesktopAmbilightConfig> = _config.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private var loopJob: Job? = null
    private var lastStateCheckMs = 0L

    fun updateConfig(next: DesktopAmbilightConfig) {
        _config.value = next
        if (next.enabled) start() else stopAndRestore()
    }

    fun start() {
        if (loopJob?.isActive == true) return
        _config.value = _config.value.copy(enabled = true)
        loopJob = scope.launch {
            runSession()
        }
    }

    fun stopAndRestore() {
        val wasRunning = loopJob != null || _active.value
        loopJob?.cancel()
        loopJob = null
        _active.value = false
        _config.value = _config.value.copy(enabled = false)
        if (!wasRunning) return
        scope.launch {
            val cfg = _config.value
            val toRestore = snapshots.values.toList()
            toRestore.forEach { haClient.restore(it) }
            val alSwitch = RoomPresets.defaultAdaptiveLightingSwitch(cfg.roomProfile)
            if (alSwitch.isNotBlank() && toRestore.isNotEmpty()) {
                haClient.setAdaptiveLightingManualControl(alSwitch, toRestore.map { it.entityId }, false)
            }
            haClient.setInputBoolean("input_boolean.launcher_ambilight_active", false)
            snapshots.clear()
            activeLights.clear()
            lastSentRgb.clear()
            lastSentBri.clear()
            smoothedRgb.clear()
            brightnessEngine.reset()
            DesktopLog.i(TAG) { "Stopped Desktop Ambilight & restored ${toRestore.size} lights" }
        }
    }

    /** Processes one frame synchronously (also used directly by unit tests). */
    suspend fun processFrameOnce(frame: CapturedDesktopFrame, nightModeActive: Boolean): Int {
        val cfg = _config.value
        val lamps = cfg.resolvedLamps().filter { it.enabled }
        val analysis = SpatialFrameAnalyzer.analyze(frame.pixels, frame.width, frame.height)
        val targets = SpatialFrameAnalyzer.resolveTargets(
            analysis = analysis,
            lamps = lamps,
            brightnessEngine = brightnessEngine,
            dynamicBrightness = cfg.dynamicBrightness,
            nightModeActive = nightModeActive,
            nightMaxBrightnessPct = cfg.nightMaxBrightness,
            saturationBoost = cfg.saturationBoost,
            warmthBias = cfg.warmthBias,
            smoothing = cfg.smoothing,
        )
        var updates = 0
        for (target in targets) {
            val id = target.spec.entityId
            if (activeLights[id] != true) continue
            val smooth = (cfg.smoothing + target.spec.distance.smoothingBonus).coerceIn(0f, 0.95f)
            val color = smoothedRgb[id]?.let { ColorMathCore.ema(it, target.rgb, smooth) } ?: target.rgb
            smoothedRgb[id] = color
            val prevRgb = lastSentRgb[id]
            val prevBri = lastSentBri[id]
            val colorChanged = prevRgb == null || ColorMathCore.deltaE76(prevRgb, color) >= cfg.deltaEThreshold
            val briChanged = cfg.dynamicBrightness && target.spec.dynamicBrightness &&
                brightnessEngine.shouldSend(prevBri, target.brightnessPct)
            if (colorChanged || briChanged) {
                val bri = target.brightnessPct.coerceAtLeast(target.spec.minBrightnessPct)
                if (haClient.setColorAndBrightness(id, color, bri, transitionSeconds = 1.5)) {
                    lastSentRgb[id] = color
                    lastSentBri[id] = bri
                    updates++
                }
            }
        }
        return updates
    }

    private suspend fun runSession() {
        _active.value = true
        val initialCfg = _config.value
        val lamps = initialCfg.resolvedLamps().filter { it.enabled }
        val dark = haClient.isDarkOutside()
        haClient.setInputBoolean("input_boolean.launcher_ambilight_active", true)
        for (lamp in lamps) {
            haClient.getLightState(lamp.entityId, quiet404 = true)?.let { snap ->
                snapshots[lamp.entityId] = snap
                if (snap.isOn) {
                    activeLights[lamp.entityId] = true
                } else if (initialCfg.autoTurnOnDark && dark) {
                    val startBri = lamp.minBrightnessPct.coerceIn(1, 100)
                    if (haClient.setColorAndBrightness(lamp.entityId, RgbColor(255, 200, 140), startBri, 2.0)) {
                        activeLights[lamp.entityId] = true
                        lastSentBri[lamp.entityId] = startBri
                    }
                }
            }
        }
        val alSwitch = RoomPresets.defaultAdaptiveLightingSwitch(initialCfg.roomProfile)
        if (alSwitch.isNotBlank() && activeLights.isNotEmpty()) {
            haClient.setAdaptiveLightingManualControl(alSwitch, activeLights.keys.toList(), true)
        }
        while (scope.isActive && _config.value.enabled) {
            val cfg = _config.value
            val shouldCapture = when (cfg.captureMode) {
                DesktopCaptureMode.ALWAYS, DesktopCaptureMode.MANUAL -> true
                DesktopCaptureMode.MEDIA_ONLY -> isMediaPlaying()
            }
            if (shouldCapture) {
                val now = System.currentTimeMillis()
                if (now - lastStateCheckMs >= 10_000L) {
                    lastStateCheckMs = now
                    refreshActiveLights(cfg)
                }
                val frame = frameProvider(cfg.monitorIndex)
                if (frame != null) {
                    processFrameOnce(frame, haClient.isSleepModeActive())
                }
            }
            delay(cfg.intervalMs.coerceAtLeast(500L))
        }
    }

    internal fun markActiveForTest(entityId: String) {
        activeLights[entityId] = true
    }

    private suspend fun refreshActiveLights(cfg: DesktopAmbilightConfig) {
        for (lamp in cfg.resolvedLamps().filter { it.enabled }) {
            val live = haClient.getLightState(lamp.entityId, quiet404 = true) ?: continue
            val wasActive = activeLights[lamp.entityId] == true
            if (wasActive && !live.isOn) {
                activeLights.remove(lamp.entityId)
                lastSentRgb.remove(lamp.entityId)
                lastSentBri.remove(lamp.entityId)
                smoothedRgb.remove(lamp.entityId)
                brightnessEngine.resetEntity(lamp.entityId)
            } else if (!wasActive && live.isOn) {
                snapshots.putIfAbsent(lamp.entityId, live)
                activeLights[lamp.entityId] = true
            }
        }
    }

    fun statusJson(): JSONObject {
        val cfg = _config.value
        return JSONObject()
            .put("ok", true)
            .put("enabled", cfg.enabled)
            .put("active", _active.value)
            .put("room_profile", cfg.roomProfile)
            .put("capture_mode", cfg.captureMode.id)
            .put("monitor_index", cfg.monitorIndex)
            .put("dynamic_brightness", cfg.dynamicBrightness)
            .put("night_max_brightness", cfg.nightMaxBrightness)
            .put("auto_turn_on_dark", cfg.autoTurnOnDark)
            .put("active_lights", activeLights.size)
            .put("lamps_json", cfg.lampsJson)
    }

    override fun close() {
        stopAndRestore()
    }

    companion object {
        private const val TAG = "DesktopAmbilight"
    }
}
