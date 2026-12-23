package de.faserf.videohub

/**
 * Sections exposed inside the Core-6 Video Virtual App.
 */
enum class VideoHubSection(
    val id: String,
    val label: String,
) {
    RECOMMENDED("recommended", "For You"),
    SUBSCRIPTIONS("subscriptions", "Subscriptions"),
    HISTORY("history", "History"),
    SEARCH("search", "Search"),
    ;

    companion object {
        fun fromId(raw: String?): VideoHubSection =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: RECOMMENDED
    }
}

/**
 * Section shortcuts launched directly inside the active video backend when supported.
 */
enum class VideoHubShortcutKind(val label: String) {
    SUBSCRIPTIONS("Subscriptions"),
    HISTORY("History"),
    PLAYLISTS("Playlists"),
    CHANNELS("Channels"),
}

/**
 * Lightweight UI snapshot of an installed video backend discovered by `video-bridge-core`.
 */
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

/**
 * Unified UI item rendered across Home shelves, TV sections, Phone feeds, and Instant Search.
 */
data class VideoHubItem(
    val id: String,
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val badge: String = "",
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

/**
 * Active playback snapshot surfaced by the backend `MediaSession`.
 */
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

/**
 * Immutable UI state for the Video Virtual App (`faserf-app://video`).
 */
data class VideoHubUiState(
    val activeBackend: VideoHubBackendInfo? = null,
    val installedBackends: List<VideoHubBackendInfo> = emptyList(),
    val recommendedItems: List<VideoHubItem> = emptyList(),
    val subscriptionItems: List<VideoHubItem> = emptyList(),
    val historyItems: List<VideoHubItem> = emptyList(),
    val searchResults: List<VideoHubItem> = emptyList(),
    val searchQuery: String = "",
    val activeFilter: VideoHubSection = VideoHubSection.RECOMMENDED,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isSearching: Boolean = false,
    val nowPlayingSnapshot: VideoHubNowPlaying? = null,
    val incognitoMode: Boolean = false,
    val preferredBackendOverride: String = "auto",
    val errorMessage: String? = null,
    val lastUpdatedEpochMs: Long = 0L,
) {
    val hasInstalledBackend: Boolean
        get() = activeBackend != null

    val activeItems: List<VideoHubItem>
        get() = when (activeFilter) {
            VideoHubSection.RECOMMENDED -> recommendedItems
            VideoHubSection.SUBSCRIPTIONS -> subscriptionItems
            VideoHubSection.HISTORY -> historyItems
            VideoHubSection.SEARCH -> searchResults
        }

    val activeTierBadge: String
        get() = activeBackend?.tierBadge ?: "No Video Backend"

    val setupButtonLabel: String
        get() = activeBackend?.let { "Open ${it.displayLabel} Setup & Sign-In" }
            ?: "Configure Video Backend"

    val hasAnyFeedContent: Boolean
        get() = recommendedItems.isNotEmpty() || subscriptionItems.isNotEmpty() || historyItems.isNotEmpty()
}

/**
 * Outcome returned by [VideoHubController] launch and action methods.
 */
data class VideoHubActionResult(
    val launched: Boolean,
    val backendLabel: String? = null,
    val message: String? = null,
)
