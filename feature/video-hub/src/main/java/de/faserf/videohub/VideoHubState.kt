// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videoengine.VideoSettingsConfig

/** Sections exposed inside the Core-6 Video Virtual App. */
enum class VideoHubSection(
    val id: String,
    val label: String,
) {
    RECOMMENDED("recommended", "For You"),
    SUBSCRIPTIONS("subscriptions", "Subscriptions"),
    HISTORY("history", "History"),
    WATCH_LATER("watch_later", "Watch Later"),
    PLAYLISTS("playlists", "Playlists"),
    BOOKMARKS("bookmarks", "Bookmarks"),
    LIVE("live", "Live"),
    SEARCH("search", "Search"),
    ;

    companion object {
        fun fromId(raw: String?): VideoHubSection =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: RECOMMENDED
    }
}

/** Section shortcuts launched directly inside the active video backend when supported. */
enum class VideoHubShortcutKind(val label: String) {
    SUBSCRIPTIONS("Subscriptions"),
    HISTORY("History"),
    PLAYLISTS("Playlists"),
    CHANNELS("Channels"),
}

/** Offline download lifecycle state. */
enum class VideoDownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/** Persistent offline download record surfaced inside the Video Virtual App. */
data class VideoDownloadItem(
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val audioOnly: Boolean = false,
    val progressPercent: Int = 0,
    val status: VideoDownloadStatus = VideoDownloadStatus.QUEUED,
    val localPath: String = "",
    val fileSizeBytes: Long = 0L,
    val errorMessage: String? = null,
    val updatedAtMs: Long = 0L,
)

/** Lightweight UI snapshot of an installed video backend discovered by `video-bridge-core`. */
data class VideoHubBackendInfo(
    val tierId: String,
    val priorityRank: Int,
    val packageName: String,
    val displayLabel: String,
    val searchAuthority: String? = null,
    val supportsFinishOnEnded: Boolean = false,
    val supportsChannelsRefresh: Boolean = false,
    val isTvVariant: Boolean = false,
) {
    val tierBadge: String
        get() = "${VideoHubDesign.formatTierBadge(priorityRank)} · $displayLabel"

    val supportsInstantSearch: Boolean
        get() = !searchAuthority.isNullOrBlank()
}

