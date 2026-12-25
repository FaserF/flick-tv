// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.shell.MediaArtworkPlaceholder
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.providerBadgeLabel

@Composable
internal fun QueueList(
    queue: List<PlaybackTrack>,
    activeId: String?,
    controller: FaserfPlaybackController,
    onDone: () -> Unit,
) {
    if (queue.isEmpty()) {
        FaserfServiceSetupCard(
            icon = Icons.Rounded.QueueMusic,
            title = "Queue is empty",
            body = "Tap any track to start playing or build your queue.",
            primaryActionLabel = "Done",
            onPrimaryAction = onDone,
        )
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        itemsIndexed(queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
            val isActive = track.id == activeId
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { controller.jumpToQueueIndex(idx) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1)
                }
                if (idx > 0) IconButton(onClick = { controller.reorderQueue(idx, idx - 1) }) {
                    Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
                if (idx < queue.lastIndex) IconButton(onClick = { controller.reorderQueue(idx, idx + 1) }) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { controller.removeFromQueue(idx) }) {
                    Icon(Icons.Rounded.DeleteOutline, "Remove", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
internal fun DiscoverList(
    tracks: List<PlaybackTrack>,
    error: String,
    accentColor: Color,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onAddToQueue: (PlaybackTrack) -> Unit,
    onRetry: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    if (tracks.isEmpty()) {
        val authRequired = error.contains("401") || error.contains("403") ||
            error.contains("sign-in", ignoreCase = true) || error.contains("token", ignoreCase = true)
        val needsSetup = error.contains("not configured", ignoreCase = true) || error.isBlank()
        val actionableSetup = needsSetup || authRequired
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            FaserfServiceSetupCard(
                icon = Icons.Rounded.MusicNote,
                title = when {
                    authRequired -> "Reconnect Media Hub"
                    needsSetup -> "Connect music sources"
                    else -> "No tracks loaded yet"
                },
                body = if (needsSetup) {
                    "Connect Media Hub or Jellyfin/Emby in Settings to stream Spotify, YouTube Music, SoundCloud and your library."
                } else {
                    error
                },
                primaryActionLabel = if (actionableSetup && onOpenSettings != null) stringResource(R.string.media_configure) else stringResource(R.string.media_retry),
                onPrimaryAction = {
                    if (actionableSetup && onOpenSettings != null) onOpenSettings() else onRetry?.invoke()
                },
                secondaryActionLabel = if (actionableSetup && onOpenSettings != null && onRetry != null) stringResource(R.string.media_retry) else null,
                onSecondaryAction = if (actionableSetup && onOpenSettings != null) onRetry else null,
                accentColor = accentColor,
            )
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(tracks, key = { "${it.source}:${it.id}" }) { track ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { onPlay(track, tracks) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(48.dp)) {
                    if (track.artworkUrl.isNotBlank()) {
                        val artCtx = LocalContext.current
                        AsyncImage(
                            model = remember(track.artworkUrl, artCtx) { ImageRequest.Builder(artCtx).data(track.artworkUrl).size(144, 144).build() },
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                        )
                    } else {
                        MediaArtworkPlaceholder(
                            seedKey = "${track.artist}:${track.title}",
                            glyph = Icons.Rounded.MusicNote,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onPlayNext(track) }) {
                    Icon(Icons.Rounded.QueuePlayNext, "Play next", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onAddToQueue(track) }) {
                    Icon(Icons.Rounded.PlaylistAdd, "Add to queue", tint = accentColor, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
