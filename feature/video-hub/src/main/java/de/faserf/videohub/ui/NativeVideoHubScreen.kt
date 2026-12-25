// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videohub.R
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoHubController
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem
import de.faserf.videohub.VideoHubSection
import de.faserf.videohub.VideoHubUiState
import de.faserf.videohub.player.NativeVideoPlayerScreen
import kotlinx.coroutines.launch

/**
 * Unified Native Video Hub screen supporting TV (`TV_TONAL_GLASS`, D-Pad rail & cards),
 * Phone (M3 Expressive + Liquid Glass toggle, floating bottom bar), all 8 sections with
 * continuation pagination, Channel Pages, playable Playlists & Offline Downloads,
 * Multi-Account + OPML/NewPipe/Takeout Import + Lounge Pairing modal, persistent Mini-PiP,
 * and [NativeVideoPlayerScreen] with 1-tap "Listen in Music" handoff.
 */
@Composable
fun NativeVideoHubScreen(
    controller: VideoHubController,
    configStore: EcosystemConfigStore,
    isTv: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onPlayAudioOnly: ((videoId: String, title: String, streamUrl: String) -> Unit)? = null,
    onOpenShorts: ((videoId: String?) -> Unit)? = null,
    onSwitchToMusic: ((videoId: String, positionMs: Long, handoffUri: String) -> Unit)? = null,
    initialVideoId: String? = null,
    finishOnEnded: Boolean = false,
    onVideoEnded: (() -> Unit)? = null,
) {
    val state by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val liquidGlass = state.videoSettings.liquidGlassEnabled

    LaunchedEffect(Unit) {
        controller.loadFeeds(isAutoLoad = true)
        if (!initialVideoId.isNullOrBlank()) {
            controller.playVideoById(initialVideoId, startSeconds = 0L, finishOnEnded = finishOnEnded)
        }
    }

    val playback = state.activePlayback
    if (playback != null && !state.isPlayerMinimized) {
        NativeVideoPlayerScreen(
            controller = controller,
            state = state,
            bundle = playback,
            isTv = isTv,
            onBack = {
                controller.dismissPlayer()
                if (finishOnEnded) onVideoEnded?.invoke()
            },
            onMinimize = if (finishOnEnded) null else { posMs -> controller.minimizePlayer(posMs) },
            onVideoEnded = {
                controller.dismissPlayer()
                onVideoEnded?.invoke()
            },
            onPlayAudioOnly = onPlayAudioOnly,
            onSwitchToMusic = onSwitchToMusic,
            onOpenChannel = { chId, chName -> scope.launch { controller.openChannel(chId, chName) } },
        )
        return
    }

    val activeChannelId = state.activeChannelId
    if (activeChannelId != null) {
        VideoChannelPageScreen(
            channelId = activeChannelId,
            channelName = state.activeChannelName,
            videos = state.channelVideos,
            playlists = state.playlists,
            watchLaterIds = state.watchLaterIds,
            isSubscribed = activeChannelId in state.subscribedChannelIds,
            isWhitelisted = controller.sponsorWhitelist.isWhitelisted(activeChannelId, state.activeChannelName),
            isLoading = state.isLoadingChannel,
            isTv = isTv,
            onBack = controller::closeChannel,
            onToggleSubscribe = { controller.toggleSubscription(activeChannelId, state.activeChannelName) },
            onToggleWhitelist = { controller.toggleChannelWhitelist(activeChannelId, state.activeChannelName) },
            onPlayVideo = { item ->
                val vid = item.videoId.ifBlank { item.id }
                if (item.isShort && state.videoSettings.redirectShortsToShortsApp && onOpenShorts != null) {
                    controller.closeChannel()
                    onOpenShorts(vid)
                } else {
                    scope.launch { controller.closeChannel(); controller.playVideoById(vid) }
                }
            },
            onPlayPlaylist = { pl -> scope.launch { controller.closeChannel(); controller.playPlaylist(pl) } },
            onToggleWatchLater = { controller.toggleWatchLater(it) },
            onDownload = { controller.requestDownload(it, audioOnly = false) },
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        )
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(VideoHubDesign.SurfaceBase)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val isCompactLandscape = maxHeight < 480.dp
        val openChannel: (VideoHubItem) -> Unit = { item ->
            val chId = item.channelId.ifBlank { item.channelName }
            if (chId.isNotBlank()) scope.launch { controller.openChannel(chId, item.channelName) }
        }
        val expandMiniPlayer: () -> Unit = {
            if (state.activePlayback != null) {
                controller.restorePlayer()
            } else {
                state.activePlayingItem?.let { item ->
                    scope.launch { controller.playVideoById(item.videoId.ifBlank { item.id }, startSeconds = state.activePositionMs / 1000L) }
                }
            }
        }

        if (isTv) {
            Row(modifier = Modifier.fillMaxSize()) {
                VideoHubTvRail(
                    activeSection = state.activeFilter,
                    incognito = state.incognitoMode,
                    isSignedIn = state.isSignedIn,
                    onSelect = controller::selectSection,
                    onToggleIncognito = controller::toggleIncognito,
                    onOpenAuth = { controller.setAuthModalVisible(true) },
                    onRefresh = { scope.launch { controller.refreshFeedsSilently() } },
                    onSettings = onOpenSettings,
                    onBack = onBack,
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(top = if (isCompactLandscape) 8.dp else 16.dp, end = 20.dp),
                ) {
                    VideoHubHeaderBar(
                        title = stringResource(R.string.video_title),
                        configVersion = state.runtimeConfigVersion,
                        incognito = state.incognitoMode,
                        liquidGlass = liquidGlass,
                        isSignedIn = state.isSignedIn,
                        compact = isCompactLandscape,
                        onBack = null,
                        onToggleIncognito = controller::toggleIncognito,
                        onToggleGlass = { controller.updateSettings { it.copy(liquidGlassEnabled = !it.liquidGlassEnabled) } },
                        onOpenAuth = { controller.setAuthModalVisible(true) },
                        onRefresh = { scope.launch { controller.refreshFeedsSilently() } },
                        onSettings = onOpenSettings,
                    )
                    if (state.activeFilter == VideoHubSection.SEARCH) {
                        VideoHubSearchBar(state.searchQuery, state.isSearching, controller::updateSearchQuery) {
                            scope.launch { controller.search(state.searchQuery) }
                        }
                    }
                    SectionContent(
                        state = state, isTv = true, compact = isCompactLandscape,
                        onPlay = { vid, sec -> scope.launch { controller.playVideoById(vid, startSeconds = sec) } },
                        onPlayPlaylist = { pl -> scope.launch { controller.playPlaylist(pl) } },
                        onPlayOffline = { dl -> controller.playOfflineDownload(dl) },
                        onOpenChannel = openChannel,
                        onToggleWatchLater = controller::toggleWatchLater,
                        onDownload = { controller.requestDownload(it, audioOnly = false) },
                        onDeleteBookmark = controller::deleteBookmark,
                        onDeleteDownload = controller::deleteDownload,
                        onLoadMore = { scope.launch { controller.loadMoreActiveSection() } },
                        onRetry = { scope.launch { controller.loadFeeds(isAutoLoad = false) } },
                        modifier = Modifier.weight(1f),
                    )
                    state.nowPlayingSnapshot?.let { snap ->
                        VideoHubMiniPlayerBar(
                            snapshot = snap, liquidGlass = liquidGlass, onExpand = expandMiniPlayer,
                            onTogglePlayPause = controller::togglePlayPause, onNext = controller::skipNext, onClose = controller::dismissPlayer,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                VideoHubHeaderBar(
                    title = stringResource(R.string.video_title),
                    configVersion = state.runtimeConfigVersion,
                    incognito = state.incognitoMode,
                    liquidGlass = liquidGlass,
                    isSignedIn = state.isSignedIn,
                    compact = isCompactLandscape,
                    onBack = onBack,
                    onToggleIncognito = controller::toggleIncognito,
                    onToggleGlass = { controller.updateSettings { it.copy(liquidGlassEnabled = !it.liquidGlassEnabled) } },
                    onOpenAuth = { controller.setAuthModalVisible(true) },
                    onRefresh = { scope.launch { controller.refreshFeedsSilently() } },
                    onSettings = onOpenSettings,
                )
                if (state.activeFilter == VideoHubSection.SEARCH) {
                    VideoHubSearchBar(state.searchQuery, state.isSearching, controller::updateSearchQuery) {
                        scope.launch { controller.search(state.searchQuery) }
                    }
                }
                if (!isTv && onOpenShorts != null) {
                    androidx.compose.material3.TextButton(
                        onClick = { onOpenShorts(null) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text("Shorts →", color = VideoHubDesign.AccentPurple)
                    }
                }
                SectionContent(
                    state = state, isTv = false, compact = isCompactLandscape,
                    onPlay = { vid, sec ->
                        val allItems = state.recommendedItems + state.subscriptionItems + state.historyItems + state.watchLaterItems
                        val isShort = allItems.any { (it.videoId.ifBlank { it.id }) == vid && it.isShort }
                        if (isShort && state.videoSettings.redirectShortsToShortsApp && onOpenShorts != null) {
                            onOpenShorts(vid)
                        } else {
                            scope.launch { controller.playVideoById(vid, startSeconds = sec) }
                        }
                    },
                    onPlayPlaylist = { pl -> scope.launch { controller.playPlaylist(pl) } },
                    onPlayOffline = { dl -> controller.playOfflineDownload(dl) },
                    onOpenChannel = openChannel,
                    onToggleWatchLater = controller::toggleWatchLater,
                    onDownload = { controller.requestDownload(it, audioOnly = false) },
                    onDeleteBookmark = controller::deleteBookmark,
                    onDeleteDownload = controller::deleteDownload,
                    onLoadMore = { scope.launch { controller.loadMoreActiveSection() } },
                    onRetry = { scope.launch { controller.loadFeeds(isAutoLoad = false) } },
                    modifier = Modifier.weight(1f),
                )
                state.nowPlayingSnapshot?.let { snap ->
                    VideoHubMiniPlayerBar(
                        snapshot = snap, liquidGlass = liquidGlass, onExpand = expandMiniPlayer,
                        onTogglePlayPause = controller::togglePlayPause, onNext = controller::skipNext, onClose = controller::dismissPlayer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                VideoHubPhoneBottomNavBar(
                    activeSection = state.activeFilter, liquidGlass = liquidGlass, onSelect = controller::selectSection,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = if (isCompactLandscape) 4.dp else 8.dp),
                )
            }
        }

        if (state.isResolvingPlayback) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = VideoHubDesign.AccentRed)
                    Text(stringResource(R.string.video_resolving_stream), color = Color.White, fontSize = 13.sp)
                }
            }
        }

        if (state.isAuthModalVisible) {
            VideoHubAccountAndImportDialog(
                authSession = state.authSession,
                accounts = state.accounts,
                challenge = state.deviceCodeChallenge,
                syncAcrossDevices = state.videoSettings.syncAuthAcrossDevices,
                statusMessage = state.syncStatusMessage,
                importStatusMessage = state.importStatusMessage,
                activeVideoId = state.activePlayback?.videoId ?: state.activePlayingItem?.videoId,
                onStartFlow = { scope.launch { controller.startDeviceCodeSignIn() } },
                onPoll = { scope.launch { controller.pollDeviceCodeSignIn() } },
                onSyncHub = { scope.launch { controller.syncYouTubeAuthFromHub() } },
                onSwitchAccount = { id -> scope.launch { controller.switchAccount(id) } },
                onRemoveAccount = { id -> scope.launch { controller.removeAccount(id) } },
                onSignOutEverywhere = { scope.launch { controller.signOutEverywhere() } },
                onImportSubscriptions = { raw -> controller.importSubscriptions(raw) },
                onDismiss = { controller.setAuthModalVisible(false) },
            )
        }
    }
}

@Composable
private fun SectionContent(
    state: VideoHubUiState,
    isTv: Boolean,
    compact: Boolean,
    onPlay: (videoId: String, startSec: Long) -> Unit,
    onPlayPlaylist: (VideoPlaylistRef) -> Unit,
    onPlayOffline: (VideoDownloadItem) -> Unit,
    onOpenChannel: (VideoHubItem) -> Unit,
    onToggleWatchLater: (VideoHubItem) -> Boolean,
    onDownload: (VideoHubItem) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onDeleteDownload: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        when {
            state.isLoading && !state.hasAnyFeedContent -> CircularProgressIndicator(color = VideoHubDesign.AccentBrand, modifier = Modifier.align(Alignment.Center))
            state.activeFilter == VideoHubSection.PLAYLISTS -> Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                VideoHubPlaylistsRow(state.playlists, state.downloads, onPlayPlaylist, onPlayOffline, onDeleteDownload)
            }
            state.activeFilter == VideoHubSection.BOOKMARKS -> Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                VideoHubBookmarksList(state.bookmarks, onOpen = { bm -> onPlay(bm.videoId, bm.positionMs / 1000L) }, onDelete = onDeleteBookmark)
            }
            state.activeItems.isEmpty() -> {
                val cleanSubtitle = state.errorMessage?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("Tier ", ignoreCase = true) }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = if (compact) 8.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    FaserfEmptyStateCard(
                        title = stringResource(if (state.activeFilter == VideoHubSection.SEARCH) R.string.video_empty_search else R.string.video_empty_feed),
                        subtitle = cleanSubtitle,
                        icon = if (state.activeFilter == VideoHubSection.SEARCH) Icons.Default.Search else Icons.Default.VideoLibrary,
                        actionLabel = stringResource(R.string.video_retry),
                        onAction = onRetry,
                        accentColor = VideoHubDesign.AccentBrand,
                        compact = compact,
                        modifier = Modifier.widthIn(max = 460.dp),
                    )
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isTv) 220.dp else 170.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.activeItems, key = { it.id }) { item ->
                    VideoHubItemCard(
                        item = item, isTv = isTv,
                        isSavedWatchLater = (item.videoId.ifBlank { item.id }) in state.watchLaterIds,
                        onPlay = { onPlay(item.videoId.ifBlank { item.id }, 0L) },
                        onToggleWatchLater = { onToggleWatchLater(item) },
                        onDownload = { onDownload(item) },
                        onOpenChannel = if (item.channelId.isNotBlank() || item.channelName.isNotBlank()) { { onOpenChannel(item) } } else null,
                    )
                }
                if (state.canLoadMoreActiveSection) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            OutlinedButton(enabled = !state.isLoadingMore, onClick = onLoadMore) {
                                Text(stringResource(if (state.isLoadingMore) R.string.video_loading else R.string.video_load_more))
                            }
                        }
                    }
                }
            }
        }
    }
}