/** Unified UI item rendered across Home shelves, TV sections, Phone feeds, and Instant Search. */
data class VideoHubItem(
    val id: String,
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val channelId: String = "",
    val thumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
    val badge: String = "",
    val deArrowApplied: Boolean = false,
    val progressRatio: Float = 0f,
    val likesCount: Long = 0L,
    val dislikesCount: Long = 0L,
    val viewCountText: String = "",
    val publishedText: String = "",
    val sourceKind: VideoHubSection = VideoHubSection.RECOMMENDED,
    val watchUrl: String = "",
) {
    val formattedDuration: String
        get() = if (isLive) "LIVE" else VideoHubDesign.formatDuration(durationMs)

    val subtitle: String
        get() = listOf(channelName.trim(), formattedDuration.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
}

/** Active playback snapshot surfaced by the backend `MediaSession` or native player. */
data class VideoHubNowPlaying(
    val title: String,
    val channelName: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val packageName: String = "",
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/** Immutable UI state for the Video Virtual App (`faserf-app://video`). */
data class VideoHubUiState(
    val activeBackend: VideoHubBackendInfo? = null,
    val installedBackends: List<VideoHubBackendInfo> = emptyList(),
    val recommendedItems: List<VideoHubItem> = emptyList(),
    val subscriptionItems: List<VideoHubItem> = emptyList(),
    val historyItems: List<VideoHubItem> = emptyList(),
    val watchLaterItems: List<VideoHubItem> = emptyList(),
    val playlists: List<VideoPlaylistRef> = emptyList(),
    val liveItems: List<VideoHubItem> = emptyList(),
    val searchResults: List<VideoHubItem> = emptyList(),
    val searchQuery: String = "",
    val activeFilter: VideoHubSection = VideoHubSection.RECOMMENDED,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isResolvingPlayback: Boolean = false,
    val isLoadingComments: Boolean = false,
    val isLoadingChannel: Boolean = false,
    val nowPlayingSnapshot: VideoHubNowPlaying? = null,
    val incognitoMode: Boolean = false,
    val preferredBackendOverride: String = "auto",
    val errorMessage: String? = null,
    val lastUpdatedEpochMs: Long = 0L,
    val videoSettings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT,
    val activePlayback: VideoPlaybackBundle? = null,
    val activePlayingItem: VideoHubItem? = null,
    val activeStartSeconds: Long = 0L,
    val activePositionMs: Long = 0L,
    val isPlayerMinimized: Boolean = false,
    val activeFinishOnEnded: Boolean = false,
    val queue: List<VideoHubItem> = emptyList(),
    val bookmarks: List<VideoBookmark> = emptyList(),
    val comments: List<VideoComment> = emptyList(),
    val commentReplies: Map<String, List<VideoComment>> = emptyMap(),
    val commentsContinuation: String = "",
    val liveChat: List<VideoLiveChatMessage> = emptyList(),
    val liveChatContinuation: String = "",
    val feedContinuations: Map<VideoHubSection, String> = emptyMap(),
    val searchContinuation: String = "",
    val authSession: VideoAuthSession? = null,
    val accounts: List<VideoAuthSession> = emptyList(),
    val deviceCodeChallenge: DeviceCodeChallenge? = null,
    val isAuthModalVisible: Boolean = false,
    val syncStatusMessage: String? = null,
    val importStatusMessage: String? = null,
    val runtimeConfigVersion: String = "",
    val healthStatus: String = "",
    val downloads: List<VideoDownloadItem> = emptyList(),
    val activeSponsorNotice: String? = null,
    val showQuickDrawer: Boolean = false,
    val activeSocialSheet: String? = null,
    val watchLaterIds: Set<String> = emptySet(),
    val subscribedChannelIds: Set<String> = emptySet(),
    val whitelistedChannelIds: Set<String> = emptySet(),
    val activeChannelId: String? = null,
    val activeChannelName: String = "",
    val channelVideos: List<VideoHubItem> = emptyList(),
) {
    val hasInstalledBackend: Boolean
        get() = activeBackend != null

    val isSignedIn: Boolean
        get() = authSession?.isValid == true

    val canLoadMoreActiveSection: Boolean
        get() = when (activeFilter) {
            VideoHubSection.SEARCH -> searchContinuation.isNotBlank()
            else -> feedContinuations[activeFilter].orEmpty().isNotBlank()
        }

    val activeItems: List<VideoHubItem>
        get() = when (activeFilter) {
            VideoHubSection.RECOMMENDED -> recommendedItems
            VideoHubSection.SUBSCRIPTIONS -> subscriptionItems
            VideoHubSection.HISTORY -> historyItems
            VideoHubSection.WATCH_LATER -> watchLaterItems
            VideoHubSection.PLAYLISTS -> emptyList()
            VideoHubSection.BOOKMARKS -> bookmarks.map { it.toHubItem() }
            VideoHubSection.LIVE -> liveItems
            VideoHubSection.SEARCH -> searchResults
        }

    val activeTierBadge: String
        get() = activeBackend?.tierBadge ?: "No Video Backend"

    val setupButtonLabel: String
        get() = activeBackend?.let { "Open ${it.displayLabel} Setup & Sign-In" }
            ?: "Configure Video Backend"

    val hasAnyFeedContent: Boolean
        get() = recommendedItems.isNotEmpty() ||
            subscriptionItems.isNotEmpty() ||
            historyItems.isNotEmpty() ||
            watchLaterItems.isNotEmpty() ||
            liveItems.isNotEmpty()
}

/** Outcome returned by [VideoHubController] launch and action methods. */
data class VideoHubActionResult(
    val launched: Boolean,
    val backendLabel: String? = null,
    val message: String? = null,
)

internal fun VideoBookmark.toHubItem(): VideoHubItem = VideoHubItem(
    id = "$videoId@$positionMs",
    videoId = videoId,
    title = title,
    channelName = channelName,
    thumbnailUrl = thumbnailUrl,
    durationMs = positionMs,
    badge = note,
    sourceKind = VideoHubSection.BOOKMARKS,
    watchUrl = "https://www.youtube.com/watch?v=$videoId",
)
