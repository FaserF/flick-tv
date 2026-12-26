// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import android.content.ComponentName
import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.common.NowPlayingDreamBus
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.enhancements.SponsorBlockChannelWhitelist
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videohub.player.VideoStreamSelector
import de.faserf.wallpaperstyle.MediaWallpaperSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** State coordinator for the Core-6 Video Virtual App, dual-engine player, OAuth sync, channels, and downloads. */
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
    val sponsorWhitelist = SponsorBlockChannelWhitelist()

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
    fun setAuthModalVisible(visible: Boolean) = _uiState.update {
        it.copy(isAuthModalVisible = visible, syncStatusMessage = null, importStatusMessage = null, accounts = gateway.listAuthAccounts())
    }
    fun refreshNowPlaying() = _uiState.update { it.copy(nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot()) }
    fun closeChannel() = _uiState.update { it.copy(activeChannelId = null, activeChannelName = "", channelVideos = emptyList(), isLoadingChannel = false) }

    fun toggleIncognito() {
        val next = !_uiState.value.incognitoMode
        val updated = _uiState.value.videoSettings.copy(incognitoMode = next)
        gateway.saveSettings(updated)
        _uiState.update { it.copy(incognitoMode = next, videoSettings = updated) }
    }

    fun toggleChannelWhitelist(channelId: String, channelName: String): Boolean {
        val allowed = !sponsorWhitelist.isWhitelisted(channelId, channelName)
        if (allowed) sponsorWhitelist.addChannel(channelId, channelName) else sponsorWhitelist.removeChannel(channelId, channelName)
        _uiState.update { it.copy(whitelistedChannelIds = sponsorWhitelist.snapshotChannelIds()) }
        return allowed
    }

    fun loadSettings(): VideoSettingsConfig {
        val loaded = gateway.loadSettings()
        val lib = gateway.readLibrarySnapshot()
        _uiState.update {
            it.copy(
                videoSettings = loaded, incognitoMode = loaded.incognitoMode,
                authSession = gateway.currentAuthSession(), accounts = gateway.listAuthAccounts(),
                runtimeConfigVersion = gateway.getRuntimeConfigVersion(), downloads = gateway.listDownloads(),
                watchLaterItems = lib.watchLater.map { c -> c.toUiItem(VideoHubSection.WATCH_LATER) },
                watchLaterIds = lib.watchLater.mapTo(mutableSetOf()) { c -> c.id },
                subscribedChannelIds = lib.subscribedChannels.mapTo(mutableSetOf()) { c -> c.channelId.ifBlank { c.id } },
                whitelistedChannelIds = sponsorWhitelist.snapshotChannelIds(), bookmarks = lib.bookmarks, playlists = lib.playlists,
            )
        }
        return loaded
    }

    fun updateSettings(transform: (VideoSettingsConfig) -> VideoSettingsConfig): VideoSettingsConfig {
        val next = transform(_uiState.value.videoSettings)
        gateway.saveSettings(next)
        _uiState.update { s ->
            s.copy(
                videoSettings = next, incognitoMode = next.incognitoMode,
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

    suspend fun refreshHealth(): String = gateway.checkHealthStatus().also { h -> _uiState.update { it.copy(healthStatus = h) } }

    suspend fun startDeviceCodeSignIn() {
        val challenge = gateway.startDeviceCodeSignIn()
        _uiState.update { it.copy(deviceCodeChallenge = challenge, isAuthModalVisible = true, syncStatusMessage = if (challenge == null) "OAuth device flow unavailable." else null) }
    }

    suspend fun pollDeviceCodeSignIn(): Boolean {
        val challenge = _uiState.value.deviceCodeChallenge ?: return false
        val sync = _uiState.value.videoSettings.syncAuthAcrossDevices
        val session = gateway.pollDeviceCodeSignIn(challenge, syncAcrossDevices = sync)
        _uiState.update {
            if (session != null) it.copy(authSession = session, accounts = gateway.listAuthAccounts(), deviceCodeChallenge = null, syncStatusMessage = if (sync) "Signed in & synced." else "Signed in locally.")
            else it.copy(syncStatusMessage = "Authorization pending.")
        }
        return session != null
    }

    suspend fun switchAccount(accountId: String): Boolean {
        val session = gateway.switchAuthAccount(accountId, _uiState.value.videoSettings.syncAuthAcrossDevices) ?: return false
        _uiState.update { it.copy(authSession = session, accounts = gateway.listAuthAccounts(), syncStatusMessage = "Switched account.") }
        return true
    }

    suspend fun removeAccount(accountId: String): Boolean {
        val removed = gateway.removeAuthAccount(accountId, _uiState.value.videoSettings.syncAuthAcrossDevices)
        if (removed) _uiState.update { it.copy(authSession = gateway.currentAuthSession(), accounts = gateway.listAuthAccounts(), syncStatusMessage = "Account removed.") }
        return removed
    }

    suspend fun signOutEverywhere(): Boolean {
        val ok = gateway.signOutEverywhere(syncAcrossDevices = _uiState.value.videoSettings.syncAuthAcrossDevices)
        _uiState.update { it.copy(authSession = null, accounts = emptyList(), deviceCodeChallenge = null, syncStatusMessage = if (ok) "Signed out." else "Signed out locally.") }
        return ok
    }

    suspend fun syncYouTubeAuthFromHub() {
        val session = gateway.syncYouTubeAuthFromHub(syncAcrossDevices = _uiState.value.videoSettings.syncAuthAcrossDevices)
        _uiState.update { it.copy(authSession = session, accounts = gateway.listAuthAccounts(), syncStatusMessage = if (session?.isValid == true) "Account synchronized." else "No remote account found.") }
    }

    fun importSubscriptions(rawContent: String): Int {
        val count = gateway.importSubscriptions(rawContent)
        val snap = gateway.readLibrarySnapshot()
        _uiState.update {
            it.copy(
                subscribedChannelIds = snap.subscribedChannels.mapTo(mutableSetOf()) { c -> c.channelId.ifBlank { c.id } },
                importStatusMessage = if (count > 0) "Imported $count channels." else "No valid channels found in import.",
            )
        }
        return count
    }

    suspend fun openChannel(channelId: String, channelName: String = "") {
        val clean = channelId.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(activeChannelId = clean, activeChannelName = channelName.ifBlank { clean }, isLoadingChannel = true, channelVideos = emptyList(), isPlayerMinimized = it.activePlayback != null) }
        val videos = safeCall("channel") { gateway.loadChannelVideos(clean, _uiState.value.videoSettings) }.map { it.toUiItem(VideoHubSection.SUBSCRIPTIONS) }
        _uiState.update { it.copy(channelVideos = videos.distinctBy { v -> v.videoId.ifBlank { v.id } }, isLoadingChannel = false) }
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

        var rec = emptyList<VideoHubItem>(); var subs = emptyList<VideoHubItem>(); var hist = emptyList<VideoHubItem>(); var live = emptyList<VideoHubItem>()
        val tokens = mutableMapOf<VideoHubSection, String>()
        if (settings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            val recPage = safePairCall("native rec") { gateway.loadNativeFeedPage("FEwhat_to_watch", "", settings) }
            val subPage = safePairCall("native subs") { gateway.loadNativeFeedPage("FEsubscriptions", "", settings) }
            val livePage = safePairCall("native live") { gateway.loadNativeFeedPage("FEtrending", "", settings) }
            rec = recPage.first.map { it.toUiItem(VideoHubSection.RECOMMENDED) }
            subs = subPage.first.map { it.toUiItem(VideoHubSection.SUBSCRIPTIONS) }
            live = livePage.first.filter { it.isLive }.map { it.toUiItem(VideoHubSection.LIVE) }
            if (recPage.second.isNotBlank()) tokens[VideoHubSection.RECOMMENDED] = recPage.second
            if (subPage.second.isNotBlank()) tokens[VideoHubSection.SUBSCRIPTIONS] = subPage.second
            if (livePage.second.isNotBlank()) tokens[VideoHubSection.LIVE] = livePage.second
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
                activeBackend = active?.toBackendInfo(), installedBackends = installed.map(InstalledVideoBackend::toBackendInfo),
                recommendedItems = dRec, subscriptionItems = dSubs, historyItems = dHist, liveItems = dLive,
                feedContinuations = tokens, isLoading = false, nowPlayingSnapshot = gateway.readSessionSnapshot()?.toUiSnapshot(),
                errorMessage = if (active == null && !hasAny) "No supported video backend installed." else null,
                lastUpdatedEpochMs = if (hasAny || active != null) System.currentTimeMillis() else it.lastUpdatedEpochMs,
            )
        }
    }

    suspend fun loadMoreActiveSection(): Int {
        val cur = _uiState.value
        if (cur.isLoadingMore) return 0
        val settings = cur.videoSettings
        if (cur.activeFilter == VideoHubSection.SEARCH) {
            val tok = cur.searchContinuation.takeIf { it.isNotBlank() } ?: return 0
            _uiState.update { it.copy(isLoadingMore = true) }
            val (cards, nextTok) = safePairCall("search more") { gateway.searchNativePage(cur.searchQuery, tok, settings) }
            val appended = cards.map { it.toUiItem(VideoHubSection.SEARCH) }.filterWithSettings(settings)
            _uiState.update { s -> s.copy(searchResults = (s.searchResults + appended).distinctBy { it.videoId.ifBlank { it.id } }, searchContinuation = nextTok, isLoadingMore = false) }
            return appended.size
        }
        val tok = cur.feedContinuations[cur.activeFilter].orEmpty()
        val browseId = VideoHubPlaybackHelper.browseIdForSection(cur.activeFilter)
        if (tok.isBlank() || browseId.isBlank()) return 0
        _uiState.update { it.copy(isLoadingMore = true) }
        val (cards, nextTok) = safePairCall("feed more") { gateway.loadNativeFeedPage(browseId, tok, settings) }
        val appended = cards.map { it.toUiItem(cur.activeFilter) }.filterWithSettings(settings).let { list ->
            if (cur.activeFilter == VideoHubSection.LIVE) list.filter { it.isLive } else list
        }
        _uiState.update { s -> VideoHubPlaybackHelper.appendPagedSection(s, cur.activeFilter, appended, nextTok) }
        return appended.size
    }

    suspend fun refreshFeedsSilently(): Boolean {
        _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
        val sent = ensureActiveBackend()?.let { gateway.triggerSilentRefresh(it) } ?: false
        loadFeeds(isAutoLoad = false)
        _uiState.update { it.copy(isRefreshing = false) }
        return sent
    }

    suspend fun search(query: String): List<VideoHubItem> =
        executeSearch(query = query, allowExternalLaunch = true, updateUiState = true)

    /**
     * Side-effect-free search for background/global launcher autocomplete:
     * never launches external apps (`launchSearch`) and never mutates interactive Video Hub [uiState].
     */
    suspend fun searchQuietly(query: String): List<VideoHubItem> =
        executeSearch(query = query, allowExternalLaunch = false, updateUiState = false)

    private suspend fun executeSearch(
        query: String,
        allowExternalLaunch: Boolean,
        updateUiState: Boolean,
    ): List<VideoHubItem> {
        val trimmed = query.trim()
        if (updateUiState) {
            _uiState.update { it.copy(searchQuery = query, activeFilter = VideoHubSection.SEARCH, errorMessage = null) }
        }
        if (trimmed.isEmpty()) {
            if (updateUiState) {
                _uiState.update { s -> s.copy(searchResults = emptyList(), searchContinuation = "", isSearching = false) }
            }
            return emptyList()
        }
        val settings = _uiState.value.videoSettings
        if (updateUiState) _uiState.update { it.copy(isSearching = true) }
        if (settings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            val (cards, cont) = safePairCall("native search") { gateway.searchNativePage(trimmed, "", settings) }
            val native = cards.map { it.toUiItem(VideoHubSection.SEARCH) }.filterWithSettings(settings)
            if (native.isNotEmpty()) {
                if (updateUiState) {
                    _uiState.update { s -> s.copy(searchResults = native, searchContinuation = cont, isSearching = false) }
                }
                return native
            }
        }
        val active = if (updateUiState) ensureActiveBackend() else _uiState.value.activeBackend ?: gateway.resolveBackend(settings.preferredPackageOrTier)
        if (active == null || active.searchAuthority.isNullOrBlank()) {
            val fallback = safeCall("fallback search") { gateway.searchFallback(trimmed) }.map(VideoSearchResult::toUiItem).filterWithSettings(settings)
            if (fallback.isNotEmpty() || active == null || !allowExternalLaunch) {
                if (updateUiState) {
                    _uiState.update { s ->
                        s.copy(
                            searchResults = fallback,
                            searchContinuation = "",
                            isSearching = false,
                            errorMessage = if (fallback.isEmpty() && active == null) "No supported video backend installed." else null,
                        )
                    }
                }
                return fallback
            }
            val launched = gateway.launchSearch(active, trimmed)
            if (updateUiState) {
                _uiState.update { it.copy(searchResults = emptyList(), searchContinuation = "", isSearching = false, errorMessage = if (launched) null else "Could not open search in ${active.displayLabel}.") }
            }
            return emptyList()
        }
        return safeCall("provider search") { gateway.searchProvider(active, trimmed) }.map(VideoSearchResult::toUiItem).filterWithSettings(settings)
            .also { res ->
                if (updateUiState) {
                    _uiState.update { s -> s.copy(searchResults = res, searchContinuation = "", isSearching = false) }
                }
            }
    }

    suspend fun playVideoById(videoId: String, startSeconds: Long = 0L, finishOnEnded: Boolean = false): VideoHubActionResult {
        val trimmed = videoId.trim()
        if (trimmed.isEmpty()) return VideoHubActionResult(false, message = "Missing video identifier.")
        val settings = _uiState.value.videoSettings
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return launchPlaybackInternal(trimmed, startSeconds, finishOnEnded, _uiState.value.incognitoMode, false)
        _uiState.update { it.copy(isResolvingPlayback = true, errorMessage = null, activeSponsorNotice = null) }
        val bundle = safeCallNullable("resolvePlayback") { gateway.resolvePlayback(trimmed, settings) }
        if (bundle == null) {
            _uiState.update { it.copy(isResolvingPlayback = false) }
            return launchPlaybackInternal(trimmed, startSeconds, finishOnEnded, _uiState.value.incognitoMode, false)
        }
        return activatePlaybackBundle(bundle, startSeconds, finishOnEnded)
    }

    fun playOfflineDownload(download: VideoDownloadItem): VideoHubActionResult {
        val bundle = VideoStreamSelector.buildOfflinePlaybackBundle(download) ?: return VideoHubActionResult(false, message = "Offline file is not ready.")
        return activatePlaybackBundle(bundle, startSeconds = 0L, finishOnEnded = false)
    }

    suspend fun playPlaylist(playlist: VideoPlaylistRef): VideoHubActionResult {
        val ids = playlist.itemIds.map(String::trim).filter(String::isNotEmpty)
        if (ids.isEmpty()) return VideoHubActionResult(false, message = "Playlist is empty.")
        _uiState.update { it.copy(queue = ids.drop(1).map { vid -> VideoHubItem(id = vid, videoId = vid, title = "${playlist.title} · $vid") }) }
        return playVideoById(ids.first())
    }

    fun addVideoToPlaylist(playlistTitle: String, videoId: String) {
        if (videoId.isBlank()) return
        gateway.upsertPlaylist(VideoHubPlaybackHelper.buildPlaylistUpsert(_uiState.value.playlists, playlistTitle, videoId))
        _uiState.update { it.copy(playlists = gateway.readLibrarySnapshot().playlists) }
    }

    fun minimizePlayer(currentPositionMs: Long = _uiState.value.activePositionMs) {
        val pos = currentPositionMs.coerceAtLeast(0L)
        _uiState.update { s ->
            val pb = s.activePlayback ?: return@update s
            s.copy(
                isPlayerMinimized = true, activePositionMs = pos, activeStartSeconds = pos / 1000L, showQuickDrawer = false, activeSocialSheet = null,
                nowPlayingSnapshot = s.nowPlayingSnapshot?.copy(positionMs = pos) ?: VideoHubNowPlaying(pb.title, pb.channelName, pb.thumbnailUrl, true, pos, pb.durationSec.coerceAtLeast(0L) * 1000L, "native"),
            )
        }
    }

    fun restorePlayer() = _uiState.update { s -> if (s.activePlayback == null) s else s.copy(isPlayerMinimized = false, activeChannelId = null) }
    fun updatePlaybackPosition(positionMs: Long) = _uiState.update { s -> val p = positionMs.coerceAtLeast(0L); s.copy(activePositionMs = p, nowPlayingSnapshot = s.nowPlayingSnapshot?.copy(positionMs = p)) }

    fun dismissPlayer() {
        NowPlayingDreamBus.markSourceStopped(MediaWallpaperSource.INTEGRATED_VIDEO)
        _uiState.update { it.copy(activePlayback = null, activePlayingItem = null, activeStartSeconds = 0L, activePositionMs = 0L, isPlayerMinimized = false, activeFinishOnEnded = false, showQuickDrawer = false, activeSocialSheet = null, activeSponsorNotice = null, nowPlayingSnapshot = null) }
    }

    fun enqueueVideo(item: VideoHubItem, playNext: Boolean = false) = _uiState.update { s ->
        val filtered = s.queue.filterNot { it.videoId.ifBlank { it.id } == item.videoId.ifBlank { item.id } }
        s.copy(queue = if (playNext) listOf(item) + filtered else filtered + item)
    }
    fun removeFromQueue(index: Int) = _uiState.update { s -> if (index !in s.queue.indices) s else s.copy(queue = s.queue.toMutableList().apply { removeAt(index) }) }
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = _uiState.update { s -> if (fromIndex !in s.queue.indices || toIndex !in s.queue.indices) s else s.copy(queue = s.queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }) }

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

    suspend fun loadCommentReplies(videoId: String, comment: VideoComment): List<VideoComment> {
        if (comment.continuationToken.isBlank()) return emptyList()
        val (replies, _) = safePairCall("comment replies") { gateway.fetchComments(videoId, comment.continuationToken, _uiState.value.videoSettings) }
        _uiState.update { s -> s.copy(commentReplies = s.commentReplies + (comment.id to replies)) }
        return replies
    }

    suspend fun loadLiveChat() {
        val cont = _uiState.value.liveChatContinuation.takeIf { it.isNotBlank() } ?: return
        val (msgs, nextToken) = safeCallNullable("liveChat") { gateway.fetchLiveChat(cont) } ?: return
        _uiState.update { it.copy(liveChat = (it.liveChat + msgs).distinctBy { m -> m.id }.takeLast(120), liveChatContinuation = nextToken) }
    }

    fun requestDownload(item: VideoHubItem, audioOnly: Boolean = false): VideoDownloadItem? =
        gateway.requestDownload(item, audioOnly, _uiState.value.videoSettings).also { _uiState.update { s -> s.copy(downloads = gateway.listDownloads()) } }
    fun deleteDownload(videoId: String) { gateway.deleteDownload(videoId); _uiState.update { it.copy(downloads = gateway.listDownloads()) } }
    fun playVideo(item: VideoHubItem, incognito: Boolean = _uiState.value.incognitoMode, startSeconds: Long = 0L, addToQueue: Boolean = false): VideoHubActionResult =
        launchPlaybackInternal(item.watchUrl.ifBlank { item.videoId.ifBlank { item.id } }, startSeconds, true, incognito, addToQueue)
    fun playTrailer(urlOrId: String, incognito: Boolean = _uiState.value.incognitoMode): VideoHubActionResult = launchPlaybackInternal(urlOrId, 0L, true, incognito, false)
    fun openSection(kind: VideoHubShortcutKind): VideoHubActionResult = openSection(when (kind) { VideoHubShortcutKind.SUBSCRIPTIONS -> VideoFeedKind.SUBSCRIPTIONS; VideoHubShortcutKind.HISTORY -> VideoFeedKind.HISTORY; VideoHubShortcutKind.PLAYLISTS -> VideoFeedKind.PLAYLISTS; VideoHubShortcutKind.CHANNELS -> VideoFeedKind.CHANNEL })
    fun openSection(kind: VideoFeedKind): VideoHubActionResult { val a = ensureActiveBackend() ?: return missingBackendResult(); val ok = gateway.launchSection(a, kind); return VideoHubActionResult(ok, a.displayLabel, if (ok) null else "Could not open ${kind.name.lowercase()} in ${a.displayLabel}.") }
    fun openBackendSetup(): VideoHubActionResult { val a = ensureActiveBackend() ?: return missingBackendResult(); val ok = gateway.launchSetup(a); return VideoHubActionResult(ok, a.displayLabel, if (ok) null else "Could not open ${a.displayLabel}.") }
    fun togglePlayPause(): Boolean { val cur = _uiState.value.nowPlayingSnapshot ?: gateway.readSessionSnapshot()?.toUiSnapshot(); return (if (cur?.isPlaying == true) gateway.transportPause() else gateway.transportPlay()).also { if (it) refreshNowPlaying() } }
    fun skipNext(): Boolean = gateway.transportNext().also { if (it) refreshNowPlaying() }
    fun skipPrevious(): Boolean = gateway.transportPrevious().also { if (it) refreshNowPlaying() }

    private fun activatePlaybackBundle(bundle: VideoPlaybackBundle, startSeconds: Long, finishOnEnded: Boolean): VideoHubActionResult {
        val playing = VideoHubPlaybackHelper.resolvePlayingItem(_uiState.value, bundle)
        if (!_uiState.value.incognitoMode && bundle.sourceTier != "offline") gateway.recordHistory(playing.toFeedCard())
        val hist = gateway.readLibrarySnapshot().watchHistory.map { it.toUiItem(VideoHubSection.HISTORY) }
        val posMs = startSeconds.coerceAtLeast(0L) * 1000L
        _uiState.update {
            it.copy(
                activePlayback = bundle, activePlayingItem = playing, activeStartSeconds = startSeconds.coerceAtLeast(0L),
                activePositionMs = posMs, isPlayerMinimized = false, activeFinishOnEnded = finishOnEnded, isResolvingPlayback = false,
                commentsContinuation = bundle.commentsContinuation, liveChatContinuation = bundle.liveChatContinuation,
                comments = emptyList(), commentReplies = emptyMap(), liveChat = emptyList(), historyItems = hist,
                nowPlayingSnapshot = VideoHubNowPlaying(bundle.title, bundle.channelName, bundle.thumbnailUrl, true, posMs, bundle.durationSec.coerceAtLeast(0L) * 1000L, "native"),
            )
        }
        VideoHubPlaybackHelper.publishNowPlaying(bundle, posMs)
        return VideoHubActionResult(true, bundle.sourceTier)
    }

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

    private fun ensureActiveBackend(): InstalledVideoBackend? = resolvedBackend ?: run { refreshActiveBackend(); resolvedBackend }
    private fun missingBackendResult(): VideoHubActionResult = VideoHubActionResult(false, message = "No supported video backend installed.").also { r -> _uiState.update { it.copy(errorMessage = r.message) } }
    private inline fun <T> safeCall(label: String, block: () -> List<T>): List<T> = try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); emptyList() }
    private inline fun <T> safePairCall(label: String, block: () -> Pair<List<T>, String>): Pair<List<T>, String> = try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); emptyList<T>() to "" }
    private inline fun <T> safeCallNullable(label: String, block: () -> T?): T? = try { block() } catch (e: RuntimeException) { FaserfLogger.w(TAG, "Failed $label", e); null }

    private companion object {
        const val TAG = "VideoHubController"
    }
}
