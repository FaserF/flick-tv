// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem
import java.util.Locale

enum class VideoChannelTab(val labelRes: Int) {
    VIDEOS(R.string.video_channel_tab_videos),
    SHORTS(R.string.video_channel_tab_shorts),
    LIVE(R.string.video_channel_tab_live),
    PLAYLISTS(R.string.video_channel_tab_playlists),
    SEARCH(R.string.video_channel_tab_search),
}

/**
 * Dedicated Channel Page screen hosting Videos, Shorts, Live, Playlists, and Channel Search tabs,
 * plus Subscribe toggle and SponsorBlock Channel Whitelist toggle.
 */
@Composable
fun VideoChannelPageScreen(
    channelId: String,
    channelName: String,
    videos: List<VideoHubItem>,
    playlists: List<VideoPlaylistRef>,
    watchLaterIds: Set<String>,
    isSubscribed: Boolean,
    isWhitelisted: Boolean,
    isLoading: Boolean,
    isTv: Boolean,
    onBack: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onToggleWhitelist: () -> Unit,
    onPlayVideo: (VideoHubItem) -> Unit,
    onPlayPlaylist: (VideoPlaylistRef) -> Unit,
    onToggleWatchLater: (VideoHubItem) -> Unit,
    onDownload: (VideoHubItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by remember(channelId) { mutableStateOf(VideoChannelTab.VIDEOS) }
    var searchQuery by remember(channelId) { mutableStateOf("") }

    val filteredVideos = remember(videos, activeTab, searchQuery) {
        when (activeTab) {
            VideoChannelTab.VIDEOS -> videos.filter { !it.isShort && !it.isLive }
            VideoChannelTab.SHORTS -> videos.filter { it.isShort }
            VideoChannelTab.LIVE -> videos.filter { it.isLive }
            VideoChannelTab.PLAYLISTS -> emptyList()
            VideoChannelTab.SEARCH -> {
                val q = searchQuery.trim().lowercase(Locale.ROOT)
                if (q.isEmpty()) videos else videos.filter { it.title.lowercase(Locale.ROOT).contains(q) }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VideoHubDesign.SurfaceBase)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.video_back), tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channelName.ifBlank { channelId },
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(text = channelId, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, maxLines = 1)
            }
            Button(
                onClick = onToggleSubscribe,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isSubscribed) VideoHubDesign.SurfaceElevated else VideoHubDesign.AccentRed,
                ),
            ) {
                Text(stringResource(if (isSubscribed) R.string.video_subscribed else R.string.video_subscribe), fontSize = 12.sp)
            }
            OutlinedButton(onClick = onToggleWhitelist) {
                Text(
                    text = if (isWhitelisted) "SB Allowed" else stringResource(R.string.video_sb_whitelist_channel),
                    color = if (isWhitelisted) VideoHubDesign.AccentTeal else Color.White,
                    fontSize = 11.sp,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VideoChannelTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = { Text(stringResource(tab.labelRes), fontSize = 12.sp) },
                    shape = RoundedCornerShape(VideoHubDesign.PillRadius),
                )
            }
        }

        if (activeTab == VideoChannelTab.SEARCH) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.video_search_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                isLoading -> CircularProgressIndicator(color = VideoHubDesign.AccentBrand, modifier = Modifier.align(Alignment.Center))
                activeTab == VideoChannelTab.PLAYLISTS -> {
                    if (playlists.isEmpty()) {
                        Text(stringResource(R.string.video_empty_playlists), color = Color.White.copy(alpha = 0.65f), modifier = Modifier.align(Alignment.Center))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            playlists.forEach { pl ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp)).padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = VideoHubDesign.AccentBlue)
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pl.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(stringResource(R.string.video_playlist_items_count, pl.itemIds.size), color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                                    }
                                    OutlinedButton(onClick = { onPlayPlaylist(pl) }) {
                                        Text(stringResource(R.string.video_play_playlist), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                filteredVideos.isEmpty() -> Text(stringResource(R.string.video_empty_feed), color = Color.White.copy(alpha = 0.65f), modifier = Modifier.align(Alignment.Center))
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (isTv) 220.dp else 170.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filteredVideos, key = { it.id }) { item ->
                        VideoHubItemCard(
                            item = item,
                            isTv = isTv,
                            isSavedWatchLater = (item.videoId.ifBlank { item.id }) in watchLaterIds,
                            onPlay = { onPlayVideo(item) },
                            onToggleWatchLater = { onToggleWatchLater(item) },
                            onDownload = { onDownload(item) },
                        )
                    }
                }
            }
        }
    }
}
