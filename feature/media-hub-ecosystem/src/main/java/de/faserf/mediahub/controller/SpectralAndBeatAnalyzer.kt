package de.faserf.mediahub.controller

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpectralVerdict(val label: String) {
    HIGH_RES_VERIFIED("Hi-Res Verified"),
    LOSSLESS_VERIFIED("22kHz+ Lossless Verified"),
    UPSAMPLED_LOSSY_WARNING("16kHz Shelf — Lossy Warning"),
    UNKNOWN("Signal Path Ready"),
}

data class SpectralReport(
    val cutoffHz: Int,
    val verdict: SpectralVerdict,
    val codec: String = "FLAC",
    val sampleRateHz: Int = 44100,
)

/**
 * Classifies FFT magnitude bins for lossless verification and holds beat-reactive spectrum bars.
 */
object SpectralAndBeatAnalyzer {
    private val _bars = MutableStateFlow(FloatArray(16))
    val bars: StateFlow<FloatArray> = _bars.asStateFlow()

    fun classifyShelf(magnitudesDb: FloatArray, sampleRateHz: Int, noiseFloorDb: Float = -82f): SpectralReport {
        if (magnitudesDb.isEmpty() || sampleRateHz <= 0) {
            return SpectralReport(0, SpectralVerdict.UNKNOWN, sampleRateHz = sampleRateHz)
        }
        val nyquist = sampleRateHz / 2f
        val binHz = nyquist / magnitudesDb.size.toFloat()
        var highest = 0
        for (i in magnitudesDb.indices.reversed()) {
            if (magnitudesDb[i] > noiseFloorDb) {
                highest = i
                break
            }
        }
        val cutoff = (highest * binHz).toInt()
        val verdict = when {
            cutoff >= 21_500 && nyquist > 24_000f -> SpectralVerdict.HIGH_RES_VERIFIED
            cutoff >= 21_500 -> SpectralVerdict.LOSSLESS_VERIFIED
            cutoff in 1..17_200 -> SpectralVerdict.UPSAMPLED_LOSSY_WARNING
            else -> SpectralVerdict.UNKNOWN
        }
        return SpectralReport(cutoff, verdict, sampleRateHz = sampleRateHz)
    }

    fun updateBarsFromPcm(samples: ShortArray, barCount: Int = 16) {
        if (samples.isEmpty() || barCount <= 0) return
        val out = FloatArray(barCount)
        val step = (samples.size / barCount).coerceAtLeast(1)
        for (b in 0 until barCount) {
            val start = b * step
            val end = (start + step).coerceAtMost(samples.size)
            var sum = 0f
            for (i in start until end) {
                val s = kotlin.math.abs(samples[i].toFloat() / 32768f)
                sum += s
            }
            out[b] = (sum / (end - start).coerceAtLeast(1) * 2.4f).coerceIn(0.05f, 1f)
        }
        _bars.value = out
    }
}
