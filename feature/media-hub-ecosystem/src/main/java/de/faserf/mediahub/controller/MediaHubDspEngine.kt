// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import de.faserf.mediacore.engine.AudioOutputPath
import de.faserf.mediacore.engine.AudioOutputPolicy
import de.faserf.mediacore.engine.AudioOutputRoute as CoreAudioOutputRoute
import de.faserf.mediacore.engine.AudioPipelineContext
import de.faserf.mediacore.engine.AudioPipelineDecision
import de.faserf.mediacore.engine.AutoEqDatabase
import de.faserf.mediacore.engine.AutoEqProfile
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.DeviceAudioProfile
import de.faserf.mediacore.engine.DspScenePreset
import de.faserf.mediacore.engine.DspScenePresets
import de.faserf.mediacore.engine.EqBand
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.KaraokeRouter
import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.PauseWhenMutedPolicy
import de.faserf.mediacore.engine.PerDeviceProfileRouter
import de.faserf.mediacore.engine.SleepTimerEngine
import de.faserf.mediacore.engine.SoftKneeLimiter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Process-wide capability holder for optional ONNX Runtime vocal stem separation.
 * - `tvOnly` builds bind [NoOpOnnxAudioSeparation] (ZERO ONNX classes or `.so` bloat).
 * - `fullFleet` smartphone builds may register an ONNX implementation via [install].
 */
object OnnxAudioSeparationProvider {
    @Volatile
    private var active: OnnxAudioSeparationCapability = NoOpOnnxAudioSeparation

    fun current(): OnnxAudioSeparationCapability = active

    fun install(capability: OnnxAudioSeparationCapability) {
        active = capability
    }

    fun resetToNoOp() {
        active = NoOpOnnxAudioSeparation
    }

    fun resolveMode(requested: KaraokeMode): KaraokeMode =
        KaraokeRouter.resolveEffectiveMode(requested, active)
}

/**
 * Centralized DSP preset catalog, custom 10-band EQ JSON codec, AutoEq lookup,
 * per-device profile router, Bit-Perfect/Offload policy, Soft-Knee limiter,
 * Pause-When-Muted guard, and Sleep Timer engine.
 */
object MediaHubDspEngine {
    val EQ_PRESETS: List<EqPreset> = listOf(
        BiquadFilterMath.flat10Band(),
        buildEqPreset("Bass Boost", doubleArrayOf(5.0, 4.0, 2.5, 0.5, 0.0, 0.0, 0.0, 0.5, 1.0, 1.5)),
        buildEqPreset("Vocal", doubleArrayOf(-2.0, -1.0, 1.0, 3.0, 4.0, 3.0, 1.5, 0.0, -1.0, -1.5)),
        buildEqPreset("Acoustic", doubleArrayOf(2.0, 1.5, 1.0, 0.0, 1.0, 2.0, 2.5, 2.0, 1.0, 0.5)),
        buildEqPreset("Late Night", doubleArrayOf(-3.0, -2.0, 0.0, 1.5, 2.0, 1.5, 0.0, -1.5, -2.5, -3.5)),
    )

    val DSP_SCENES: List<DspScenePreset> = DspScenePresets.ALL
    val AUTO_EQ_PROFILES: List<AutoEqProfile> = AutoEqDatabase.STARTER_PROFILES

    val profileRouter = PerDeviceProfileRouter().apply {
        putRouteProfile(DeviceAudioProfile(route = CoreAudioOutputRoute.USB_DAC, bitPerfectPreferred = true, offloadAllowed = false))
        putRouteProfile(DeviceAudioProfile(route = CoreAudioOutputRoute.BLUETOOTH_A2DP, scenePresetId = "flat", offloadAllowed = true))
        putRouteProfile(DeviceAudioProfile(route = CoreAudioOutputRoute.HDMI_ARC, scenePresetId = "hall", offloadAllowed = true))
        putRouteProfile(DeviceAudioProfile(route = CoreAudioOutputRoute.PHONE_SPEAKER, scenePresetId = "vocal_presence", offloadAllowed = false))
    }

    val softKneeLimiter = SoftKneeLimiter()
    val pauseWhenMutedPolicy = PauseWhenMutedPolicy(enabled = true, debounceMs = 1_500L)
    val sleepTimerEngine = SleepTimerEngine(fadeWindowMs = 15_000L)

    fun mapRoute(route: AudioOutputRoute): CoreAudioOutputRoute = when (route) {
        AudioOutputRoute.USB_DAC -> CoreAudioOutputRoute.USB_DAC
        AudioOutputRoute.WIRED -> CoreAudioOutputRoute.WIRED_HEADSET
        AudioOutputRoute.BLUETOOTH -> CoreAudioOutputRoute.BLUETOOTH_A2DP
        AudioOutputRoute.HDMI_TV -> CoreAudioOutputRoute.HDMI_ARC
        AudioOutputRoute.SPEAKER -> CoreAudioOutputRoute.PHONE_SPEAKER
    }

