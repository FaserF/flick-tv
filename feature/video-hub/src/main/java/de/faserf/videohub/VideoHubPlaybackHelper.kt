// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.MediaWallpaperSource

/** Pure helpers extracted from [VideoHubController] to keep the coordinator concise (`<= 450` lines). */
internal object VideoHubPlaybackHelper {

    fun resolvePlayingItem(state: VideoHubUiState, bundle: VideoPlaybackBundle): VideoHubItem =
        state.activeItems.firstOrNull { it.videoId == bundle.videoId } ?: VideoHubItem(
            id = bundle.videoId,
            videoId = bundle.videoId,
            title = bundle.title,
            channelName = bundle.channelName,
            channelId = bundle.channelId,
            thumbnailUrl = bundle.thumbnailUrl,
            durationMs = bundle.durationSec.coerceAtLeast(0L) * 1000L,
            isLive = bundle.isLive,
            deArrowApplied = bundle.deArrow != null,
            watchUrl = "https://www.youtube.com/watch?v=${bundle.videoId}",
        )

    fun publishNowPlaying(bundle: VideoPlaybackBundle, positionMs: Long) {
        val ytBackdrop = MediaWallpaperPolicy.buildYouTubeBackdropUrls(bundle.videoId).firstOrNull().orEmpty()
        NowPlayingDreamBus.updateSource(
            MediaWallpaperSource.INTEGRATED_VIDEO,
            DreamNowPlayingSnapshot(
                title = bundle.title,
                artist = bundle.channelName,
                artworkUrl = bundle.thumbnailUrl,
                positionMs = positionMs,
                durationMs = bundle.durationSec.coerceAtLeast(0L) * 1000L,
                isPlaying = true,
                backdropUrl = ytBackdrop.ifBlank { bundle.thumbnailUrl },
                source = MediaWallpaperSource.INTEGRATED_VIDEO,
                playbackStatus = MediaPlaybackStatus.PLAYING,
            ),
        )
    }

    fun buildPlaylistUpsert(existing: List<VideoPlaylistRef>, title: String, videoId: String): VideoPlaylistRef {
        val cleanTitle = title.trim().ifBlank { "My Playlist" }
        val cleanVid = videoId.trim()
        val found = existing.firstOrNull { it.title.equals(cleanTitle, ignoreCase = true) }
        return found?.copy(itemIds = (found.itemIds + cleanVid).distinct(), updatedAtMs = System.currentTimeMillis())
            ?: VideoPlaylistRef(
                id = "pl_${cleanTitle.lowercase().replace(Regex("[^a-z0-9]"), "_")}",
                title = cleanTitle,
                itemIds = listOf(cleanVid),
                updatedAtMs = System.currentTimeMillis(),
            )
    }

    fun browseIdForSection(section: VideoHubSection): String = when (section) {
        VideoHubSection.RECOMMENDED -> "FEwhat_to_watch"
        VideoHubSection.SUBSCRIPTIONS -> "FEsubscriptions"
        VideoHubSection.LIVE -> "FEtrending"
        else -> ""
    }

    fun appendPagedSection(
        state: VideoHubUiState,
        section: VideoHubSection,
        appended: List<VideoHubItem>,
        nextToken: String,
    ): VideoHubUiState {
        val nextTokens = state.feedContinuations.toMutableMap().apply {
            if (nextToken.isBlank()) remove(section) else put(section, nextToken)
        }
        return when (section) {
            VideoHubSection.RECOMMENDED -> state.copy(
                recommendedItems = (state.recommendedItems + appended).distinctBy { it.videoId.ifBlank { it.id } },
                feedContinuations = nextTokens,
                isLoadingMore = false,
            )
            VideoHubSection.SUBSCRIPTIONS -> state.copy(
                subscriptionItems = (state.subscriptionItems + appended).distinctBy { it.videoId.ifBlank { it.id } },
                feedContinuations = nextTokens,
                isLoadingMore = false,
            )
            VideoHubSection.LIVE -> state.copy(
                liveItems = (state.liveItems + appended).distinctBy { it.videoId.ifBlank { it.id } },
                feedContinuations = nextTokens,
                isLoadingMore = false,
            )
            else -> state.copy(isLoadingMore = false)
        }
    }
}
