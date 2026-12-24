package de.faserf.common

import android.graphics.Bitmap
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperCandidate
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.MediaWallpaperPolicyConfig
import de.faserf.wallpaperstyle.MediaWallpaperSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide multi-source snapshot bus connecting integrated players (Music, Jellyfin/Cinema,
 * Video Hub/YouTube), local Android MediaSessions, and Home Assistant `media_player.*` entities
 * with the TV DreamService screensaver, phone Lockscreen controller, Live Wallpaper, and widgets.
 */
data class DreamNowPlayingSnapshot(
    val title: String,
    val artist: String,
    val artworkUrl: String = "",
    val lyricLine: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val album: String = "",
    val backdropUrl: String = "",
    val source: MediaWallpaperSource = MediaWallpaperSource.INTEGRATED_MUSIC,
    val packageName: String = "",
    val playbackStatus: MediaPlaybackStatus = if (isPlaying) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED,
    val accentArgb: Int? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun toCandidate(): MediaWallpaperCandidate = MediaWallpaperCandidate(
        title = title,
        artist = artist,
        album = album,
        source = source,
        packageName = packageName,
        backdropUrl = backdropUrl,
        artworkUrl = artworkUrl,
        accentArgb = accentArgb,
        status = playbackStatus,
        updatedAtMs = updatedAtMs,
    )
}

object NowPlayingDreamBus {
    private val sourceSlots = ConcurrentHashMap<MediaWallpaperSource, DreamNowPlayingSnapshot>()
    private val _allSources = MutableStateFlow<Map<MediaWallpaperSource, DreamNowPlayingSnapshot>>(emptyMap())
    val allSources: StateFlow<Map<MediaWallpaperSource, DreamNowPlayingSnapshot>> = _allSources.asStateFlow()

    private val _state = MutableStateFlow<DreamNowPlayingSnapshot?>(null)
    val state: StateFlow<DreamNowPlayingSnapshot?> = _state.asStateFlow()

    /** In-memory artwork bitmap bridge for MediaSessions exposing Bitmap metadata without a URI. */
    @Volatile
    var latestSessionArtworkBitmap: Pair<String, Bitmap>? = null

    fun sessionBitmapKey(packageName: String, title: String, artist: String): String =
        "${packageName.trim().lowercase()}|${title.trim().lowercase()}|${artist.trim().lowercase()}"

    fun update(snapshot: DreamNowPlayingSnapshot) {
        updateSource(snapshot.source, snapshot)
    }

    fun updateSource(source: MediaWallpaperSource, snapshot: DreamNowPlayingSnapshot) {
        val normalized = snapshot.copy(
            source = source,
            playbackStatus = if (snapshot.isPlaying && snapshot.playbackStatus == MediaPlaybackStatus.PAUSED) {
                MediaPlaybackStatus.PLAYING
            } else {
                snapshot.playbackStatus
            },
            updatedAtMs = if (snapshot.updatedAtMs > 0L) snapshot.updatedAtMs else System.currentTimeMillis(),
        )
        sourceSlots[source] = normalized
        recompute()
    }

    fun clearSource(source: MediaWallpaperSource) {
        sourceSlots.remove(source)
        recompute()
    }

    fun markSourceStopped(source: MediaWallpaperSource, nowMs: Long = System.currentTimeMillis()) {
        val prev = sourceSlots[source] ?: return
        if (prev.playbackStatus == MediaPlaybackStatus.STOPPED || prev.playbackStatus == MediaPlaybackStatus.IDLE) return
        sourceSlots[source] = prev.copy(
            isPlaying = false,
            playbackStatus = MediaPlaybackStatus.STOPPED,
            updatedAtMs = nowMs,
        )
        recompute()
    }

    fun clear() {
        sourceSlots.clear()
        latestSessionArtworkBitmap = null
        _allSources.value = emptyMap()
        _state.value = null
    }

    fun resolveActive(
        config: MediaWallpaperPolicyConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): DreamNowPlayingSnapshot? {
        val snapshotList = sourceSlots.values.toList()
        val chosen = MediaWallpaperPolicy.selectActiveCandidate(
            candidates = snapshotList.map(DreamNowPlayingSnapshot::toCandidate),
            config = config,
            nowMs = nowMs,
        ) ?: return null
        return snapshotList.firstOrNull {
            it.source == chosen.source && it.title == chosen.title && it.artist == chosen.artist
        }
    }

    private fun recompute() {
        val snapshotMap = HashMap(sourceSlots)
        _allSources.value = snapshotMap
        val now = System.currentTimeMillis()
        val activePlaying = snapshotMap.values
            .filter { it.isPlaying || it.playbackStatus == MediaPlaybackStatus.PLAYING }
            .maxByOrNull { it.source.priority }
        _state.value = activePlaying ?: resolveActive(MediaWallpaperPolicyConfig(), now)
    }
}
