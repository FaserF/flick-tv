package de.faserf.mediahub.controller

import de.faserf.mediacore.engine.KaraokeMode

/**
 * Extended Audio Lab DSP configuration models for native Android Phone & TV parity.
 */
object AudioLabDefaults {
    val EQ_FREQUENCIES_HZ = listOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LUFS_TARGETS = listOf(-18, -14, -11)
}

data class EqBandGain(
    val frequencyHz: Float,
    val gainDb: Float,
    val q: Float = 1.4f,
)

data class AbLoopRange(
    val startMs: Long? = null,
    val endMs: Long? = null,
) {
    val isActive: Boolean
        get() = startMs != null && endMs != null && endMs > startMs

    fun loopJumpTarget(positionMs: Long): Long? {
        val start = startMs ?: return null
        val end = endMs ?: return null
        return if (end > start && positionMs >= end) start else null
    }
}

data class AudioLabDspConfig(
    val bands: List<EqBandGain> = AudioLabDefaults.EQ_FREQUENCIES_HZ.map { EqBandGain(it, 0f) },
    val reverbMix: Float = 0f,
    val crossfeed: Float = 0f,
    val stereoWidth: Float = 1f,
    val vocalSuppress: Boolean = false,
    val karaokeMode: KaraokeMode = KaraokeMode.OFF,
    val dspSceneId: String = "flat",
    val autoEqProfileId: String = "",
    val bitPerfectUsb: Boolean = false,
    val hardwareOffload: Boolean = false,
    val softLimiterEnabled: Boolean = true,
    val pauseWhenMuted: Boolean = true,
    val lufsTarget: Int = -14,
    val pitchSemitones: Float = 0f,
    val speedRate: Float = 1f,
    val linkPitchSpeed: Boolean = false,
    val sponsorBlockEnabled: Boolean = true,
    val abLoop: AbLoopRange = AbLoopRange(),
) {
    fun withBandGain(index: Int, gainDb: Float): AudioLabDspConfig {
        val clamped = gainDb.coerceIn(-12f, 12f)
        return copy(bands = bands.mapIndexed { i, b -> if (i == index) b.copy(gainDb = clamped) else b })
    }
}

/**
 * Pure-Kotlin Mid-Side karaoke vocal suppression processor (`L' = (L-R)*width`, `R' = (R-L)*width`).
 */
object MidSideVocalProcessor {
    fun applyFrame(left: Float, right: Float, vocalSuppress: Boolean, stereoWidth: Float = 1f): Pair<Float, Float> {
        val w = stereoWidth.coerceIn(0f, 2f)
        val mid = 0.5f * (left + right)
        val side = 0.5f * (left - right) * w
        val effMid = if (vocalSuppress) 0f else mid
        val outL = (effMid + side).coerceIn(-1f, 1f)
        val outR = (effMid - side).coerceIn(-1f, 1f)
        return outL to outR
    }
}

/**
 * Smooth Together Mode drift correction helper (0.99..1.01 speed nudge before hard seek).
 */
object TogetherDriftMath {
    data class DriftAction(val speedMultiplier: Float, val hardSeek: Boolean)

    fun compute(driftMs: Long, deadzoneMs: Long = 25L, hardSeekThresholdMs: Long = 350L): DriftAction {
        val absDrift = kotlin.math.abs(driftMs)
        if (absDrift <= deadzoneMs) return DriftAction(1.0f, false)
        if (absDrift > hardSeekThresholdMs) return DriftAction(1.0f, true)
        val delta = (driftMs.toFloat() / hardSeekThresholdMs.toFloat() * 0.01f).coerceIn(-0.01f, 0.01f)
        return DriftAction(1.0f + delta, false)
    }
}
