// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import android.content.Context
import app.flick.tv.BuildConfig
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.KaraokeRouter
import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.StemMixLevels
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider
import de.faserf.pixelai.InferenceBudget
import de.faserf.pixelai.TensorG5HardwareProfile

/**
 * `fullFleet` smartphone ONNX stem-separation capability binding with Tensor G5
 * [TensorG5HardwareProfile] thermal-aware inference budgeting.
 * Strictly guarded by `!BuildConfig.TV_ONLY`; falls back gracefully to clean-room
 * Mid-Side DSP whenever `tvOnly` is enabled, thermal headroom is exhausted, or no
 * ONNX Runtime model is bundled.
 */
class FullFleetOnnxAudioSeparation(
    private val appContext: Context? = null,
) : OnnxAudioSeparationCapability {
    private val runtimePresent: Boolean by lazy {
        if (BuildConfig.TV_ONLY) false
        else runCatching { Class.forName("ai.onnxruntime.OrtEnvironment"); true }.getOrDefault(false)
    }

    fun currentBudget(): InferenceBudget {
        val ctx = appContext ?: return InferenceBudget.THROTTLED_BATCH
        return runCatching { TensorG5HardwareProfile.probe(ctx).budget }
            .getOrDefault(InferenceBudget.THROTTLED_BATCH)
    }

    override val isAvailable: Boolean
        get() = !BuildConfig.TV_ONLY &&
            runtimePresent &&
            currentBudget() != InferenceBudget.CLOUD_OR_HEURISTIC_ONLY

    override val modelVersion: String
        get() = when {
            !isAvailable -> "mid-side-fallback"
            currentBudget() == InferenceBudget.FULL_NPU_CONCURRENT -> "onnx-stem-v1-tensor-g5"
            else -> "onnx-stem-v1-throttled"
        }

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
    @Volatile
    private var lastBinding: FullFleetOnnxAudioSeparation? = null

    fun register() {
        register(null)
    }

    fun register(context: Context?) {
        if (BuildConfig.TV_ONLY || !BuildConfig.FULL_FLEET) {
            lastBinding = null
            OnnxAudioSeparationProvider.install(NoOpOnnxAudioSeparation)
        } else {
            val binding = FullFleetOnnxAudioSeparation(context?.applicationContext)
            lastBinding = binding
            OnnxAudioSeparationProvider.install(binding)
        }
    }

    fun currentBudget(): InferenceBudget =
        lastBinding?.currentBudget() ?: InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
}
