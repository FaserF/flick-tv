// SPDX-License-Identifier: MIT
package de.faserf.cinema.player

import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.MediaWallpaperSource

/** Publishes Jellyfin / Live TV playback state into [NowPlayingDreamBus]. */
internal object CinemaDreamPublisher {
    fun publish(
        baseUrl: String,
        itemId: String?,
        title: String,
        subtitle: String,
        isLive: Boolean,
        positionMs: Long,
        durationMs: Long,
        isPaused: Boolean,
        stopped: Boolean,
    ) {
        val artworkUrl = if (baseUrl.isNotBlank() && !itemId.isNullOrBlank()) "$baseUrl/Items/$itemId/Images/Primary" else ""
        val backdropUrl = if (baseUrl.isNotBlank() && !itemId.isNullOrBlank()) {
            MediaWallpaperPolicy.buildJellyfinBackdropUrl(baseUrl, itemId)
        } else {
            ""
        }
        val status = when {
            stopped -> MediaPlaybackStatus.STOPPED
            isPaused -> MediaPlaybackStatus.PAUSED
            else -> MediaPlaybackStatus.PLAYING
        }
        NowPlayingDreamBus.updateSource(
            MediaWallpaperSource.INTEGRATED_CINEMA,
            DreamNowPlayingSnapshot(
                title = title,
                artist = subtitle.ifBlank { if (isLive) "Live TV" else "Jellyfin" },
                artworkUrl = artworkUrl,
                backdropUrl = backdropUrl,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                isPlaying = !stopped && !isPaused,
                source = MediaWallpaperSource.INTEGRATED_CINEMA,
                playbackStatus = status,
            ),
        )
    }
}
