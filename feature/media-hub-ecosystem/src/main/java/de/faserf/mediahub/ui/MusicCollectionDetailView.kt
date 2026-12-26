// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

data class MusicCollectionDetail(
    val id: String,
    val title: String,
    val subtitle: String,
    val source: String,
    val artworkUrl: String = "",
    val tracks: List<PlaybackTrack>,
)

/**
 * Rich Album / Artist / Playlist detail screen for both Android TV and Phone.
 * Replaces flat lists with hero header, Play All, Shuffle, Queue Next, and numbered tracklist.
 */
@Composable
fun MusicCollectionDetailView(
    collection: MusicCollectionDetail,
    activeTrackId: String?,
    onPlayTrack: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceContainer, M3ExpressiveTokens.SurfaceBase)))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(M3ExpressiveTokens.SurfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (collection.artworkUrl.isNotBlank()) {
                    AsyncImage(
                        model = remember(collection.artworkUrl, ctx) {
                            ImageRequest.Builder(ctx).data(collection.artworkUrl).size(180, 180).build()
                        },
                        contentDescription = collection.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.Default.MusicNote, null, tint = FaserfDarkColors.Info, modifier = Modifier.size(34.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    providerBadgeLabel(collection.source),
                    color = M3ExpressiveTokens.AccentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(collection.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${collection.subtitle} · ${collection.tracks.size} tracks",
                    color = M3ExpressiveTokens.OnSurfaceSubtle,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { collection.tracks.firstOrNull()?.let { onPlayTrack(it, collection.tracks) } }) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_play_all), fontSize = 12.sp)
            }
            OutlinedButton(onClick = {
                val shuffled = collection.tracks.shuffled()
                shuffled.firstOrNull()?.let { onPlayTrack(it, shuffled) }
            }) {
                Icon(Icons.Default.Shuffle, null, modifier = Modifier.size(16.dp))
                Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_shuffle), fontSize = 12.sp)
            }
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(collection.tracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                val isPlayingThis = track.id == activeTrackId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isPlayingThis) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f) else FaserfDarkColors.Surface2)
                        .clickable { onPlayTrack(track, collection.tracks) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "${idx + 1}",
                        color = if (isPlayingThis) M3ExpressiveTokens.AccentPrimary else FaserfDarkColors.TextSubtle,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onPlayNext(track) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.QueuePlayNext, "Play next", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
