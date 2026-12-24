// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videohub.R
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoDownloadStatus
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem
import de.faserf.videohub.VideoHubNowPlaying

/** Unified TV (D-Pad focusable) and Phone card with DeArrow, RYD, Shorts, Live, and Watch Later badges. */
@Composable
internal fun VideoHubItemCard(
    item: VideoHubItem,
    isTv: Boolean,
    isSavedWatchLater: Boolean,
    onPlay: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onDownload: () -> Unit,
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
                // Top-left status badges
                Row(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.isLive) BadgePill(stringResource(R.string.video_live_badge), VideoHubDesign.LiveBadge)
                    if (item.isShort) BadgePill(stringResource(R.string.video_short_badge), VideoHubDesign.AccentPurple)
                    if (item.deArrowApplied) BadgePill(stringResource(R.string.video_dearrow_badge), VideoHubDesign.AccentTeal)
                }
                // Duration bottom-right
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
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = text, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Persistent bottom mini-player strip with expand, play/pause, next, and close controls. */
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
                    Text(text = snapshot.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (snapshot.channelName.isNotBlank()) {
                        Text(text = snapshot.channelName, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (snapshot.isPlaying) R.string.video_pause else R.string.video_play),
                        tint = Color.White,
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.video_next), tint = Color.White)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.video_close), tint = Color.White.copy(alpha = 0.75f))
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

/** TV OAuth Device-Code sign-in dialog displaying cross-device sync status via Media Hub. */
@Composable
internal fun VideoHubDeviceCodeDialog(
    authSession: VideoAuthSession?,
    challenge: DeviceCodeChallenge?,
    syncAcrossDevices: Boolean,
    statusMessage: String?,
    onStartFlow: () -> Unit,
    onPoll: () -> Unit,
    onSyncHub: () -> Unit,
    onSignOutEverywhere: () -> Unit,
    onDismiss: () -> Unit,
) {
    val pillShape = RoundedCornerShape(VideoHubDesign.PillRadius)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VideoHubDesign.SurfaceElevated,
        titleContentColor = Color.White,
        textContentColor = Color.White.copy(alpha = 0.88f),
        title = { Text(text = stringResource(R.string.video_auth_modal_title), color = Color.White, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(if (syncAcrossDevices) R.string.video_auth_sync_enabled else R.string.video_auth_sync_local),
                    color = if (syncAcrossDevices) VideoHubDesign.AccentTeal else Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                )
                if (authSession?.isValid == true) {
                    Text(
                        text = stringResource(R.string.video_auth_signed_in_as, authSession.accountEmail.ifBlank { authSession.accountName.ifBlank { "Google" } }),
                        color = VideoHubDesign.AccentGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    Text(text = stringResource(R.string.video_auth_not_signed_in), color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
                }
                if (challenge != null) {
                    Text(text = stringResource(R.string.video_auth_modal_desc), color = Color.White.copy(alpha = 0.82f), fontSize = 12.sp)
                    Text(text = challenge.verificationUrl, color = VideoHubDesign.AccentBlue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Box(
                        modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = challenge.userCode, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    }
                }
                if (!statusMessage.isNullOrBlank()) {
                    Text(text = statusMessage, color = VideoHubDesign.AccentAmber, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val primaryColors = ButtonDefaults.buttonColors(
                        containerColor = VideoHubDesign.AccentBrand,
                        contentColor = Color.White,
                    )
                    val btnPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    if (challenge == null) {
                        Button(onClick = onStartFlow, shape = pillShape, colors = primaryColors, contentPadding = btnPadding) {
                            Text(text = stringResource(R.string.video_auth_start_flow), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Button(onClick = onPoll, shape = pillShape, colors = primaryColors, contentPadding = btnPadding) {
                            Text(text = stringResource(R.string.video_auth_check_status), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = onSyncHub,
                        shape = pillShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White.copy(alpha = 0.08f),
                            contentColor = Color.White,
                        ),
                        contentPadding = btnPadding,
                    ) {
                        Text(text = stringResource(R.string.video_auth_sync_hub), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (authSession?.isValid == true) {
                    TextButton(onClick = onSignOutEverywhere) {
                        Text(text = stringResource(R.string.video_sign_out_everywhere), color = VideoHubDesign.AccentRed)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.video_close), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

@Composable
internal fun VideoHubPlaylistsRow(playlists: List<VideoPlaylistRef>, downloads: List<VideoDownloadItem>, onDeleteDownload: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (playlists.isEmpty()) {
            Text(text = stringResource(R.string.video_empty_playlists), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        } else {
            playlists.forEach { pl ->
                Row(
                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = VideoHubDesign.AccentBlue)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = pl.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(text = stringResource(R.string.video_playlist_items_count, pl.itemIds.size), color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(text = stringResource(R.string.video_downloads_title), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (downloads.isEmpty()) {
            Text(text = stringResource(R.string.video_empty_downloads), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        } else {
            downloads.forEach { dl ->
                val statusRes = when (dl.status) {
                    VideoDownloadStatus.QUEUED -> R.string.video_download_status_queued
                    VideoDownloadStatus.DOWNLOADING -> R.string.video_download_status_downloading
                    VideoDownloadStatus.COMPLETED -> R.string.video_download_status_completed
                    VideoDownloadStatus.FAILED -> R.string.video_download_status_failed
                    VideoDownloadStatus.CANCELLED -> R.string.video_download_status_cancelled
                }
                Row(
                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = dl.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(text = "${stringResource(statusRes)} (${dl.progressPercent}%)", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = { onDeleteDownload(dl.videoId) }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun VideoHubBookmarksList(bookmarks: List<VideoBookmark>, onOpen: (VideoBookmark) -> Unit, onDelete: (String) -> Unit) {
    if (bookmarks.isEmpty()) {
        Text(text = stringResource(R.string.video_empty_bookmarks), color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bookmarks.forEach { bm ->
            Row(
                modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(12.dp)).clickable { onOpen(bm) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = VideoHubDesign.formatDuration(bm.positionMs).ifBlank { "0:00" }, color = VideoHubDesign.AccentAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = bm.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (bm.note.isNotBlank()) Text(text = bm.note, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1)
                }
                IconButton(onClick = { onDelete("${bm.videoId}@${bm.positionMs}") }) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f))
                }
            }
        }
    }
}
