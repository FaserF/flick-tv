// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.audio

import java.util.Locale
import kotlin.math.pow

/**
 * Builds debounced MPV `af=lavfi=[...]` filter graphs for the Desktop 10-band EQ,
 * 24 named FX scenes, AutoEQ profiles, stereo width, vocal suppression, EBU R128 loudness
 * normalization, pitch/speed, and A-B loop properties.
 */
data class DesktopEqBand(val frequencyHz: Float, val gainDb: Float, val q: Float = 1.4f)

data class DesktopDspScene(
    val id: String,
    val name: String,
    val gainsDb: List<Float>,
    val reverbWet: Float = 0f,
    val compressorEnabled: Boolean = false,
    val stereoWidth: Float = 1.0f,
    val monoFold: Boolean = false,
)

data class DesktopAudioLabConfig(
    val activeSceneId: String = "flat",
    val bands: List<DesktopEqBand> = EQ_FREQUENCIES.map { DesktopEqBand(it, 0f) },
    val vocalSuppress: Boolean = false,
    val stereoWidth: Float = 1.0f,
    val reverbWet: Float = 0.0f,
    val compressorEnabled: Boolean = false,
    val monoFold: Boolean = false,
    val lufsTarget: Int = -14,
    val speedRate: Float = 1.0f,
    val pitchSemitones: Float = 0f,
    val linkPitchSpeed: Boolean = false,
    val crossfadeSeconds: Int = 4,
    val gaplessEnabled: Boolean = true,
    val autoMixEnabled: Boolean = false,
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

/** 24 named DSP FX scenes mirroring `DspScenePresets` from `media-core`. */
object DesktopDspScenes {
    private val FLAT = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

    val ALL: List<DesktopDspScene> = listOf(
        DesktopDspScene("flat", "Flat", FLAT),
        DesktopDspScene("studio", "Studio", listOf(0.5f, 0.5f, 0f, 0f, 0f, 0.5f, 0.5f, 1f, 1f, 0.5f), 0.08f, true),
        DesktopDspScene("club", "Club", listOf(4.5f, 4f, 2.5f, 0.5f, -0.5f, 0.5f, 1.5f, 2.5f, 2f, 1.5f), 0.24f, true, 1.15f),
        DesktopDspScene("room", "Room", listOf(0.5f, 0.5f, 0f, 0f, 0f, 0f, 0f, -0.5f, -0.5f, -1f), 0.16f),
        DesktopDspScene("hall", "Hall", listOf(1f, 1f, 0.5f, 0f, 0f, 0.5f, 1f, 1f, 0.5f, 0f), 0.32f, false, 1.2f),
        DesktopDspScene("plate", "Plate", listOf(-0.5f, 0f, 0f, 0.5f, 1f, 1.5f, 1.5f, 1f, 0.5f, 0f), 0.22f),
        DesktopDspScene("cathedral", "Cathedral", listOf(1.5f, 1f, 0.5f, -0.5f, 0f, 0.5f, 1.5f, 2f, 1.5f, 1f), 0.45f, false, 1.35f),
        DesktopDspScene("bass_boost", "Bass Boost", listOf(6f, 5.5f, 3.5f, 1.5f, 0f, 0f, 0f, 0.5f, 0.5f, 0f), 0f, true),
        DesktopDspScene("vocal_presence", "Vocal Presence", listOf(-2f, -1.5f, -0.5f, 0.5f, 2f, 3.5f, 4f, 2.5f, 1f, 0f), 0f, true),
        DesktopDspScene("night", "Night", listOf(-3f, -2f, 0f, 1f, 1.5f, 1.5f, 1f, 0f, -1.5f, -2.5f), 0f, true),
        DesktopDspScene("warm_vinyl", "Warm Vinyl", listOf(2f, 2.5f, 2f, 1f, 0.5f, 0f, -1f, -2f, -3f, -4f), 0.06f, false, 0.92f),
        DesktopDspScene("concert", "Concert", listOf(2.5f, 2f, 1f, 0f, 0.5f, 1f, 2f, 2.5f, 2f, 1.5f), 0.28f, false, 1.25f),
        DesktopDspScene("live_arena", "Live Arena", listOf(3f, 2.5f, 1.5f, 0f, -0.5f, 1f, 2f, 3f, 2.5f, 1.5f), 0.36f, true, 1.3f),
        DesktopDspScene("wide_stereo", "Wide Stereo", listOf(0.5f, 0.5f, 0f, 0f, 0f, 0.5f, 1f, 1.5f, 1.5f, 1f), 0f, false, 1.55f),
        DesktopDspScene("crossfeed", "Crossfeed", FLAT, 0f, false, 0.85f),
        DesktopDspScene("spatial_8d", "8D Spatial", listOf(1f, 1f, 0.5f, 0f, 0f, 0.5f, 1f, 1.5f, 1.5f, 1f), 0.18f, false, 1.45f),
        DesktopDspScene("mono_fold", "Mono Fold", FLAT, 0f, false, 1.0f, monoFold = true),
        DesktopDspScene("lofi", "Lo-Fi", listOf(1.5f, 2f, 1f, 0.5f, 0f, -1f, -2.5f, -4f, -5.5f, -7f), 0.14f, true, 0.85f),
        DesktopDspScene("jazz", "Jazz", listOf(2f, 1.5f, 0.5f, 1f, -0.5f, -0.5f, 0.5f, 1.5f, 2f, 1.5f), 0.12f),
        DesktopDspScene("rock", "Rock", listOf(4f, 3f, 1.5f, -1f, -1.5f, 0.5f, 2.5f, 3.5f, 3f, 2f), 0.08f, true),
        DesktopDspScene("electronic", "Electronic", listOf(5f, 4f, 1.5f, 0f, -1f, 0.5f, 2f, 3f, 4f, 3.5f), 0.1f, true, 1.2f),
        DesktopDspScene("classical", "Classical", listOf(1.5f, 1f, 0.5f, 0f, 0f, 0f, 0.5f, 1.5f, 2.5f, 3f), 0.2f, false, 1.15f),
        DesktopDspScene("podcast", "Podcast", listOf(-4f, -3f, -1f, 1f, 2.5f, 3.5f, 3f, 1.5f, -1f, -2f), 0f, true),
        DesktopDspScene("acoustic", "Acoustic", listOf(1.5f, 1f, 0.5f, 0.5f, 1f, 1.5f, 2f, 2f, 1.5f, 1f), 0.14f),
    )

    fun byId(id: String): DesktopDspScene = ALL.firstOrNull { it.id == id } ?: ALL.first()
}

object MpvAudioLabBuilder {
    private val AUTO_EQ_RE = Regex(
        """Filter\s+\d+:\s+ON\s+\w+\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+([-\d.]+)\s*dB\s+Q\s+([\d.]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun applyScene(cfg: DesktopAudioLabConfig, sceneId: String): DesktopAudioLabConfig {
        val scene = DesktopDspScenes.byId(sceneId)
        val bands = DesktopAudioLabConfig.EQ_FREQUENCIES.mapIndexed { idx, freq ->
            DesktopEqBand(freq, scene.gainsDb.getOrElse(idx) { 0f })
        }
        return cfg.copy(
            activeSceneId = scene.id,
            bands = bands,
            reverbWet = scene.reverbWet,
            compressorEnabled = scene.compressorEnabled,
            stereoWidth = scene.stereoWidth,
            monoFold = scene.monoFold,
        )
    }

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
        } else if (cfg.monoFold) {
            parts += "pan=mono|c0=0.5*c0+0.5*c1"
        }
        if (cfg.reverbWet >= 0.05f) {
            val decay = (cfg.reverbWet.coerceIn(0.05f, 0.8f) * 0.7f)
            parts += String.format(Locale.US, "aecho=0.8:0.88:45:%.2f", decay)
        }
        if (cfg.compressorEnabled) {
            parts += "acompressor=threshold=-16dB:ratio=2.5:attack=10:release=120"
        }
        if (!cfg.monoFold && kotlin.math.abs(cfg.stereoWidth - 1.0f) >= 0.05f) {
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
