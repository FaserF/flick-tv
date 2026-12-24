package de.faserf.videohub

import de.faserf.videohub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.faserf.designsystem.components.TvStreamerAmbientBackdrop
import de.faserf.designsystem.components.TvStreamerCategoryHeader
import de.faserf.designsystem.tokens.FaserfTvTokens

/**
 * Adaptive 10-ft `TV_TONAL_GLASS` D-Pad surface for the Core-6 Video Virtual App.
 */
@Composable
fun VideoHubTvScreen(
    state: VideoHubUiState,
    onSelectSection: (VideoHubSection) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onPlayItem: (VideoHubItem) -> Unit,
    onRefreshFeeds: () -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenShortcut: (VideoHubShortcutKind) -> Unit,
    onOpenSetup: () -> Unit,
    onBackHome: () -> Unit,
    onTransportPlayPause: () -> Unit = {},
    onTransportNext: () -> Unit = {},
    onTransportPrevious: () -> Unit = {},
    onCastClick: (() -> Unit)? = null,
    topContentInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { initialFocus.requestFocus() }
    }

    TvStreamerAmbientBackdrop(
        accentColor = VideoHubDesign.AccentRed,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topContentInset + 22.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VideoTvHeaderBar(
                state = state,
                onBackHome = onBackHome,
                onRefreshFeeds = onRefreshFeeds,
                onToggleIncognito = onToggleIncognito,
                onOpenSetup = onOpenSetup,
                onCastClick = onCastClick,
            )

            VideoTvSectionBar(
                activeSection = state.activeFilter,
                onSelectSection = onSelectSection,
                onOpenShortcut = onOpenShortcut,
                firstTabFocus = initialFocus,
            )

            if (state.activeFilter == VideoHubSection.SEARCH) {
                VideoTvSearchInput(
                    query = state.searchQuery,
                    supportsInstantSearch = state.activeBackend?.supportsInstantSearch == true,
                    isSearching = state.isSearching,
                    onQueryChange = onSearchQueryChange,
                    onSubmit = { onSubmitSearch(state.searchQuery) },
                )
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.errorMessage,
                    color = VideoHubDesign.AccentAmber,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = FaserfTvTokens.ShelfStartDp.dp),
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val items = state.activeItems
                when {
                    !state.hasInstalledBackend -> VideoTvEmptyState(
                        title = "No video backend detected",
                        subtitle = "Install a supported video client to unlock feeds, instant search, and fullscreen playback.",
                        actionLabel = "Retry Detection",
                        onAction = onRefreshFeeds,
                    )

                    (state.isLoading || state.isSearching) && items.isEmpty() -> VideoTvEmptyState(
                        title = if (state.activeFilter == VideoHubSection.SEARCH) "Searching..." else "Loading video feeds...",
                        subtitle = state.activeTierBadge,
                        actionLabel = null,
                        onAction = {},
                    )

                    items.isEmpty() -> VideoTvEmptyState(
                        title = if (state.activeFilter == VideoHubSection.SEARCH) {
                            "Type to search signed-in video catalog"
                        } else {
                            "No ${state.activeFilter.label.lowercase()} items yet"
                        },
                        subtitle = state.setupButtonLabel,
                        actionLabel = if (state.activeFilter == VideoHubSection.SEARCH) null else state.setupButtonLabel,
                        onAction = onOpenSetup,
                    )

                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 236.dp),
                        contentPadding = PaddingValues(
                            horizontal = FaserfTvTokens.ShelfStartDp.dp,
                            vertical = 6.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items, key = { it.id }) { item ->
                            VideoHomeCard(
                                item = item,
                                width = VideoHubDesign.TvCardWidth,
                                height = VideoHubDesign.TvCardHeight,
                                onClick = { onPlayItem(item) },
                            )
                        }
                    }
                }
            }

            state.nowPlayingSnapshot?.let { snapshot ->
                VideoTvMiniTransportStrip(
                    snapshot = snapshot,
                    onPrevious = onTransportPrevious,
                    onPlayPause = onTransportPlayPause,
                    onNext = onTransportNext,
                )
            }
        }
    }
}

