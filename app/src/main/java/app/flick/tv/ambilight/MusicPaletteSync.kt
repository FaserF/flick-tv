package app.flick.tv.ambilight

import android.os.SystemClock
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig

/**
 * Throttled, ΔE-gated Cover-Ambilight sync helper for music playback.
 * Never turns lights ON and never runs while screen-capture sync is active.
 */
internal class MusicPaletteSync(private val haClient: HaLightClient) {
    @Volatile private var lastSentMs = 0L
    @Volatile private var lastColor: RgbColor? = null

    fun reset() {
        lastColor = null
        lastSentMs = 0L
    }

    suspend fun push(
        dominantArgb: Int,
        vibrantArgb: Int,
        cfg: TuningConfig,
        isScreenSyncBusy: () -> Boolean,
    ): Long? {
        if (isScreenSyncBusy()) return null
        val now = SystemClock.elapsedRealtime()
        if (now - lastSentMs < MIN_INTERVAL_MS) return null
        val raw = pickColor(dominantArgb, vibrantArgb)
        val boosted = ColorMath.boostSaturation(raw, cfg.ambilightSaturationBoost)
        val prev = lastColor
        if (prev != null && ColorMath.deltaE76(prev, boosted) < cfg.ambilightDeltaE.coerceAtLeast(MIN_DELTA_E)) {
            return null
        }
        val candidates = (cfg.wholeEntityList() + cfg.ambilightParentEntity)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (candidates.isEmpty()) return null
        val onTargets = candidates.filter { entity ->
            haClient.getState(entity, quiet404 = true)?.isOn == true
        }
        if (onTargets.isEmpty()) return null
        val ok = haClient.setColor(onTargets, boosted, transitionSeconds = 1.4)
        if (!ok) {
            FaserfLogger.d("Ambilight", "Cover-Ambilight push skipped: ${haClient.lastError}")
            return null
        }
        lastColor = boosted
        lastSentMs = now
        return System.currentTimeMillis()
    }

    private fun pickColor(dominantArgb: Int, vibrantArgb: Int): RgbColor {
        val vib = argbToRgb(vibrantArgb)
        val dom = argbToRgb(dominantArgb)
        // Prefer vibrant when it has meaningful luminance; fall back to dominant.
        val vibLum = (vib.r * 299 + vib.g * 587 + vib.b * 114) / 1000
        return if (vibLum in 28..240) vib else dom
    }

    private fun argbToRgb(argb: Int): RgbColor = RgbColor(
        r = (argb shr 16) and 0xFF,
        g = (argb shr 8) and 0xFF,
        b = argb and 0xFF,
    )

    companion object {
        private const val MIN_INTERVAL_MS = 1_500L
        private const val MIN_DELTA_E = 6.0f
    }
}
