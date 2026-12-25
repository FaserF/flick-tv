// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import app.flick.tv.home.EveningQuickPresets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.PhoneContinuityCard
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.JellyfinRecItem
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.InlineVideoFocusPreview
import de.faserf.videohub.VideoHubItem

@Immutable
internal data class DiscoverMiniDeckSlice(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val uri: String = "",
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    val queueIds: List<String> = emptyList(),
)

/**
 * Media & TV Continuity section: Music Deck + active TV peer continuity + 16:9 Watch & Continue strip.
 */
@Composable
internal fun DiscoverMediaContinuitySection(
    deck: DiscoverMiniDeckSlice,
    playbackController: FaserfPlaybackController?,
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    german: Boolean,
    onOpenMusic: () -> Unit,
    onOpenVideoItem: (VideoHubItem) -> Unit,
    onOpenJellyfinItem: (JellyfinRecItem) -> Unit,
    onRequestHandoff: (UniversalHandoffPayload) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PhoneContinuityCard()

        if (deck.title.isNotBlank() || deck.isPlaying) {
            Surface(
                onClick = onOpenMusic,
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .background(Brush.horizontalGradient(listOf(cs.primary.copy(alpha = 0.2f), Color.Transparent)))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                            if (deck.artworkUrl.isNotBlank()) {
                                val req = remember(deck.artworkUrl) { ImageRequest.Builder(ctx).data(deck.artworkUrl).size(144, 144).crossfade(false).build() }
                                AsyncImage(model = req, contentDescription = deck.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else Icon(Icons.Rounded.MusicNote, null, tint = cs.primary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(deck.title.ifBlank { "Now Playing" }, color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(deck.artist.ifBlank { "Music Hub" }, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (playbackController != null) {
                            IconButton(onClick = { playbackController.togglePlayPause() }, modifier = Modifier.size(36.dp).clip(CircleShape).background(cs.surfaceContainerHighest)) {
                                Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = cs.onSurface)
                            }
                            IconButton(onClick = { playbackController.skipNext() }, modifier = Modifier.size(34.dp).clip(CircleShape).background(cs.surfaceContainer)) {
                                Icon(Icons.Rounded.SkipNext, null, tint = cs.onSurface)
                            }
                        }
                        IconButton(
                            onClick = {
                                val ids = deck.queueIds.ifEmpty { listOf(deck.trackId.ifBlank { "current" }) }
                                onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.MUSIC_AUDIO, deck.title, deck.artist, deck.artworkUrl, streamUrl = deck.uri, contentType = "audio/mpeg", durationMs = deck.durationMs, isPlaying = deck.isPlaying, trackIds = ids, startIndex = ids.indexOf(deck.trackId).coerceAtLeast(0), shuffle = deck.shuffle))
                            },
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.7f)),
                        ) { Icon(Icons.Rounded.Cast, contentDescription = "Cast music", tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }

        if (videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()) {
            var selectedPreset by remember { mutableStateOf("all") }
            val filteredRecs = remember(jellyfinRecs, selectedPreset) {
                EveningQuickPresets.filterItems(jellyfinRecs, selectedPreset)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.OndemandVideo, null, tint = cs.error, modifier = Modifier.size(16.dp))
                Text(if (german) "Weiterschauen & Mehr" else "Watch & Continue", color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            if (jellyfinRecs.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EveningQuickPresets.options.forEach { opt ->
                        FilterChip(
                            selected = selectedPreset == opt.id,
                            onClick = { selectedPreset = if (opt.id == EveningQuickPresets.SURPRISE_ID) opt.id else if (selectedPreset == opt.id) "all" else opt.id },
                            label = { Text(stringResource(opt.labelRes), maxLines = 1) },
                        )
                    }
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                videoItems.take(8).forEach { vid ->
                    DiscoverMediaCard(vid.title, vid.channelName.orEmpty().ifBlank { "Video" }, vid.thumbnailUrl, vid.videoId.ifBlank { vid.watchUrl }, { onOpenVideoItem(vid) }) {
                        onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.VIDEO_YOUTUBE, vid.title, vid.channelName.orEmpty(), vid.thumbnailUrl.orEmpty(), videoId = vid.videoId, itemId = vid.id))
                    }
                }
                filteredRecs.take(8).forEach { rec ->
                    val newEpTag = if (rec.newRegularEpisodeCount > 0) "+${rec.newRegularEpisodeCount} ${if (german) "NEU" else "NEW"}" else if (rec.hasNewEpisodesWithin30d) (if (german) "Neue Folge" else "New Ep") else null
                    val sub = listOfNotNull(newEpTag, rec.year.ifBlank { null }, rec.reasonTag.ifBlank { null }).joinToString(" · ").ifBlank { "Cinema" }
                    DiscoverMediaCard(rec.title, sub, rec.backdropUrl, null, { onOpenJellyfinItem(rec) }) {
                        onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.CINEMA_VIDEO, rec.title, rec.subtitle, rec.backdropUrl, itemId = rec.id))
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverMediaCard(
    title: String,
    subtitle: String,
    thumbUrl: String?,
    videoIdForPreview: String?,
    onClick: () -> Unit,
    onCast: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var previewArmed by remember(videoIdForPreview) { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.width(216.dp),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(120.dp).background(cs.surfaceContainerLowest)) {
                if (!thumbUrl.isNullOrBlank()) {
                    val req = remember(thumbUrl) { ImageRequest.Builder(ctx).data(thumbUrl).size(512, 288).crossfade(false).build() }
                    AsyncImage(model = req, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (!videoIdForPreview.isNullOrBlank()) {
                    InlineVideoFocusPreview(focused = previewArmed, videoUrlOrId = videoIdForPreview, thumbnailUrl = thumbUrl)
                }
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.82f)).clickable { previewArmed = !previewArmed; onCast() },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = cs.primary, modifier = Modifier.size(15.dp)) }
            }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(title, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
