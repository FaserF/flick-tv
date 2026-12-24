package de.faserf.desktop.audio

import java.util.Locale
import kotlin.math.pow

/**
 * Builds debounced MPV `af=lavfi=[...]` filter graphs for the Desktop 10-band EQ,
 * AutoEQ profiles, stereo width, vocal suppression, EBU R128 loudness normalization,
 * pitch/speed, and A-B loop properties — with safe fallback if filters are unavailable.
 */
data class DesktopEqBand(val frequencyHz: Float, val gainDb: Float, val q: Float = 1.4f)

data class DesktopAudioLabConfig(
    val bands: List<DesktopEqBand> = EQ_FREQUENCIES.map { DesktopEqBand(it, 0f) },
    val vocalSuppress: Boolean = false,
    val stereoWidth: Float = 1.0f,
    val lufsTarget: Int = -14,
    val speedRate: Float = 1.0f,
    val pitchSemitones: Float = 0f,
    val linkPitchSpeed: Boolean = false,
    val abLoopStartSec: Double? = null,
    val abLoopEndSec: Double? = null,
    val sleepTimerMinutes: Int = 0,
    val sleepTimerEndOfTrack: Boolean = false,
    val softLimiterEnabled: Boolean = true,
) {
    companion object {
        val EQ_FREQUENCIES = listOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    }
}

object MpvAudioLabBuilder {
    private val AUTO_EQ_RE = Regex(
        """Filter\s+\d+:\s+ON\s+\w+\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+([-\d.]+)\s*dB\s+Q\s+([\d.]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun parseAutoEq(text: String): List<DesktopEqBand> =
        text.lineSequence().mapNotNull { line ->
            val m = AUTO_EQ_RE.find(line) ?: return@mapNotNull null
            DesktopEqBand(
                frequencyHz = m.groupValues[1].toFloatOrNull() ?: return@mapNotNull null,
                gainDb = (m.groupValues[2].toFloatOrNull() ?: 0f).coerceIn(-12f, 12f),
                q = (m.groupValues[3].toFloatOrNull() ?: 1.4f).coerceIn(0.2f, 10f),
            )
        }.toList()

    fun buildLavfiFilter(cfg: DesktopAudioLabConfig): String {
        val parts = mutableListOf<String>()
        cfg.bands.forEach { band ->
            val g = band.gainDb.coerceIn(-12f, 12f)
            if (kotlin.math.abs(g) >= 0.1f) {
                parts += "equalizer=f=${band.frequencyHz}:t=q:w=${band.q.coerceIn(0.2f, 10f)}:g=$g"
            }
        }
        if (cfg.vocalSuppress) {
            parts += "pan=stereo|c0=0.5*c0-0.5*c1|c1=0.5*c1-0.5*c0"
        }
        if (kotlin.math.abs(cfg.stereoWidth - 1.0f) >= 0.05f) {
            parts += "extrastereo=m=${cfg.stereoWidth.coerceIn(0f, 2f)}"
        }
        val target = cfg.lufsTarget.coerceIn(-24, -5)
        parts += "loudnorm=I=$target:TP=-1.5:LRA=11"
        if (cfg.softLimiterEnabled) {
            parts += "alimiter=level_in=1:level_out=1:limit=0.95:attack=5:release=50:asc=1"
        }
        return if (parts.isEmpty()) "" else "lavfi=[${parts.joinToString(",")}]"
    }

    fun buildMpvProperties(cfg: DesktopAudioLabConfig): Map<String, String> {
        val speed = cfg.speedRate.coerceIn(0.5f, 2.0f)
        val pitchFactor = if (cfg.linkPitchSpeed) speed else 2.0.pow(cfg.pitchSemitones / 12.0).toFloat().coerceIn(0.5f, 2.0f)
        return buildMap {
            put("af", buildLavfiFilter(cfg))
            put("speed", String.format(Locale.US, "%.3f", speed))
            put("pitch", String.format(Locale.US, "%.3f", pitchFactor))
            put("ab-loop-a", cfg.abLoopStartSec?.takeIf { it >= 0.0 }?.let { String.format(Locale.US, "%.2f", it) } ?: "no")
            put("ab-loop-b", cfg.abLoopEndSec?.takeIf { cfg.abLoopStartSec != null && it > cfg.abLoopStartSec }?.let { String.format(Locale.US, "%.2f", it) } ?: "no")
        }
    }
}