@Composable
private fun VideoTvHeaderBar(
    state: VideoHubUiState,
    onBackHome: () -> Unit,
    onRefreshFeeds: () -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenSetup: () -> Unit,
    onCastClick: (() -> Unit)? = null,
) {
    TvStreamerCategoryHeader(
        title = stringResource(R.string.video_title),
        subtitle = state.activeTierBadge,
        statusPill = if (state.incognitoMode) "Incognito" else "Google TV Streamer",
        accentColor = if (state.incognitoMode) VideoHubDesign.AccentAmber else Color(0xFF7DD3FC),
        modifier = Modifier.padding(horizontal = FaserfTvTokens.ShelfStartDp.dp),
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VideoTvIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBackHome)
                VideoTvActionPill(
                    label = if (state.isRefreshing) "Refreshing..." else "Refresh",
                    icon = Icons.Default.Refresh,
                    selected = false,
                    onClick = onRefreshFeeds,
                )
                VideoTvActionPill(
                    label = if (state.incognitoMode) "Incognito ON" else "Incognito",
                    icon = Icons.Default.VisibilityOff,
                    selected = state.incognitoMode,
                    onClick = onToggleIncognito,
                )
                val effectiveCast = onCastClick ?: {
                    state.nowPlayingSnapshot?.let { VideoHubHandoffHelper.dispatchFromSnapshot(it) }
                        ?: state.activeItems.firstOrNull()?.let { VideoHubHandoffHelper.dispatchHandoff(it) }
                    Unit
                }
                VideoTvIconButton(Icons.Default.Cast, "Cast / Handoff", effectiveCast)
                VideoTvIconButton(Icons.Default.Settings, state.setupButtonLabel, onOpenSetup)
            }
        },
    )
}

@Composable
private fun VideoTvSectionBar(
    activeSection: VideoHubSection,
    onSelectSection: (VideoHubSection) -> Unit,
    onOpenShortcut: (VideoHubShortcutKind) -> Unit,
    firstTabFocus: FocusRequester,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = FaserfTvTokens.ShelfStartDp.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            VideoTvActionPill(
                label = VideoHubSection.RECOMMENDED.label,
                icon = Icons.Default.OndemandVideo,
                selected = activeSection == VideoHubSection.RECOMMENDED,
                onClick = { onSelectSection(VideoHubSection.RECOMMENDED) },
                modifier = Modifier.focusRequester(firstTabFocus),
            )
        }
        item {
            VideoTvActionPill(
                label = VideoHubSection.SUBSCRIPTIONS.label,
                icon = Icons.Default.Subscriptions,
                selected = activeSection == VideoHubSection.SUBSCRIPTIONS,
                onClick = { onSelectSection(VideoHubSection.SUBSCRIPTIONS) },
            )
        }
        item {
            VideoTvActionPill(
                label = VideoHubSection.HISTORY.label,
                icon = Icons.Default.History,
                selected = activeSection == VideoHubSection.HISTORY,
                onClick = { onSelectSection(VideoHubSection.HISTORY) },
            )
        }
        item {
            VideoTvActionPill(
                label = VideoHubSection.SEARCH.label,
                icon = Icons.Default.Search,
                selected = activeSection == VideoHubSection.SEARCH,
                onClick = { onSelectSection(VideoHubSection.SEARCH) },
            )
        }
        item { Spacer(modifier = Modifier.width(6.dp)) }
        item {
            VideoTvActionPill(
                label = VideoHubShortcutKind.PLAYLISTS.label,
                icon = Icons.Default.PlaylistPlay,
                selected = false,
                onClick = { onOpenShortcut(VideoHubShortcutKind.PLAYLISTS) },
            )
        }
        item {
            VideoTvActionPill(
                label = VideoHubShortcutKind.CHANNELS.label,
                icon = Icons.Default.Tv,
                selected = false,
                onClick = { onOpenShortcut(VideoHubShortcutKind.CHANNELS) },
            )
        }
    }
}
