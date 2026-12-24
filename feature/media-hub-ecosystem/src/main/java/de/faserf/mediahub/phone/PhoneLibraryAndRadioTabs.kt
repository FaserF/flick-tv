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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
fun PhoneLibraryTab(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    LaunchedEffect(Unit) { controller.refreshLocalAudio() }
    val likedTracks = ui.queue.filter { it.id in ui.likedTrackIds }

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        item {
            Text("Liked (${likedTracks.size}) • Local Audio (${ui.localTracks.size})", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        items(likedTracks, key = { "lk:${it.id}" }) { t ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh).clickable { controller.playTrack(t, likedTracks) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = Color(0xFF1ED760))
            }
        }
        items(ui.localTracks, key = { it.id }) { loc ->
            val track = PlaybackTrack(id = loc.id, title = loc.title, artist = loc.artist, album = "Local Audio", durationMs = loc.durationMs)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.SurfaceContainer).clickable { controller.playTrack(track, listOf(track)) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(loc.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        item {
            Text("Live Radio (HTTPS • ${ui.radioStations.size})", color = FaserfDarkColors.Ok, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        items(ui.radioStations, key = { it.stationUuid }) { st ->
            val track = PlaybackTrack(id = "radio:${st.stationUuid}", title = st.name, artist = st.country.ifBlank { "Live Radio" }, album = "Radio", artworkUrl = st.favicon)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FaserfDarkColors.Surface2).clickable { controller.playTrack(track, listOf(track)) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Radio, "Radio", tint = Color(0xFF1ED760))
                Column(Modifier.weight(1f)) {
                    Text(st.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${st.country.ifBlank { "Global" }} • ${st.codec} ${if (st.bitrate > 0) "${st.bitrate}k" else ""}", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = Color(0xFF1ED760))
            }
        }
    }
}
