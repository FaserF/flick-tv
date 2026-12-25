// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import coil.compose.AsyncImage
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videohub.R
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoDownloadStatus
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem
import de.faserf.videohub.VideoHubNowPlaying

/** Unified TV (D-Pad focusable) and Phone card with DeArrow, RYD, Shorts, Live, channel link, and Watch Later badges. */
@Composable
internal fun VideoHubItemCard(
    item: VideoHubItem,
    isTv: Boolean,
    isSavedWatchLater: Boolean,
    onPlay: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onDownload: () -> Unit,
    onOpenChannel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val content: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(VideoHubDesign.SurfaceElevated),
            ) {
                if (item.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))),
                )
                Row(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.isLive) BadgePill(stringResource(R.string.video_live_badge), VideoHubDesign.LiveBadge)
                    if (item.isShort) BadgePill(stringResource(R.string.video_short_badge), VideoHubDesign.AccentPurple)
                    if (item.deArrowApplied) BadgePill(stringResource(R.string.video_dearrow_badge), VideoHubDesign.AccentTeal)
                }
                if (!item.isLive && item.durationMs > 0L) {
                    BadgePill(
                        text = VideoHubDesign.formatDuration(item.durationMs),
                        bg = Color.Black.copy(alpha = 0.78f),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    )
                }
                if (item.progressRatio > 0f) {
                    Box(modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
                        Box(modifier = Modifier.fillMaxWidth(item.progressRatio.coerceIn(0f, 1f)).height(3.dp).background(VideoHubDesign.AccentRed))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.title,
                        color = Color.White,
                        fontSize = if (isTv) 13.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.channelName.isNotBlank()) {
                        Text(
                            text = item.channelName,
                            color = if (onOpenChannel != null && !isTv) VideoHubDesign.AccentBlue else Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onOpenChannel != null && !isTv) Modifier.clickable(onClick = onOpenChannel) else Modifier,
                        )
                    }
                    if (item.likesCount > 0L || item.dislikesCount > 0L) {
                        Text(
                            text = "${VideoHubDesign.formatCompactCount(item.likesCount)} / ${VideoHubDesign.formatCompactCount(item.dislikesCount)}",
                            color = VideoHubDesign.AccentTeal,
                            fontSize = 10.sp,
                        )
                    }
                }
                if (!isTv) {
                    IconButton(onClick = onToggleWatchLater, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = if (isSavedWatchLater) Icons.Default.Bookmark else Icons.Default.WatchLater,
                            contentDescription = stringResource(if (isSavedWatchLater) R.string.video_watch_later_saved else R.string.video_watch_later_add),
                            tint = if (isSavedWatchLater) VideoHubDesign.AccentAmber else Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDownload, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = stringResource(R.string.video_download_video),
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    if (isTv) {
        TvSurface(
            onClick = onPlay,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(VideoHubDesign.CardRadius)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = VideoHubDesign.CardFill,
                focusedContainerColor = VideoHubDesign.SurfaceElevated,
                contentColor = Color.White,
                focusedContentColor = Color.White,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, VideoHubDesign.CardBorder)),
                focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = FaserfTvTokens.FocusScale),
            modifier = modifier,
        ) { content() }
    } else {
        Column(
            modifier = modifier
                .clip(RoundedCornerShape(VideoHubDesign.CardRadius))
                .background(VideoHubDesign.CardFill)
                .clickable(onClick = onPlay),
        ) { content() }
    }
}

@Composable
private fun BadgePill(text: String, bg: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text = text, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Persistent bottom mini-player / Mini-PiP strip with expand, play/pause, next, and close controls. */
@Composable
internal fun VideoHubMiniPlayerBar(
    snapshot: VideoHubNowPlaying,
    liquidGlass: Boolean,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onExpand)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(snapshot.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (snapshot.channelName.isNotBlank()) {
                        Text(snapshot.channelName, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(34.dp)) {
                    Icon(if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (snapshot.isPlaying) R.string.video_pause else R.string.video_play), tint = Color.White)
                }
                IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipNext, stringResource(R.string.video_next), tint = Color.White)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.video_close), tint = Color.White.copy(alpha = 0.75f))
                }
            }
            LinearProgressIndicator(
                progress = { snapshot.progressFraction },
                color = VideoHubDesign.AccentRed,
                trackColor = Color.White.copy(alpha = 0.16f),
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }
    }
    if (liquidGlass) {
        GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth()) { body() }
    } else {
        Box(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VideoHubDesign.SurfaceElevated)) { body() }
    }
}

/** Playable Playlists and Offline Downloads list. */
@Composable
internal fun VideoHubPlaylistsRow(
    playlists: List<VideoPlaylistRef>,
    downloads: List<VideoDownloadItem>,
    onPlayPlaylist: (VideoPlaylistRef) -> Unit,
    onPlayOffline: (VideoDownloadItem) -> Unit,
    onDeleteDownload: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (playlists.isEmpty()) {
            Text(stringResource(R.string.video_empty_playlists), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        } else {
            playlists.forEach { pl ->
                Row(
                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp))
                        .clickable { onPlayPlaylist(pl) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = VideoHubDesign.AccentBlue)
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
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.video_downloads_title), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (downloads.isEmpty()) {
            Text(stringResource(R.string.video_empty_downloads), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        } else {
            downloads.forEach { dl ->
                val statusRes = when (dl.status) {
                    VideoDownloadStatus.QUEUED -> R.string.video_download_status_queued
                    VideoDownloadStatus.DOWNLOADING -> R.string.video_download_status_downloading
                    VideoDownloadStatus.COMPLETED -> R.string.video_download_status_completed
                    VideoDownloadStatus.FAILED -> R.string.video_download_status_failed
                    VideoDownloadStatus.CANCELLED -> R.string.video_download_status_cancelled
                }
                val isReady = dl.status == VideoDownloadStatus.COMPLETED && dl.localPath.isNotBlank()
                Row(
                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp))
                        .then(if (isReady) Modifier.clickable { onPlayOffline(dl) } else Modifier)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dl.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${stringResource(statusRes)} (${dl.progressPercent}%)", color = if (isReady) VideoHubDesign.AccentGreen else Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                    if (isReady) {
                        OutlinedButton(onClick = { onPlayOffline(dl) }) { Text(stringResource(R.string.video_play_offline), fontSize = 11.sp) }
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = { onDeleteDownload(dl.videoId) }) {
                        Icon(Icons.Default.Delete, stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun VideoHubBookmarksList(bookmarks: List<VideoBookmark>, onOpen: (VideoBookmark) -> Unit, onDelete: (String) -> Unit) {
    if (bookmarks.isEmpty()) {
        Text(stringResource(R.string.video_empty_bookmarks), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bookmarks.forEach { bm ->
            Row(
                modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp)).clickable { onOpen(bm) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(VideoHubDesign.formatDuration(bm.positionMs).ifBlank { "0:00" }, color = VideoHubDesign.AccentAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(bm.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (bm.note.isNotBlank()) Text(bm.note, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1)
                }
                IconButton(onClick = { onDelete("${bm.videoId}@${bm.positionMs}") }) {
                    Icon(Icons.Default.Delete, stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f))
                }
            }
        }
    }
}
