// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Startseite shelf displaying recent / queued Music tracks and quick mixes so
 * users can resume audio with 1 click directly from the Launcher Start screen.
 */
@Composable
internal fun MusicContinueHomeRow(
    tracks: List<PlaybackTrack>,
    startPad: Dp,
    cardWidth: Dp = 152.dp,
    itemModifier: (Int, PlaybackTrack) -> Modifier = { _, _ -> Modifier },
    onPlayTrack: (PlaybackTrack) -> Unit,
) {
    if (tracks.isEmpty()) return
    val ctx = LocalContext.current
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(start = startPad, end = startPad, top = 6.dp, bottom = 10.dp),
    ) {
        itemsIndexed(
            tracks.take(16),
            key = { idx, t -> "mus_${t.source}_${t.id}_$idx" },
            contentType = { _, _ -> "music_track_card" },
        ) { idx, track ->
            Surface(
                onClick = { onPlayTrack(track) },
                modifier = itemModifier(idx, track).width(cardWidth),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.53f),
                    contentColor = M3Theme.colorScheme.onSurface,
                    focusedContainerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.87f),
                    focusedContentColor = M3Theme.colorScheme.onSurface,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = RoundedCornerShape(14.dp)),
                    focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                            .background(Brush.linearGradient(listOf(M3ExpressiveTokens.SurfaceContainerHigh, M3ExpressiveTokens.SurfaceContainer))),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (track.artworkUrl.isNotBlank()) {
                            AsyncImage(
                                model = remember(track.artworkUrl, ctx) {
                                    ImageRequest.Builder(ctx).data(track.artworkUrl).size(304, 304).allowHardware(true).build()
                                },
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, contentDescription = null, tint = FaserfDarkColors.Info, modifier = Modifier.size(34.dp))
                        }
                    }
                    Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                        Text(track.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist.ifBlank { "Music" }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
