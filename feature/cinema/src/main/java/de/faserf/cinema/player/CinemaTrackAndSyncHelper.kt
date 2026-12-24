// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import de.faserf.cinema.engine.mpv.TrackInfo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class SyncOffsetScope(val wireName: String) {
    ITEM("item"),
    SERIES("series"),
    GLOBAL("global"),
}

data class FormattedTrackLabel(
    val primary: String,
    val secondary: String?,
)

data class PlayerQualityOption(
    val id: String,
    val label: String,
    val maxBitrateBps: Long?,
)

/** Live performance metrics displayed by [CinemaStatsOverlay]. */
data class CinemaPlaybackStats(
    val videoCodec: String = "-",
    val audioCodec: String = "-",
    val hwDecoder: String = "-",
    val resolution: String = "-",
    val containerFps: String = "-",
    val displayFps: String = "-",
    val droppedFrames: Long = 0L,
    val videoBitrateMbps: Double? = null,
    val audioChannels: String = "-",
    val dynamicRange: String = "SDR",
    val cacheSeconds: Double = 0.0,
)

/**
 * Pure JVM helpers + scoped sync-offset persistence for precision Cinema playback:
 * - Audio lip-sync delay: `10 ms` steps (`±10,000 ms`, `1,000 ms` hold stride)
 * - Subtitle delay: `50 ms` steps (`±10,000 ms`, `1,000 ms` hold stride)
 * - 2-line rich track labels (`Language · Codec · Flags`)
 * - Dynamic `"Ends at HH:MM"` finish-time formatting
 */
object CinemaTrackAndSyncHelper {
    const val AUDIO_STEP_MS = 10
    const val SUBTITLE_STEP_MS = 50
    const val LONG_STRIDE_MS = 1_000
    const val MIN_OFFSET_MS = -10_000
    const val MAX_OFFSET_MS = 10_000

    val QUALITY_OPTIONS: List<PlayerQualityOption> = listOf(
        PlayerQualityOption("direct", "Direct Play", null),
        PlayerQualityOption("1080p_20", "1080p · 20 Mbps", 20_000_000L),
        PlayerQualityOption("1080p_10", "1080p · 10 Mbps", 10_000_000L),
        PlayerQualityOption("720p_4", "720p · 4 Mbps", 4_000_000L),
        PlayerQualityOption("480p_1.5", "480p · 1.5 Mbps", 1_500_000L),
        PlayerQualityOption("240p_0.3", "240p · 320 kbps", 320_000L),
    )

