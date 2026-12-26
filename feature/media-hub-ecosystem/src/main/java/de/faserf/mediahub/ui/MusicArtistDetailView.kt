// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.media.FaserfArtistCircleCard
import de.faserf.designsystem.media.FaserfSquareCoverCard
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediacore.sync.PlaybackTrack

data class MusicArtistDetail(
    val id: String,
    val name: String,
    val artworkUrl: String = "",
    val monthlyListenersLabel: String = "",
    val topTracks: List<PlaybackTrack> = emptyList(),
    val albums: List<MusicCollectionDetail> = emptyList(),
    val similarArtists: List<Pair<String, String>> = emptyList(),
)

/**
 * Full Artist Detail screen shared across Android TV and Phone:
 * Backdrop hero, Play / Shuffle / Artist Radio actions, numbered Top Tracks,
 * Discography shelf, and Similar Artists circles.
 */
@Composable
fun MusicArtistDetailView(
    artist: MusicArtistDetail,
    activeTrackId: String?,
    onPlayTrack: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onStartRadio: () -> Unit,
    onOpenAlbum: (MusicCollectionDetail) -> Unit,
    onOpenSimilarArtist: (String) -> Unit,
    onBack: () -> Unit,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.secondary,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        backdropContent = if (artist.artworkUrl.isNotBlank()) {
            {
                AsyncImage(
                    model = remember(artist.artworkUrl, ctx) {
                        ImageRequest.Builder(ctx).data(artist.artworkUrl).size(1280, 720).allowHardware(true).build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else null,
        accentPrimary = accentColor,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Box(modifier = Modifier.fillMaxWidth().height(if (isTv) 260.dp else 220.dp)) {
                    if (artist.artworkUrl.isNotBlank()) {
                        AsyncImage(
                            model = remember(artist.artworkUrl, ctx) {
                                ImageRequest.Builder(ctx).data(artist.artworkUrl).size(1280, 720).build()
                            },
                            contentDescription = artist.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(MaterialTheme.colorScheme.scrim.copy(alpha = 0.33f), MaterialTheme.colorScheme.scrim.copy(alpha = 0.93f))),
                        ),
                    )
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(if (isTv) 20.dp else 12.dp)
                            .size(44.dp)
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f), CircleShape)
                            .let { if (isTv) it.faserfFocus(CircleShape) else it },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(horizontal = if (isTv) 36.dp else 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = artist.name,
                            color = Color.White,
                            fontSize = if (isTv) 36.sp else 28.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (artist.monthlyListenersLabel.isNotBlank()) {
                            Text(artist.monthlyListenersLabel, color = FaserfDarkColors.TextMuted, fontSize = 13.sp)
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Button(
                                onClick = { artist.topTracks.firstOrNull()?.let { onPlayTrack(it, artist.topTracks) } },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = MaterialTheme.colorScheme.onSecondary),
                                modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp), accent = Color.White) else it },
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Text("Play", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                            }
                            OutlinedButton(
                                onClick = {
                                    val shuffled = artist.topTracks.shuffled()
                                    shuffled.firstOrNull()?.let { onPlayTrack(it, shuffled) }
                                },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp)) else it },
                            ) {
                                Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(16.dp))
                                Text("Shuffle", modifier = Modifier.padding(start = 4.dp))
                            }
                            OutlinedButton(
                                onClick = onStartRadio,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp)) else it },
                            ) {
                                Icon(Icons.Rounded.Radio, null, modifier = Modifier.size(16.dp))
                                Text("Radio", modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }
                }
            }

            if (artist.topTracks.isNotEmpty()) {
                item {
                    Text(
                        "Popular",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = if (isTv) 36.dp else 20.dp),
                    )
                }
                itemsIndexed(artist.topTracks.take(10), key = { _, t -> t.id }) { idx, track ->
                    val isActive = track.id == activeTrackId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isTv) 36.dp else 16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isActive) accentColor.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.04f))
                            .border(0.75.dp, if (isActive) accentColor.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(14.dp))
                            .let { if (isTv) it.faserfFocus(RoundedCornerShape(14.dp), accent = accentColor) else it }
                            .clickable { onPlayTrack(track, artist.topTracks) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "${idx + 1}",
                            color = if (isActive) accentColor else FaserfDarkColors.TextMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.title, color = if (isActive) accentColor else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (track.album.isNotBlank()) {
                                Text(track.album, color = FaserfDarkColors.TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (track.durationMs > 0L) {
                            val sec = (track.durationMs / 1000L)
                            Text("%d:%02d".format(sec / 60L, sec % 60L), color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (artist.albums.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Discography",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = if (isTv) 36.dp else 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = if (isTv) 36.dp else 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(artist.albums, key = { it.id }) { album ->
                                FaserfSquareCoverCard(
                                    title = album.title,
                                    subtitle = album.subtitle,
                                    onClick = { onOpenAlbum(album) },
                                    size = if (isTv) 164.dp else 142.dp,
                                    isTv = isTv,
                                    accentColor = accentColor,
                                    imageContent = if (album.artworkUrl.isNotBlank()) {
                                        {
                                            AsyncImage(
                                                model = remember(album.artworkUrl, ctx) {
                                                    ImageRequest.Builder(ctx).data(album.artworkUrl).size(360, 360).build()
                                                },
                                                contentDescription = album.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }

            if (artist.similarArtists.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Fans Also Like",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = if (isTv) 36.dp else 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = if (isTv) 36.dp else 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(artist.similarArtists, key = { it.first }) { (name, url) ->
                                FaserfArtistCircleCard(
                                    name = name,
                                    onClick = { onOpenSimilarArtist(name) },
                                    isTv = isTv,
                                    accentColor = accentColor,
                                    imageContent = if (url.isNotBlank()) {
                                        {
                                            AsyncImage(
                                                model = remember(url, ctx) {
                                                    ImageRequest.Builder(ctx).data(url).size(300, 300).build()
                                                },
                                                contentDescription = name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
