package de.faserf.videohub

import android.content.ComponentName
import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedItem
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * State coordinator for the Core-6 Video Virtual App and Home `'For You'` rows.
 */
class VideoHubController(
    private val gateway: VideoHubBridgeGateway,
    initialPreferredBackend: String = "auto",
) {
    constructor(
        context: Context,
        notificationListenerComponent: ComponentName? = null,
        initialPreferredBackend: String = "auto",
    ) : this(
        gateway = AndroidVideoHubBridgeGateway(context, notificationListenerComponent),
        initialPreferredBackend = initialPreferredBackend,
    )

    private val _uiState = MutableStateFlow(
        VideoHubUiState(preferredBackendOverride = initialPreferredBackend),
    )
    val uiState: StateFlow<VideoHubUiState> = _uiState.asStateFlow()

    @Volatile
    private var resolvedBackend: InstalledVideoBackend? = null

    fun setPreferredBackend(preferredTierOrPkg: String) {
        _uiState.update { it.copy(preferredBackendOverride = preferredTierOrPkg.trim().ifEmpty { "auto" }) }
        refreshActiveBackend()
    }

    fun selectSection(section: VideoHubSection) {
        _uiState.update { it.copy(activeFilter = section, errorMessage = null) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleIncognito() {
        _uiState.update { it.copy(incognitoMode = !it.incognitoMode) }
    }

    fun refreshNowPlaying() {
        val snapshot = gateway.readSessionSnapshot()?.toUiSnapshot()
        _uiState.update { it.copy(nowPlayingSnapshot = snapshot) }
    }

    suspend fun loadFeeds() {
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        val installed = gateway.discoverBackends()
        val preferred = _uiState.value.preferredBackendOverride
        val active = gateway.resolveBackend(preferred) ?: installed.firstOrNull()
        resolvedBackend = active

        if (active == null) {
            val fallbackShelves = try {
                gateway.loadFallbackShelves()
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Failed loading REST fallback video shelves", e)
                emptyList()
            }
            val fallbackRecommended = fallbackShelves
                .flatMap { shelf -> shelf.items.map { it.toUiItem(VideoHubSection.RECOMMENDED) } }
                .distinctBy { it.videoId.ifBlank { it.id } }
            _uiState.update {
                it.copy(
                    activeBackend = null,
                    installedBackends = emptyList(),
                    recommendedItems = fallbackRecommended,
                    subscriptionItems = emptyList(),
                    historyItems = emptyList(),
                    isLoading = false,
                    nowPlayingSnapshot = null,
                    errorMessage = if (fallbackRecommended.isEmpty()) "No supported video backend installed." else null,
                    lastUpdatedEpochMs = if (fallbackRecommended.isNotEmpty()) System.currentTimeMillis() else it.lastUpdatedEpochMs,
                )
            }
            return
        }

        val shelves = try {
            gateway.loadShelves(active)
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed loading preview shelves from ${active.packageName}", e)
            emptyList()
        }

        val recommended = shelves
            .filter { it.kind == VideoFeedKind.RECOMMENDED || it.kind == VideoFeedKind.PLAYLISTS || it.kind == VideoFeedKind.CHANNEL }
            .flatMap { shelf -> shelf.items.map { it.toUiItem(VideoHubSection.RECOMMENDED) } }
            .distinctBy { it.videoId.ifBlank { it.id } }

        val subscriptions = shelves
            .filter { it.kind == VideoFeedKind.SUBSCRIPTIONS }
            .flatMap { shelf -> shelf.items.map { it.toUiItem(VideoHubSection.SUBSCRIPTIONS) } }
            .distinctBy { it.videoId.ifBlank { it.id } }

        val history = shelves
            .filter { it.kind == VideoFeedKind.HISTORY }
            .flatMap { shelf -> shelf.items.map { it.toUiItem(VideoHubSection.HISTORY) } }
            .distinctBy { it.videoId.ifBlank { it.id } }

        _uiState.update {
            it.copy(
                activeBackend = active.toBackendInfo(),
                installedBackends = installed.map(InstalledVideoBackend::toBackendInfo),
                recommendedItems = recommended,
                subscriptionItems = subscriptions,
                historyItems = history,
                isLoading = false,
                nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot(),
                lastUpdatedEpochMs = System.currentTimeMillis(),
            )
        }
    }

    suspend fun refreshFeedsSilently(): Boolean {
        _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
        val active = ensureActiveBackend()
        val broadcastSent = active?.let { backend ->
            gateway.triggerSilentRefresh(backend)
        } ?: false
        loadFeeds()
        _uiState.update { it.copy(isRefreshing = false) }
        return broadcastSent
    }

    suspend fun search(query: String): List<VideoHubItem> {
        val trimmed = query.trim()
        _uiState.update {
            it.copy(
                searchQuery = query,
                activeFilter = VideoHubSection.SEARCH,
                errorMessage = null,
            )
        }
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return emptyList()
        }

        val active = ensureActiveBackend()
        if (active == null) {
            _uiState.update { it.copy(isSearching = true) }
            val fallbackResults = try {
                gateway.searchFallback(trimmed).map(VideoSearchResult::toUiItem)
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "REST fallback video search failed", e)
                emptyList()
            }
            _uiState.update {
                it.copy(
                    searchResults = fallbackResults,
                    isSearching = false,
                    errorMessage = if (fallbackResults.isEmpty()) "No supported video backend installed." else null,
                )
            }
            return fallbackResults
        }

        if (active.searchAuthority.isNullOrBlank()) {
            _uiState.update { it.copy(isSearching = true) }
            val fallbackResults = try {
                gateway.searchFallback(trimmed).map(VideoSearchResult::toUiItem)
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "REST fallback video search failed", e)
                emptyList()
            }
            if (fallbackResults.isNotEmpty()) {
                _uiState.update { it.copy(searchResults = fallbackResults, isSearching = false, errorMessage = null) }
                return fallbackResults
            }
            val launched = gateway.launchSearch(active, trimmed)
            _uiState.update {
                it.copy(
                    searchResults = emptyList(),
                    isSearching = false,
                    errorMessage = if (launched) null else "Could not open search in ${active.displayLabel}.",
                )
            }
            return emptyList()
        }

        _uiState.update { it.copy(isSearching = true) }
        val results = try {
            gateway.searchProvider(active, trimmed).map(VideoSearchResult::toUiItem)
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Instant search failed for ${active.packageName}", e)
            emptyList()
        }
        _uiState.update { it.copy(searchResults = results, isSearching = false) }
        return results
    }

    fun playVideo(
        item: VideoHubItem,
        incognito: Boolean = _uiState.value.incognitoMode,
        startSeconds: Long = 0L,
        addToQueue: Boolean = false,
    ): VideoHubActionResult {
        val target = item.watchUrl.ifBlank { item.videoId.ifBlank { item.id } }
        return launchPlaybackInternal(
            urlOrId = target,
            startSeconds = startSeconds,
            finishOnEnded = true,
            incognito = incognito,
            addToQueue = addToQueue,
        )
    }

    /**
     * Launches a trailer or extra with `finish_on_ended = true` so Tier 1 players return
     * straight back to the calling screen (e.g. Cinema detail view).
     */
    fun playTrailer(
        urlOrId: String,
        incognito: Boolean = _uiState.value.incognitoMode,
    ): VideoHubActionResult = launchPlaybackInternal(
        urlOrId = urlOrId,
        startSeconds = 0L,
        finishOnEnded = true,
        incognito = incognito,
        addToQueue = false,
    )

    fun openSection(kind: VideoHubShortcutKind): VideoHubActionResult {
        val feedKind = when (kind) {
            VideoHubShortcutKind.SUBSCRIPTIONS -> VideoFeedKind.SUBSCRIPTIONS
            VideoHubShortcutKind.HISTORY -> VideoFeedKind.HISTORY
            VideoHubShortcutKind.PLAYLISTS -> VideoFeedKind.PLAYLISTS
            VideoHubShortcutKind.CHANNELS -> VideoFeedKind.CHANNEL
        }
        return openSection(feedKind)
    }

    fun openSection(kind: VideoFeedKind): VideoHubActionResult {
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val launched = gateway.launchSection(active, kind)
        return VideoHubActionResult(
            launched = launched,
            backendLabel = active.displayLabel,
            message = if (launched) null else "Could not open ${kind.name.lowercase()} in ${active.displayLabel}.",
        )
    }

    fun openBackendSetup(): VideoHubActionResult {
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val launched = gateway.launchSetup(active)
        return VideoHubActionResult(
            launched = launched,
            backendLabel = active.displayLabel,
            message = if (launched) null else "Could not open ${active.displayLabel}.",
        )
    }

    fun togglePlayPause(): Boolean {
        val current = _uiState.value.nowPlayingSnapshot ?: gateway.readSessionSnapshot()?.toUiSnapshot()
        val ok = if (current?.isPlaying == true) gateway.transportPause() else gateway.transportPlay()
        if (ok) refreshNowPlaying()
        return ok
    }

    fun skipNext(): Boolean {
        val ok = gateway.transportNext()
        if (ok) refreshNowPlaying()
        return ok
    }

    fun skipPrevious(): Boolean {
        val ok = gateway.transportPrevious()
        if (ok) refreshNowPlaying()
        return ok
    }

    private fun launchPlaybackInternal(
        urlOrId: String,
        startSeconds: Long,
        finishOnEnded: Boolean,
        incognito: Boolean,
        addToQueue: Boolean,
    ): VideoHubActionResult {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) {
            return VideoHubActionResult(launched = false, message = "Missing video identifier.")
        }
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val launched = gateway.launchPlayVideo(
            backend = active,
            urlOrId = trimmed,
            startSeconds = startSeconds,
            finishOnEnded = finishOnEnded,
            incognito = incognito,
            addToQueue = addToQueue,
        )
        return VideoHubActionResult(
            launched = launched,
            backendLabel = active.displayLabel,
            message = if (launched) null else "Could not start playback in ${active.displayLabel}.",
        )
    }

    private fun refreshActiveBackend() {
        val installed = gateway.discoverBackends()
        val active = gateway.resolveBackend(_uiState.value.preferredBackendOverride) ?: installed.firstOrNull()
        resolvedBackend = active
        _uiState.update {
            it.copy(
                activeBackend = active?.toBackendInfo(),
                installedBackends = installed.map(InstalledVideoBackend::toBackendInfo),
            )
        }
    }

    private fun ensureActiveBackend(): InstalledVideoBackend? {
        resolvedBackend?.let { return it }
        val installed = gateway.discoverBackends()
        val active = gateway.resolveBackend(_uiState.value.preferredBackendOverride) ?: installed.firstOrNull()
        resolvedBackend = active
        if (active != null) {
            _uiState.update {
                it.copy(
                    activeBackend = active.toBackendInfo(),
                    installedBackends = installed.map(InstalledVideoBackend::toBackendInfo),
                )
            }
        }
        return active
    }

    private fun missingBackendResult(): VideoHubActionResult {
        val message = "No supported video backend installed."
        _uiState.update { it.copy(errorMessage = message) }
        return VideoHubActionResult(launched = false, message = message)
    }

    private companion object {
        const val TAG = "VideoHubController"
    }
}

private fun InstalledVideoBackend.toBackendInfo(): VideoHubBackendInfo = VideoHubBackendInfo(
    tierId = tier.name,
    priorityRank = tier.priority,
    packageName = packageName,
    displayLabel = displayLabel,
    searchAuthority = searchAuthority,
    supportsFinishOnEnded = supportsFinishOnEnded,
    supportsChannelsRefresh = supportsChannelsRefresh,
    isTvVariant = isTvVariant,
)

private fun VideoFeedItem.toUiItem(section: VideoHubSection): VideoHubItem = VideoHubItem(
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

private fun VideoSearchResult.toUiItem(): VideoHubItem = VideoHubItem(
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

private fun VideoSessionSnapshot.toUiSnapshot(): VideoHubNowPlaying = VideoHubNowPlaying(
    title = title.orEmpty().ifBlank { "Video playback" },
    channelName = artistOrChannel.orEmpty(),
    artworkUrl = albumArtUri.orEmpty(),
    isPlaying = isPlaying,
    positionMs = positionMs,
    durationMs = durationMs,
    packageName = packageName,
)