    private val FINISH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    fun clampOffsetMs(rawMs: Int): Int = rawMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)

    fun formatOffsetMs(ms: Int): String = if (ms > 0) "+${ms}ms" else "${ms}ms"

    /** Computes dynamic wall-clock finish time `"HH:MM"` accounting for playback [speed]. */
    fun formatEndsAtTime(
        nowEpochMs: Long,
        positionMs: Long,
        durationMs: Long,
        speed: Double,
    ): String? {
        if (durationMs <= 0L || speed <= 0.0) return null
        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
        val scaledRemainingMs = (remainingMs / speed).toLong()
        return FINISH_FMT.format(Instant.ofEpochMilli(nowEpochMs + scaledRemainingMs))
    }

    /** Formats a track into human-readable Line 1 (language + title) & technical Line 2 (codec + flags). */
    fun formatTrackLabel(track: TrackInfo, locale: Locale = Locale.getDefault()): FormattedTrackLabel {
        val rawLang = track.language?.trim().orEmpty()
        val langName = if (rawLang.isNotBlank() && !rawLang.equals("und", ignoreCase = true)) {
            runCatching { Locale.forLanguageTag(rawLang.replace('_', '-')).getDisplayLanguage(locale) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() && !it.equals(rawLang, ignoreCase = true) }
                ?: rawLang.uppercase(locale)
        } else null

        val cleanTitle = track.title?.trim()?.takeIf { it.isNotBlank() }
        val primary = when {
            langName != null && cleanTitle != null && !cleanTitle.contains(langName, ignoreCase = true) ->
                "$langName — $cleanTitle"
            cleanTitle != null -> cleanTitle
            langName != null -> langName
            else -> "Track ${track.id}"
        }

        val details = buildList {
            val codec = track.codec?.trim().orEmpty()
            if (codec.isNotBlank()) add(codec.uppercase(Locale.US))
            if (track.isDefault) add("Default")
            if (track.isForced) add("Forced")
            if (track.isExternal) add("External")
            if (cleanTitle?.contains("sdh", ignoreCase = true) == true) add("SDH")
            if (cleanTitle?.contains("commentary", ignoreCase = true) == true) add("Commentary")
        }
        return FormattedTrackLabel(
            primary = primary,
            secondary = details.takeIf { it.isNotEmpty() }?.joinToString(" · "),
        )
    }

    /** Validates custom `mpv.conf` lines rejecting comments-only corruption or forbidden shell hooks. */
    fun sanitizeMpvConf(raw: String): String =
        raw.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("run", ignoreCase = true) &&
                    !line.startsWith("script=", ignoreCase = true)
            }
            .joinToString("\n")

    /** Builds live [CinemaPlaybackStats] snapshot from mpv [de.faserf.cinema.engine.mpv.EngineState]. */
    fun buildStats(state: de.faserf.cinema.engine.mpv.EngineState, droppedFrames: Long, displayFps: String = "-"): CinemaPlaybackStats {
        val v = state.video
        val a = state.audio
        val res = if (v != null && v.width > 0 && v.height > 0) "${v.width}x${v.height}" else "-"
        val fps = v?.fps?.let { String.format(Locale.US, "%.3f", it) } ?: "-"
        val cacheSec = ((state.cacheEndSeconds ?: state.positionSeconds) - state.positionSeconds).coerceAtLeast(0.0)
        return CinemaPlaybackStats(
            videoCodec = v?.codec?.uppercase(Locale.US) ?: "-",
            audioCodec = a?.codec?.uppercase(Locale.US) ?: "-",
            hwDecoder = state.hwdec?.takeIf { it.isNotBlank() } ?: "sw",
            resolution = res,
            containerFps = fps,
            displayFps = displayFps,
            droppedFrames = droppedFrames,
            videoBitrateMbps = null,
            audioChannels = a?.channels?.let { "${it}ch" } ?: "-",
            dynamicRange = state.outputDynamicRange.name,
            cacheSeconds = cacheSec,
        )
    }
}

/** Lightweight SharedPreferences store persisting audio/sub sync offsets per Title, Series, or Global. */
class ScopedSyncOffsetStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cinema_sync_offsets_v1", Context.MODE_PRIVATE)

    fun saveOffset(isAudio: Boolean, scope: SyncOffsetScope, keyId: String?, offsetMs: Int) {
        val k = storageKey(isAudio, scope, keyId) ?: return
        prefs.edit().putInt(k, CinemaTrackAndSyncHelper.clampOffsetMs(offsetMs)).apply()
    }

    fun resolveOffset(isAudio: Boolean, itemId: String?, seriesId: String?): Int {
        val itemKey = storageKey(isAudio, SyncOffsetScope.ITEM, itemId)
        if (itemKey != null && prefs.contains(itemKey)) return prefs.getInt(itemKey, 0)
        val seriesKey = storageKey(isAudio, SyncOffsetScope.SERIES, seriesId)
        if (seriesKey != null && prefs.contains(seriesKey)) return prefs.getInt(seriesKey, 0)
        return prefs.getInt(storageKey(isAudio, SyncOffsetScope.GLOBAL, null)!!, 0)
    }

    private fun storageKey(isAudio: Boolean, scope: SyncOffsetScope, keyId: String?): String? {
        val kind = if (isAudio) "aud" else "sub"
        return when (scope) {
            SyncOffsetScope.GLOBAL -> "${kind}_global"
            SyncOffsetScope.SERIES -> keyId?.takeIf { it.isNotBlank() }?.let { "${kind}_series_$it" }
            SyncOffsetScope.ITEM -> keyId?.takeIf { it.isNotBlank() }?.let { "${kind}_item_$it" }
        }
    }
}
