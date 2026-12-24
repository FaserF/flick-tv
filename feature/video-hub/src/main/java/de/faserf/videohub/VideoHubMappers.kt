// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedItem
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.enhancements.ContentFilterEngine

internal fun InstalledVideoBackend.toBackendInfo(): VideoHubBackendInfo = VideoHubBackendInfo(
    tierId = tier.name,
    priorityRank = tier.priority,
    packageName = packageName,
    displayLabel = displayLabel,
    searchAuthority = searchAuthority,
    supportsFinishOnEnded = supportsFinishOnEnded,
    supportsChannelsRefresh = supportsChannelsRefresh,
    isTvVariant = isTvVariant,
)

internal fun VideoFeedItem.toUiItem(section: VideoHubSection): VideoHubItem = VideoHubItem(
    id = id,
    videoId = videoId.orEmpty(),
    title = title,
    channelName = channelName.orEmpty().ifBlank { subtitle.orEmpty() },
    thumbnailUrl = thumbnailUrl.orEmpty(),
    durationMs = durationMillis ?: 0L,
    isLive = isLive,
    sourceKind = section,
    watchUrl = playbackUrl,
)

internal fun VideoSearchResult.toUiItem(): VideoHubItem = VideoHubItem(
    id = id,
    videoId = videoId.orEmpty(),
    title = title,
    channelName = description.orEmpty(),
    thumbnailUrl = thumbnailUrl.orEmpty(),
    durationMs = durationMillis ?: 0L,
    isLive = isLive,
    sourceKind = VideoHubSection.SEARCH,
    watchUrl = playbackUrl,
)

internal fun VideoFeedCard.toUiItem(section: VideoHubSection): VideoHubItem = VideoHubItem(
    id = id,
    videoId = id,
    title = title,
    channelName = channelName,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl,
    durationMs = durationSec.coerceAtLeast(0L) * 1000L,
    isLive = isLive,
    isShort = isShort,
    badge = badge,
    deArrowApplied = deArrowApplied,
    progressRatio = progressRatio,
    viewCountText = viewCountText,
    publishedText = publishedText,
    sourceKind = section,
    watchUrl = if (id.isNotBlank()) "https://www.youtube.com/watch?v=$id" else "",
)

internal fun VideoHubItem.toFeedCard(): VideoFeedCard = VideoFeedCard(
    id = videoId.ifBlank { id },
    title = title,
    channelName = channelName,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl,
    durationText = formattedDuration,
    durationSec = (durationMs / 1000L).coerceAtLeast(0L),
    viewCountText = viewCountText,
    publishedText = publishedText,
    isLive = isLive,
    isShort = isShort,
    badge = badge,
    deArrowApplied = deArrowApplied,
    progressRatio = progressRatio,
)

internal fun VideoSessionSnapshot.toUiSnapshot(): VideoHubNowPlaying = VideoHubNowPlaying(
    title = title.orEmpty().ifBlank { "Video playback" },
    channelName = artistOrChannel.orEmpty(),
    artworkUrl = albumArtUri.orEmpty(),
    isPlaying = isPlaying,
    positionMs = positionMs,
    durationMs = durationMs,
    packageName = packageName,
)

internal fun List<VideoHubItem>.filterWithSettings(settings: VideoSettingsConfig): List<VideoHubItem> {
    if (!settings.hideShorts && !settings.hideLive &&
        settings.keywordFilters.isEmpty() && settings.channelFilters.isEmpty()
    ) {
        return this
    }
    val keywords = settings.keywordFilters.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    val channels = settings.channelFilters.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    return filter { item ->
        ContentFilterEngine.shouldKeep(
            card = item.toFeedCard(),
            hideShorts = settings.hideShorts,
            hideLive = settings.hideLive,
            normalizedKeywords = keywords,
            normalizedChannels = channels,
        )
    }
}
