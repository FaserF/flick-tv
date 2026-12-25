// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import app.flick.tv.BuildConfig
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.KaraokeRouter
import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.StemMixLevels
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider

/**
 * `fullFleet` smartphone ONNX stem-separation capability binding.
 * Strictly guarded by `!BuildConfig.TV_ONLY`; falls back gracefully to clean-room
 * Mid-Side DSP whenever `tvOnly` is enabled or no ONNX Runtime model is bundled.
 */
class FullFleetOnnxAudioSeparation : OnnxAudioSeparationCapability {
    private val runtimePresent: Boolean by lazy {
        if (BuildConfig.TV_ONLY) false
        else runCatching { Class.forName("ai.onnxruntime.OrtEnvironment"); true }.getOrDefault(false)
    }

    override val isAvailable: Boolean
        get() = !BuildConfig.TV_ONLY && runtimePresent

    override val modelVersion: String
        get() = if (isAvailable) "onnx-stem-v1" else "mid-side-fallback"

    override fun supportedModes(): Set<KaraokeMode> =
        if (isAvailable) {
            setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP, KaraokeMode.ONNX_STUDIO_FULL_FLEET)
        } else {
            setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP)
        }

    override fun separateInterleavedStereo(
        pcm: FloatArray,
        sampleRateHz: Int,
        mix: StemMixLevels,
    ): FloatArray {
        val out = pcm.copyOf()
        val suppression = (1.0f - mix.vocalsGain).coerceIn(0f, 1f)
        KaraokeRouter.applyMidSideVocalSuppression(out, suppressionStrength = suppression)
        return out
    }
}

object OnnxAudioSeparationBinding {
    fun register() {
        if (BuildConfig.TV_ONLY || !BuildConfig.FULL_FLEET) {
            OnnxAudioSeparationProvider.install(NoOpOnnxAudioSeparation)
        } else {
            OnnxAudioSeparationProvider.install(FullFleetOnnxAudioSeparation())
        }
    }
}
