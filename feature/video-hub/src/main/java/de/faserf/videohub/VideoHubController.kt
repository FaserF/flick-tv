// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import android.content.ComponentName
import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoSettingsConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** State coordinator for the Core-6 Video Virtual App, dual-engine player, OAuth sync, and downloads. */
class VideoHubController(
    private val gateway: VideoHubBridgeGateway,
    initialPreferredBackend: String = "auto",
) {
    constructor(
        context: Context,
        notificationListenerComponent: ComponentName? = null,
        initialPreferredBackend: String = "auto",
    ) : this(AndroidVideoHubBridgeGateway(context, notificationListenerComponent), initialPreferredBackend)

    private val _uiState = MutableStateFlow(VideoHubUiState(preferredBackendOverride = initialPreferredBackend))
    val uiState: StateFlow<VideoHubUiState> = _uiState.asStateFlow()

    @Volatile
    private var resolvedBackend: InstalledVideoBackend? = null

    fun setPreferredBackend(preferredTierOrPkg: String) {
        _uiState.update { it.copy(preferredBackendOverride = preferredTierOrPkg.trim().ifEmpty { "auto" }) }
        refreshActiveBackend()
    }

    fun selectSection(section: VideoHubSection) = _uiState.update { it.copy(activeFilter = section, errorMessage = null) }
    fun updateSearchQuery(query: String) = _uiState.update { it.copy(searchQuery = query) }
    fun setShowQuickDrawer(show: Boolean) = _uiState.update { it.copy(showQuickDrawer = show) }
    fun setActiveSocialSheet(sheet: String?) = _uiState.update { it.copy(activeSocialSheet = sheet) }
    fun setActiveSponsorNotice(notice: String?) = _uiState.update { it.copy(activeSponsorNotice = notice) }
    fun setAuthModalVisible(visible: Boolean) = _uiState.update { it.copy(isAuthModalVisible = visible, syncStatusMessage = null) }
    fun refreshNowPlaying() = _uiState.update { it.copy(nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot()) }

    fun toggleIncognito() {
        val next = !_uiState.value.incognitoMode
        val updated = _uiState.value.videoSettings.copy(incognitoMode = next)
        gateway.saveSettings(updated)
        _uiState.update { it.copy(incognitoMode = next, videoSettings = updated) }
    }

    fun loadSettings(): VideoSettingsConfig {
        val loaded = gateway.loadSettings()
        val lib = gateway.readLibrarySnapshot()
        _uiState.update {
            it.copy(
                videoSettings = loaded,
                incognitoMode = loaded.incognitoMode,
                authSession = gateway.currentAuthSession(),
                runtimeConfigVersion = gateway.getRuntimeConfigVersion(),
                downloads = gateway.listDownloads(),
                watchLaterItems = lib.watchLater.map { c -> c.toUiItem(VideoHubSection.WATCH_LATER) },
                watchLaterIds = lib.watchLater.mapTo(mutableSetOf()) { c -> c.id },
                subscribedChannelIds = lib.subscribedChannels.mapTo(mutableSetOf()) { c -> c.channelId.ifBlank { c.id } },
                bookmarks = lib.bookmarks,
                playlists = lib.playlists,
            )
        }
        return loaded
    }

    fun updateSettings(transform: (VideoSettingsConfig) -> VideoSettingsConfig): VideoSettingsConfig {
        val next = transform(_uiState.value.videoSettings)
        gateway.saveSettings(next)
        _uiState.update { s ->
            s.copy(
                videoSettings = next,
                incognitoMode = next.incognitoMode,
                recommendedItems = s.recommendedItems.filterWithSettings(next),
                subscriptionItems = s.subscriptionItems.filterWithSettings(next),
                liveItems = s.liveItems.filterWithSettings(next),
                searchResults = s.searchResults.filterWithSettings(next),
            )
        }
        return next
    }

    suspend fun refreshRuntimeConfig(): String {
        val version = gateway.refreshRuntimeConfig(_uiState.value.videoSettings)
        val health = gateway.checkHealthStatus()
        _uiState.update { it.copy(runtimeConfigVersion = version, healthStatus = health) }
        return version
    }

    suspend fun refreshHealth(): String =
        gateway.checkHealthStatus().also { h -> _uiState.update { it.copy(healthStatus = h) } }

    suspend fun startDeviceCodeSignIn() {
        val challenge = gateway.startDeviceCodeSignIn()
        _uiState.update {
            it.copy(
                deviceCodeChallenge = challenge,
                isAuthModalVisible = true,
                syncStatusMessage = if (challenge == null) "OAuth device flow unavailable." else null,
            )
        }
    }

    suspend fun pollDeviceCodeSignIn(): Boolean {
        val challenge = _uiState.value.deviceCodeChallenge ?: return false
        val sync = _uiState.value.videoSettings.syncAuthAcrossDevices
        val session = gateway.pollDeviceCodeSignIn(challenge, syncAcrossDevices = sync)
        _uiState.update {
            if (session != null) it.copy(authSession = session, deviceCodeChallenge = null, syncStatusMessage = if (sync) "Signed in & synced." else "Signed in locally.")
            else it.copy(syncStatusMessage = "Authorization pending.")
        }
        return session != null
    }

    suspend fun signOutEverywhere(): Boolean {
        val ok = gateway.signOutEverywhere(syncAcrossDevices = _uiState.value.videoSettings.syncAuthAcrossDevices)
        _uiState.update { it.copy(authSession = null, deviceCodeChallenge = null, syncStatusMessage = if (ok) "Signed out." else "Signed out locally.") }
        return ok
    }

    suspend fun syncYouTubeAuthFromHub() {
        val session = gateway.syncYouTubeAuthFromHub(syncAcrossDevices = _uiState.value.videoSettings.syncAuthAcrossDevices)
        _uiState.update { it.copy(authSession = session, syncStatusMessage = if (session?.isValid == true) "Account synchronized." else "No remote account found.") }
    }

    suspend fun loadFeeds(isAutoLoad: Boolean = false) {
        val settings = loadSettings()
        if (isAutoLoad && settings.disableAutoFeedRefresh && _uiState.value.hasAnyFeedContent) {
            _uiState.update { it.copy(isLoading = false, nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot()) }
            return
        }
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        val installed = gateway.discoverBackends()
        val active = gateway.resolveBackend(_uiState.value.preferredBackendOverride) ?: installed.firstOrNull()
        resolvedBackend = active

        var rec = emptyList<VideoHubItem>()
        var subs = emptyList<VideoHubItem>()
        var hist = emptyList<VideoHubItem>()
        var live = emptyList<VideoHubItem>()
        if (settings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            rec = safeCall("native rec") { gateway.loadNativeFeed("FEwhat_to_watch", settings) }.map { it.toUiItem(VideoHubSection.RECOMMENDED) }
            subs = safeCall("native subs") { gateway.loadNativeFeed("FEsubscriptions", settings) }.map { it.toUiItem(VideoHubSection.SUBSCRIPTIONS) }
            live = safeCall("native live") { gateway.loadNativeFeed("FEtrending", settings) }.filter { it.isLive }.map { it.toUiItem(VideoHubSection.LIVE) }
        }
        val library = gateway.readLibrarySnapshot()
        if (rec.isEmpty() && subs.isEmpty()) {
            val shelves = if (active != null) safeCall("shelves") { gateway.loadShelves(active) } else safeCall("fallback") { gateway.loadFallbackShelves() }
            rec = shelves.filter { it.kind == VideoFeedKind.RECOMMENDED || it.kind == VideoFeedKind.PLAYLISTS || it.kind == VideoFeedKind.CHANNEL }.flatMap { s -> s.items.map { it.toUiItem(VideoHubSection.RECOMMENDED) } }
            subs = shelves.filter { it.kind == VideoFeedKind.SUBSCRIPTIONS }.flatMap { s -> s.items.map { it.toUiItem(VideoHubSection.SUBSCRIPTIONS) } }
            hist = shelves.filter { it.kind == VideoFeedKind.HISTORY }.flatMap { s -> s.items.map { it.toUiItem(VideoHubSection.HISTORY) } }
        }
        if (hist.isEmpty()) hist = library.watchHistory.map { it.toUiItem(VideoHubSection.HISTORY) }

        val dRec = rec.distinctBy { it.videoId.ifBlank { it.id } }.filterWithSettings(settings)
        val dSubs = subs.distinctBy { it.videoId.ifBlank { it.id } }.filterWithSettings(settings)
        val dHist = hist.distinctBy { it.videoId.ifBlank { it.id } }
        val dLive = live.distinctBy { it.videoId.ifBlank { it.id } }.filterWithSettings(settings)
        val hasAny = dRec.isNotEmpty() || dSubs.isNotEmpty() || dHist.isNotEmpty() || dLive.isNotEmpty()
        _uiState.update {
            it.copy(
                activeBackend = active?.toBackendInfo(),
                installedBackends = installed.map(InstalledVideoBackend::toBackendInfo),
                recommendedItems = dRec, subscriptionItems = dSubs, historyItems = dHist, liveItems = dLive,
                isLoading = false,
                nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot(),
                errorMessage = if (active == null && !hasAny) "No supported video backend installed." else null,
                lastUpdatedEpochMs = if (hasAny || active != null) System.currentTimeMillis() else it.lastUpdatedEpochMs,
            )
        }
    }

    suspend fun refreshFeedsSilently(): Boolean {
        _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
        val sent = ensureActiveBackend()?.let { gateway.triggerSilentRefresh(it) } ?: false
        loadFeeds(isAutoLoad = false)
        _uiState.update { it.copy(isRefreshing = false) }
        return sent
    }

    suspend fun search(query: String): List<VideoHubItem> {
        val trimmed = query.trim()
        _uiState.update { it.copy(searchQuery = query, activeFilter = VideoHubSection.SEARCH, errorMessage = null) }
        if (trimmed.isEmpty()) return emptyList<VideoHubItem>().also { _uiState.update { s -> s.copy(searchResults = emptyList(), isSearching = false) } }
        val settings = _uiState.value.videoSettings
        _uiState.update { it.copy(isSearching = true) }
        if (settings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            val native = safeCall("native search") { gateway.searchNative(trimmed, settings) }.map { it.toUiItem(VideoHubSection.SEARCH) }.filterWithSettings(settings)
            if (native.isNotEmpty()) return native.also { _uiState.update { s -> s.copy(searchResults = native, isSearching = false) } }
        }
        val active = ensureActiveBackend()
        if (active == null || active.searchAuthority.isNullOrBlank()) {
            val fallback = safeCall("fallback search") { gateway.searchFallback(trimmed) }.map(VideoSearchResult::toUiItem).filterWithSettings(settings)
            if (fallback.isNotEmpty() || active == null) {
                _uiState.update { it.copy(searchResults = fallback, isSearching = false, errorMessage = if (fallback.isEmpty()) "No supported video backend installed." else null) }
                return fallback
            }
            val launched = gateway.launchSearch(active, trimmed)
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false, errorMessage = if (launched) null else "Could not open search in ${active.displayLabel}.") }
            return emptyList()
        }
        return safeCall("provider search") { gateway.searchProvider(active, trimmed) }.map(VideoSearchResult::toUiItem).filterWithSettings(settings)
            .also { res -> _uiState.update { it.copy(searchResults = res, isSearching = false) } }
    }

    suspend fun playVideoById(videoId: String, startSeconds: Long = 0L, finishOnEnded: Boolean = false): VideoHubActionResult {
        val trimmed = videoId.trim()
        if (trimmed.isEmpty()) return VideoHubActionResult(false, message = "Missing video identifier.")
        val settings = _uiState.value.videoSettings
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) {
            return launchPlaybackInternal(trimmed, startSeconds, finishOnEnded, _uiState.value.incognitoMode, false)
        }
        _uiState.update { it.copy(isResolvingPlayback = true, errorMessage = null, activeSponsorNotice = null) }
        val bundle = safeCallNullable("resolvePlayback") { gateway.resolvePlayback(trimmed, settings) }
        if (bundle == null) {
            _uiState.update { it.copy(isResolvingPlayback = false) }
            return launchPlaybackInternal(trimmed, startSeconds, finishOnEnded, _uiState.value.incognitoMode, false)
        }
        val playing = _uiState.value.activeItems.firstOrNull { it.videoId == trimmed } ?: VideoHubItem(
            id = bundle.videoId, videoId = bundle.videoId, title = bundle.title, channelName = bundle.channelName,
            channelId = bundle.channelId, thumbnailUrl = bundle.thumbnailUrl, durationMs = bundle.durationSec.coerceAtLeast(0L) * 1000L,
            isLive = bundle.isLive, deArrowApplied = bundle.deArrow != null, watchUrl = "https://www.youtube.com/watch?v=${bundle.videoId}",
        )
        if (!_uiState.value.incognitoMode) gateway.recordHistory(playing.toFeedCard())
        val hist = gateway.readLibrarySnapshot().watchHistory.map { it.toUiItem(VideoHubSection.HISTORY) }
        _uiState.update {
            it.copy(
                activePlayback = bundle, activePlayingItem = playing, activeStartSeconds = startSeconds.coerceAtLeast(0L),
                activeFinishOnEnded = finishOnEnded, isResolvingPlayback = false, commentsContinuation = bundle.commentsContinuation,
                liveChatContinuation = bundle.liveChatContinuation, comments = emptyList(), liveChat = emptyList(), historyItems = hist,
                nowPlayingSnapshot = VideoHubNowPlaying(bundle.title, bundle.channelName, bundle.thumbnailUrl, true, startSeconds.coerceAtLeast(0L) * 1000L, bundle.durationSec.coerceAtLeast(0L) * 1000L, "native"),
            )
        }
        val ytBackdrop = de.faserf.wallpaperstyle.MediaWallpaperPolicy.buildYouTubeBackdropUrls(bundle.videoId).firstOrNull().orEmpty()
        de.faserf.common.NowPlayingDreamBus.updateSource(
            de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_VIDEO,
            de.faserf.common.DreamNowPlayingSnapshot(
                title = bundle.title,
                artist = bundle.channelName,
                artworkUrl = bundle.thumbnailUrl,
                backdropUrl = ytBackdrop.ifBlank { bundle.thumbnailUrl },
                positionMs = startSeconds.coerceAtLeast(0L) * 1000L,
                durationMs = bundle.durationSec.coerceAtLeast(0L) * 1000L,
                isPlaying = true,
                source = de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_VIDEO,
                playbackStatus = de.faserf.wallpaperstyle.MediaPlaybackStatus.PLAYING,
            ),
        )
        return VideoHubActionResult(true, bundle.sourceTier)
    }

    fun dismissPlayer() {
        de.faserf.common.NowPlayingDreamBus.markSourceStopped(de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_VIDEO)
        _uiState.update {
            it.copy(activePlayback = null, activePlayingItem = null, activeStartSeconds = 0L, activeFinishOnEnded = false, showQuickDrawer = false, activeSocialSheet = null, activeSponsorNotice = null)
        }
    }

    fun enqueueVideo(item: VideoHubItem, playNext: Boolean = false) = _uiState.update { s ->
        val filtered = s.queue.filterNot { it.videoId.ifBlank { it.id } == item.videoId.ifBlank { item.id } }
        s.copy(queue = if (playNext) listOf(item) + filtered else filtered + item)
    }

    fun removeFromQueue(index: Int) = _uiState.update { s ->
        if (index !in s.queue.indices) s else s.copy(queue = s.queue.toMutableList().apply { removeAt(index) })
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) = _uiState.update { s ->
        if (fromIndex !in s.queue.indices || toIndex !in s.queue.indices) s
        else s.copy(queue = s.queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) })
    }

    fun toggleWatchLater(item: VideoHubItem): Boolean = gateway.toggleWatchLater(item.toFeedCard()).also {
        val snap = gateway.readLibrarySnapshot()
        _uiState.update { s -> s.copy(watchLaterItems = snap.watchLater.map { c -> c.toUiItem(VideoHubSection.WATCH_LATER) }, watchLaterIds = snap.watchLater.mapTo(mutableSetOf()) { c -> c.id }) }
    }

    fun toggleSubscription(channelId: String, channelName: String): Boolean = gateway.toggleSubscription(channelId, channelName).also {
        val snap = gateway.readLibrarySnapshot()
        _uiState.update { s -> s.copy(subscribedChannelIds = snap.subscribedChannels.mapTo(mutableSetOf()) { c -> c.channelId.ifBlank { c.id } }) }
    }

    fun addBookmark(videoId: String, title: String, positionMs: Long, note: String = "") {
        val pb = _uiState.value.activePlayback
        gateway.upsertBookmark(VideoBookmark(videoId, title, pb?.channelName.orEmpty(), positionMs.coerceAtLeast(0L), note.trim(), pb?.thumbnailUrl.orEmpty(), System.currentTimeMillis()))
        _uiState.update { it.copy(bookmarks = gateway.readLibrarySnapshot().bookmarks) }
    }

    fun deleteBookmark(id: String) {
        val target = _uiState.value.bookmarks.firstOrNull { "${it.videoId}@${it.positionMs}" == id || it.videoId == id }
        if (target != null) gateway.deleteBookmark(target.videoId, target.positionMs)
        else if (id.contains("@")) id.substringAfter("@").toLongOrNull()?.let { gateway.deleteBookmark(id.substringBefore("@"), it) }
        _uiState.update { it.copy(bookmarks = gateway.readLibrarySnapshot().bookmarks) }
    }

    suspend fun loadComments(videoId: String) {
        val cont = _uiState.value.commentsContinuation
        _uiState.update { it.copy(isLoadingComments = true) }
        val (items, nextToken) = safePairCall("comments") { gateway.fetchComments(videoId, cont, _uiState.value.videoSettings) }
        _uiState.update { it.copy(comments = if (cont.isBlank()) items else (it.comments + items).distinctBy { c -> c.id }, commentsContinuation = nextToken, isLoadingComments = false) }
    }

    suspend fun loadLiveChat() {
        val cont = _uiState.value.liveChatContinuation
        if (cont.isBlank()) return
        val (msgs, nextToken) = safeCallNullable("liveChat") { gateway.fetchLiveChat(cont) } ?: return
        _uiState.update { it.copy(liveChat = (it.liveChat + msgs).distinctBy { m -> m.id }.takeLast(120), liveChatContinuation = nextToken) }
    }

    fun requestDownload(item: VideoHubItem, audioOnly: Boolean = false): VideoDownloadItem? =
        gateway.requestDownload(item, audioOnly, _uiState.value.videoSettings).also { _uiState.update { s -> s.copy(downloads = gateway.listDownloads()) } }

    fun deleteDownload(videoId: String) {
        gateway.deleteDownload(videoId)
        _uiState.update { it.copy(downloads = gateway.listDownloads()) }
    }

    fun playVideo(item: VideoHubItem, incognito: Boolean = _uiState.value.incognitoMode, startSeconds: Long = 0L, addToQueue: Boolean = false): VideoHubActionResult =
        launchPlaybackInternal(item.watchUrl.ifBlank { item.videoId.ifBlank { item.id } }, startSeconds, true, incognito, addToQueue)

    fun playTrailer(urlOrId: String, incognito: Boolean = _uiState.value.incognitoMode): VideoHubActionResult =
        launchPlaybackInternal(urlOrId, 0L, true, incognito, false)

    fun openSection(kind: VideoHubShortcutKind): VideoHubActionResult = openSection(
        when (kind) {
            VideoHubShortcutKind.SUBSCRIPTIONS -> VideoFeedKind.SUBSCRIPTIONS
            VideoHubShortcutKind.HISTORY -> VideoFeedKind.HISTORY
            VideoHubShortcutKind.PLAYLISTS -> VideoFeedKind.PLAYLISTS
            VideoHubShortcutKind.CHANNELS -> VideoFeedKind.CHANNEL
        },
    )

    fun openSection(kind: VideoFeedKind): VideoHubActionResult {
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val ok = gateway.launchSection(active, kind)
        return VideoHubActionResult(ok, active.displayLabel, if (ok) null else "Could not open ${kind.name.lowercase()} in ${active.displayLabel}.")
    }

    fun openBackendSetup(): VideoHubActionResult {
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val ok = gateway.launchSetup(active)
        return VideoHubActionResult(ok, active.displayLabel, if (ok) null else "Could not open ${active.displayLabel}.")
    }

    fun togglePlayPause(): Boolean {
        val current = _uiState.value.nowPlayingSnapshot ?: gateway.readSessionSnapshot()?.toUiSnapshot()
        return (if (current?.isPlaying == true) gateway.transportPause() else gateway.transportPlay()).also { if (it) refreshNowPlaying() }
    }

    fun skipNext(): Boolean = gateway.transportNext().also { if (it) refreshNowPlaying() }
    fun skipPrevious(): Boolean = gateway.transportPrevious().also { if (it) refreshNowPlaying() }

    private fun launchPlaybackInternal(urlOrId: String, startSeconds: Long, finishOnEnded: Boolean, incognito: Boolean, addToQueue: Boolean): VideoHubActionResult {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return VideoHubActionResult(false, message = "Missing video identifier.")
        val active = ensureActiveBackend() ?: return missingBackendResult()
        val ok = gateway.launchPlayVideo(active, trimmed, startSeconds, finishOnEnded, incognito, addToQueue)
        return VideoHubActionResult(ok, active.displayLabel, if (ok) null else "Could not start playback in ${active.displayLabel}.")
    }

    private fun refreshActiveBackend() {
        val installed = gateway.discoverBackends()
        val active = gateway.resolveBackend(_uiState.value.preferredBackendOverride) ?: installed.firstOrNull()
        resolvedBackend = active
        _uiState.update { it.copy(activeBackend = active?.toBackendInfo(), installedBackends = installed.map(InstalledVideoBackend::toBackendInfo)) }
    }

    private fun ensureActiveBackend(): InstalledVideoBackend? {
        resolvedBackend?.let { return it }
        refreshActiveBackend()
        return resolvedBackend
    }

    private fun missingBackendResult(): VideoHubActionResult =
        VideoHubActionResult(false, message = "No supported video backend installed.").also { r -> _uiState.update { it.copy(errorMessage = r.message) } }

    private inline fun <T> safeCall(label: String, block: () -> List<T>): List<T> =
        try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); emptyList() }

    private inline fun <T> safePairCall(label: String, block: () -> Pair<List<T>, String>): Pair<List<T>, String> =
        try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); emptyList<T>() to "" }

    private inline fun <T> safeCallNullable(label: String, block: () -> T?): T? =
        try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); null }

    private companion object {
        const val TAG = "VideoHubController"
    }
}