    fun decideOutputPipeline(
        context: Context,
        eqActive: Boolean,
        dspSceneId: String,
        karaokeMode: KaraokeMode,
        crossfadeActive: Boolean,
        bitPerfectRequested: Boolean,
        offloadRequested: Boolean,
        bitDepth: Int = 16,
    ): AudioPipelineDecision {
        val route = mapRoute(PerDeviceAudioProfileStore.detectActiveRoute(context))
        return AudioOutputPolicy.decide(
            AudioPipelineContext(
                route = route,
                bitDepth = bitDepth,
                dspEffectsActive = dspSceneId.isNotBlank() && !dspSceneId.equals("flat", ignoreCase = true),
                eqActive = eqActive,
                karaokeMode = karaokeMode,
                crossfadeActive = crossfadeActive,
                bitPerfectRequested = bitPerfectRequested,
                offloadRequested = offloadRequested,
            ),
        )
    }

    fun resolveEqPreset(
        presetName: String,
        gainsJson: String,
        preampDb: Double = 0.0,
        dspSceneId: String = "",
        autoEqId: String = "",
    ): EqPreset {
        if (autoEqId.isNotBlank()) {
            AutoEqDatabase.findById(autoEqId)?.let { return it.eqPreset }
        }
        if (gainsJson.isNotBlank() && (presetName.equals("Custom", ignoreCase = true) || presetName.isBlank())) {
            decodeEqPreset(presetName.ifBlank { "Custom" }, gainsJson, preampDb)?.let { return it }
        }
        if (gainsJson.isNotBlank()) {
            decodeEqPreset(presetName, gainsJson, preampDb)?.let { return it }
        }
        if (dspSceneId.isNotBlank()) {
            DspScenePresets.byId(dspSceneId)?.let { return it.toEqPreset() }
        }
        EQ_PRESETS.firstOrNull { it.name.equals(presetName, ignoreCase = true) }?.let { return it }
        DSP_SCENES.firstOrNull { it.name.equals(presetName, ignoreCase = true) }?.let { return it.toEqPreset() }
        return BiquadFilterMath.flat10Band()
    }

    fun encodeEqGainsJson(preset: EqPreset): String {
        val arr = JSONArray()
        preset.bands.take(10).forEach { arr.put(it.gainDb.coerceIn(-15.0, 15.0)) }
        return arr.toString()
    }

    fun decodeEqPreset(name: String, gainsJson: String, preampDb: Double = 0.0): EqPreset? =
        runCatching {
            val arr = JSONArray(gainsJson)
            val gains = DoubleArray(BiquadFilterMath.ISO_10_BAND_HZ.size) { idx ->
                arr.optDouble(idx, 0.0).coerceIn(-15.0, 15.0)
            }
            EqPreset(
                name = name.ifBlank { "Custom" },
                preampDb = preampDb.coerceIn(-18.0, 6.0),
                bands = BiquadFilterMath.ISO_10_BAND_HZ.mapIndexed { idx, freq ->
                    EqBand(freqHz = freq, gainDb = gains[idx])
                },
            )
        }.getOrNull()

    fun isBitPerfectDecision(decision: AudioPipelineDecision): Boolean =
        decision.path == AudioOutputPath.BIT_PERFECT_USB_BYPASS

    fun findSceneById(id: String): DspScenePreset? = DspScenePresets.byId(id)

    fun searchAutoEq(query: String): List<AutoEqProfile> = AutoEqDatabase.search(query)

    fun formatKaraokeLabel(mode: KaraokeMode): String = when (mode) {
        KaraokeMode.OFF -> "Off"
        KaraokeMode.MID_SIDE_DSP -> "Mid-Side DSP"
        KaraokeMode.ONNX_STUDIO_FULL_FLEET -> "ONNX Studio"
    }

    fun applyVocalSuppressionIfNeeded(interleavedStereo: FloatArray, mode: KaraokeMode, strength: Float = 0.85f) {
        val eff = OnnxAudioSeparationProvider.resolveMode(mode)
        when (eff) {
            KaraokeMode.OFF -> Unit
            KaraokeMode.MID_SIDE_DSP -> KaraokeRouter.applyMidSideVocalSuppression(interleavedStereo, strength)
            KaraokeMode.ONNX_STUDIO_FULL_FLEET -> {
                val cap = OnnxAudioSeparationProvider.current()
                val out = cap.separateInterleavedStereo(
                    pcm = interleavedStereo,
                    sampleRateHz = 48_000,
                    mix = de.faserf.mediacore.engine.StemMixLevels(vocalsGain = (1f - strength).coerceIn(0f, 1f)),
                )
                out.copyInto(interleavedStereo, endIndex = minOf(out.size, interleavedStereo.size))
            }
        }
    }

    fun toConfigSummaryJson(cfg: AudioLabDspConfig): JSONObject = JSONObject()
        .put("scene", cfg.dspSceneId)
        .put("auto_eq", cfg.autoEqProfileId)
        .put("karaoke", cfg.karaokeMode.name)
        .put("bit_perfect", cfg.bitPerfectUsb)
        .put("offload", cfg.hardwareOffload)
        .put("limiter", cfg.softLimiterEnabled)
}
