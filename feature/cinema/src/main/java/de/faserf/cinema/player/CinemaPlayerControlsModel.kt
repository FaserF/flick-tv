package de.faserf.cinema.player

import de.faserf.cinemaproto.api.MediaSegment
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.settings.SkipSegmentMode
import kotlin.math.ln

/**
 * Pure JVM state logic for the Cinema player: skip-segment matching, auto-skip countdown,
 * zoom percentage <-> mpv `video-zoom` conversion, speed clamping (`0.25x..8x`),
 * and external player progress sync parsing.
 */
object CinemaPlayerStateLogic {
    val SPEED_PRESETS: List<Double> = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 3.0, 4.0, 8.0)
    val SLEEP_TIMER_PRESETS_MIN: List<Int> = listOf(15, 30, 45, 60, 90, 120)

    const val MIN_SPEED = 0.25
    const val MAX_SPEED = 8.0
    const val MIN_ZOOM_PERCENT = 50
    const val MAX_ZOOM_PERCENT = 200
    const val AUTO_SKIP_COUNTDOWN_SEC = 3

    fun clampSpeed(speed: Double): Double = speed.coerceIn(MIN_SPEED, MAX_SPEED)

    fun clampZoomPercent(percent: Int): Int = percent.coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)

    /** Converts zoom percentage (`50..200`) to mpv `video-zoom` (base-2 log scale). */
    fun zoomPercentToMpvZoom(percent: Int): Double {
        val ratio = clampZoomPercent(percent) / 100.0
        return ln(ratio) / ln(2.0)
    }

    /** Formats milliseconds as `HH:MM:SS` or `MM:SS`. */
    fun formatTimeMs(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }

    /**
     * Evaluates whether [positionMs] falls inside a skippable [MediaSegment] respecting
     * user [introMode] and [creditsMode] settings.
     */
    fun activeSkipPrompt(
        positionMs: Long,
        segments: List<MediaSegment>,
        dismissedIds: Set<String>,
        introMode: SkipSegmentMode,
        creditsMode: SkipSegmentMode,
        autoSkipCountdownSec: Int = AUTO_SKIP_COUNTDOWN_SEC,
    ): SkipPromptState? {
        val match = segments.firstOrNull { seg ->
            seg.id !in dismissedIds && positionMs in seg.startPositionMs until seg.endPositionMs
        } ?: return null
        val mode = when (match.type) {
            MediaSegmentType.INTRO, MediaSegmentType.RECAP -> introMode
            MediaSegmentType.OUTRO, MediaSegmentType.PREVIEW -> creditsMode
            MediaSegmentType.COMMERCIAL -> SkipSegmentMode.PROMPT
            MediaSegmentType.UNKNOWN -> SkipSegmentMode.OFF
        }
        if (mode == SkipSegmentMode.OFF) return null
        val countdown = if (mode == SkipSegmentMode.AUTO_SKIP) {
            val elapsedSec = ((positionMs - match.startPositionMs) / 1000L).toInt()
            (autoSkipCountdownSec - elapsedSec).coerceAtLeast(0)
        } else {
            null
        }
        return SkipPromptState(segment = match, autoSkipRemainingSeconds = countdown)
    }

    /** Returns true when auto-skip countdown has reached zero. */
    fun shouldAutoSkipNow(prompt: SkipPromptState?): Boolean =
        prompt != null && prompt.autoSkipRemainingSeconds == 0
}
