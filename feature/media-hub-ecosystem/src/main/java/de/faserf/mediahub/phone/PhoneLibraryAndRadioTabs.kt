// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.mediahub.ui.MusicCollectionDetail

@Composable
fun PhoneLibraryTab(
    controller: FaserfPlaybackController,
    modifier: Modifier = Modifier,
    onOpenCollection: ((MusicCollectionDetail) -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    LaunchedEffect(Unit) { controller.refreshLocalAudio() }

    val allKnownTracks = (
        ui.libraryTracks +
            ui.homeShelves.flatMap { it.items } +
            ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
            ui.serverMusic.tracks +
            ui.queue
        ).distinctBy { it.id }
    val likedTracks = allKnownTracks.filter { it.id in ui.likedTrackIds }
    val localTracks = ui.localTracks.map { loc ->
        PlaybackTrack(
            id = loc.id,
            uri = loc.uri,
            title = loc.title,
            artist = loc.artist,
            album = "Local Audio",
            durationMs = loc.durationMs,
            source = "local",
        )
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item {
            Text(
                "Liked (${likedTracks.size}) • Albums (${ui.serverMusic.albums.size}) • Local (${localTracks.size})",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (onOpenCollection != null && ui.serverMusic.albums.isNotEmpty()) {
            items(ui.serverMusic.albums.take(6), key = { "alb:${it.id}" }) { alb ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable {
                            val albTracks = ui.serverMusic.tracks.filter { it.album.equals(alb.name, ignoreCase = true) }
                            onOpenCollection(
                                MusicCollectionDetail(
                                    id = alb.id,
                                    title = alb.name,
                                    subtitle = alb.artists.joinToString(", "),
                                    source = "jellyfin",
                                    artworkUrl = alb.primaryImageUrl.orEmpty(),
                                    tracks = albTracks,
                                ),
                            )
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Album, "Album", tint = FaserfDarkColors.Info)
                    Column(Modifier.weight(1f)) {
                        Text(alb.name, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(alb.artists.joinToString(", "), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        items(likedTracks, key = { "lk:${it.id}" }) { t ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.playTrack(t, likedTracks) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = FaserfDarkColors.Ok)
            }
        }
        items(localTracks, key = { it.id }) { loc ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.SurfaceContainer)
                    .clickable { controller.playTrack(loc, localTracks) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(loc.title, color = FaserfDarkColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${loc.artist} • Local", color = FaserfDarkColors.TextSubtle, fontSize = 11.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = M3ExpressiveTokens.AccentPrimary)
            }
        }
    }
}

@Composable
fun PhoneRadioTab(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    LaunchedEffect(Unit) { if (ui.radioStations.isEmpty()) controller.refreshRadioTop() }

    val radioTracks = ui.radioStations.map { st ->
        PlaybackTrack(
            id = "radio:${st.stationUuid}",
            uri = st.streamUrl,
            title = st.name,
            artist = st.country.ifBlank { "Live Radio" },
            album = "Radio",
            artworkUrl = st.favicon,
            source = "radio",
        )
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item {
            Text(
                "Live Radio (HTTPS • ${ui.radioStations.size})",
                color = FaserfDarkColors.Ok,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        items(ui.radioStations.zip(radioTracks), key = { it.first.stationUuid }) { (st, track) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(FaserfDarkColors.Surface2)
                    .clickable { controller.playTrack(track, radioTracks) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Radio, "Radio", tint = FaserfDarkColors.Ok)
                Column(Modifier.weight(1f)) {
                    Text(st.name, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${st.country.ifBlank { "Global" }} • ${st.codec} ${if (st.bitrate > 0) "${st.bitrate}k" else ""}",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 11.sp,
                    )
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = FaserfDarkColors.Ok)
            }
        }
    }
}
