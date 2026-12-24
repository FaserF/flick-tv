package de.faserf.videohub

import de.faserf.videohub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens

/**
 * Clean `M3 Expressive` Smartphone variant for the Core-6 Video Virtual App.
 * Callers on TV-only builds (`tvOnly == true`) should omit invoking this composable.
 */
@Composable
fun VideoHubPhoneScreen(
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
    onCastClick: (() -> Unit)? = null,
    enableInAppPlayer: Boolean = true,
    mediaHubUrl: String = "",
    mediaHubToken: String = "",
    sponsorBlockEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var activeInlineItem by remember { mutableStateOf<VideoHubItem?>(null) }

    activeInlineItem?.let { current ->
        PhoneVideoPlayerOverlay(
            item = current,
            mediaHubUrl = mediaHubUrl,
            mediaHubToken = mediaHubToken,
            sponsorBlockEnabled = sponsorBlockEnabled,
            onFallbackExternal = onPlayItem,
            onDismiss = { activeInlineItem = null },
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(M3ExpressiveTokens.SurfaceContainerLow, M3ExpressiveTokens.SurfaceBase),
                ),
            )
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBackHome) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = M3ExpressiveTokens.OnSurface,
                    )
                }
                Column {
                    Text(text = stringResource(R.string.video_title),
                        color = M3ExpressiveTokens.OnSurface,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = state.activeTierBadge,
                        color = M3ExpressiveTokens.AccentPrimary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                val effectiveCast = onCastClick ?: {
                    state.nowPlayingSnapshot?.let { VideoHubHandoffHelper.dispatchFromSnapshot(it) }
                        ?: state.activeItems.firstOrNull()?.let { VideoHubHandoffHelper.dispatchHandoff(it) }
                    Unit
                }
                IconButton(onClick = effectiveCast) {
                    Icon(
                        imageVector = Icons.Default.Cast,
                        contentDescription = "Cast / Handoff",
                        tint = M3ExpressiveTokens.OnSurface,
                    )
                }
                IconButton(onClick = onToggleIncognito) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = "Toggle incognito mode",
                        tint = if (state.incognitoMode) VideoHubDesign.AccentRed else M3ExpressiveTokens.OnSurfaceMuted,
                    )
                }
                IconButton(onClick = onRefreshFeeds) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh video feeds",
                        tint = M3ExpressiveTokens.OnSurface,
                    )
                }
                IconButton(onClick = onOpenSetup) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = state.setupButtonLabel,
                        tint = M3ExpressiveTokens.OnSurface,
                    )
                }
            }
        }

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = {
                onSearchQueryChange(it)
                if (state.activeFilter != VideoHubSection.SEARCH && it.isNotEmpty()) {
                    onSelectSection(VideoHubSection.SEARCH)
                }
            },
            placeholder = { Text(stringResource(R.string.video_search_hint), maxLines = 1) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(M3ExpressiveTokens.RadiusPill),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmitSearch(state.searchQuery) }),
            modifier = Modifier.fillMaxWidth(),
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VideoHubSection.entries) { section ->
                FilterChip(
                    selected = state.activeFilter == section,
                    onClick = { onSelectSection(section) },
                    label = { Text(section.label) },
                )
            }
            item {
                AssistChip(
                    onClick = { onOpenShortcut(VideoHubShortcutKind.PLAYLISTS) },
                    label = { Text(stringResource(R.string.video_playlists)) },
                )
            }
            item {
                AssistChip(
                    onClick = { onOpenShortcut(VideoHubShortcutKind.CHANNELS) },
                    label = { Text(stringResource(R.string.video_channels)) },
                )
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Text(
                text = state.errorMessage,
                color = M3ExpressiveTokens.AccentWarning,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val items = state.activeItems
            if (items.isEmpty()) {
                item {
                    Surface(
                        color = M3ExpressiveTokens.SurfaceContainer,
                        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusLg),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.OndemandVideo,
                                contentDescription = null,
                                tint = VideoHubDesign.AccentRed,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = when {
                                    !state.hasInstalledBackend -> "No supported video backend installed"
                                    state.isLoading || state.isSearching -> "Loading..."
                                    else -> "Nothing here yet"
                                },
                                color = M3ExpressiveTokens.OnSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                            AssistChip(onClick = onOpenSetup, label = { Text(state.setupButtonLabel) })
                        }
                    }
                }
            } else {
                items(items, key = { it.id }) { item ->
                    VideoPhoneRowCard(
                        item = item,
                        onClick = {
                            if (enableInAppPlayer) activeInlineItem = item else onPlayItem(item)
                        },
                    )
                }
            }
        }

        state.nowPlayingSnapshot?.let { snapshot ->
            Surface(
                color = M3ExpressiveTokens.SurfaceContainerHigh,
                shape = RoundedCornerShape(M3ExpressiveTokens.RadiusLg),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = snapshot.title,
                                color = M3ExpressiveTokens.OnSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (snapshot.channelName.isNotBlank()) {
                                Text(
                                    text = snapshot.channelName,
                                    color = M3ExpressiveTokens.OnSurfaceMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row {
                            IconButton(onClick = onTransportPlayPause) {
                                Icon(
                                    imageVector = if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (snapshot.isPlaying) "Pause" else "Play",
                                    tint = M3ExpressiveTokens.OnSurface,
                                )
                            }
                            IconButton(onClick = onTransportNext) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Next",
                                    tint = M3ExpressiveTokens.OnSurface,
                                )
                            }
                        }
                    }
                    LinearProgressIndicator(
                        progress = { snapshot.progressFraction },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPhoneRowCard(
    item: VideoHubItem,
    onClick: () -> Unit,
) {
    Surface(
        color = M3ExpressiveTokens.SurfaceContainer,
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(136.dp)
                    .height(78.dp)
                    .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusSm))
                    .background(Color(0xFF152036)),
            ) {
                if (item.thumbnailUrl.isNotBlank()) {
                    val thumbCtx = LocalContext.current
                    AsyncImage(
                        model = remember(item.thumbnailUrl, thumbCtx) {
                            ImageRequest.Builder(thumbCtx).data(item.thumbnailUrl).size(272, 156).build()
                        },
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.Center).size(28.dp),
                    )
                }
                val duration = item.formattedDuration
                if (duration.isNotEmpty()) {
                    Text(
                        text = duration,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (item.isLive) VideoHubDesign.LiveBadge else Color.Black.copy(alpha = 0.76f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title,
                    color = M3ExpressiveTokens.OnSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotEmpty()) {
                    Text(
                        text = item.subtitle,
                        color = M3ExpressiveTokens.OnSurfaceMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
