// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfGlassCard
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMusicUiState
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.ProviderPill
import de.faserf.desktop.ui.desktopContextMenuItems
import java.nio.file.Path

/** Home/Discover shelves + AI Mood chips. */
@Composable
fun MusicDiscoverPanel(
    state: DesktopUiState,
    musicState: DesktopMusicUiState,
    controller: DesktopAppController,
    musicCtl: DesktopMusicController,
) {
    val palette = LocalFaserfPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopMusicUiState.AI_MOODS.forEach { mood ->
                ProviderPill("AI Mood: $mood", musicState.selectedMood == mood) {
                    musicCtl.selectMood(mood)
                    controller.searchMusic(mood)
                }
            }
        }
        val playLabel = tr("desk_play")
        FaserfScrollableLazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.musicTracks.isEmpty()) {
                item {
                    FaserfEmptyState(
                        icon = Icons.Default.MusicNote,
                        title = tr("desk_route_music"),
                        description = if (state.preferences.mediaHubBaseUrl.isBlank()) tr("desk_music_configure_hint") else tr("desk_music_search_hint"),
                    )
                }
            } else {
                items(state.musicTracks, key = { "${it.provider.wire}:${it.id}" }) { track ->
                    FaserfContextMenuArea(
                        items = {
                            desktopContextMenuItems(
                                copyLabel = "Copy Track",
                                copyText = "${track.title} — ${track.artist}",
                                openLabel = playLabel,
                                onOpen = { controller.playMusicTrack(track) },
                            )
                        },
                    ) {
                        FaserfGlassCard(
                            modifier = Modifier.fillMaxWidth().faserfPointerHand(),
                            onClick = { controller.playMusicTrack(track) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(track.title, color = palette.text, fontWeight = FontWeight.SemiBold)
                                    Text("${track.artist} • ${track.provider.label}", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { musicCtl.toggleLike(track.id) }) {
                                        Text(if (track.id in musicState.likedIds) "♥" else "♡")
                                    }
                                    Button(modifier = Modifier.faserfPointerHand(), onClick = { controller.playMusicTrack(track) }) { Text(tr("desk_play")) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Library tab covering Playlists, Albums, Artists, Liked, Downloads, and Local Folders. */
@Composable
fun MusicLibraryPanel(
    state: DesktopUiState,
    musicState: DesktopMusicUiState,
    controller: DesktopAppController,
    musicCtl: DesktopMusicController,
) {
    val palette = LocalFaserfPalette.current
    var subTab by remember { mutableStateOf("liked") }
    var folderInput by remember { mutableStateOf(System.getProperty("user.home").orEmpty() + "/Music") }
    var scanNotice by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "liked" to "Liked (${musicState.likedIds.size})",
                "playlists" to "Playlists",
                "albums" to "Albums",
                "artists" to "Artists",
                "downloads" to "Downloads",
                "local" to "Local Folders (${musicState.localTracks.size})",
            ).forEach { (id, label) ->
                ProviderPill(label, subTab == id) { subTab = id }
            }
        }

        if (subTab == "local") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = folderInput,
                    onValueChange = { folderInput = it },
                    label = { Text("Local Music Folder Path") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    val found = musicCtl.scanLocalFolder(Path.of(folderInput.trim()))
                    scanNotice = "Indexed ${found.size} audio file(s)"
                }) { Text("Scan") }
            }
            if (scanNotice.isNotBlank()) Text(scanNotice, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
        }

        val itemsToShow: List<DesktopMiniBarTrack> = when (subTab) {
            "liked" -> (musicState.queue + musicState.localTracks).distinctBy { it.id }.filter { it.id in musicState.likedIds }
            "local" -> musicState.localTracks
            else -> musicState.queue.ifEmpty {
                state.musicTracks.map { t ->
                    DesktopMiniBarTrack(t.id, t.title, t.artist, t.album, t.streamUrl.orEmpty(), t.artworkUrl.orEmpty(), t.durationMs / 1000.0, t.provider.wire)
                }
            }
        }

        if (itemsToShow.isEmpty()) {
            FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("No items in $subTab yet. Like tracks, scan a local folder, or sync from Media Hub.", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(itemsToShow, key = { "${subTab}:${it.id}" }) { trk ->
                    FaserfGlassCard(modifier = Modifier.fillMaxWidth(), onClick = { musicCtl.playTrack(trk) }) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(trk.title, color = palette.text, fontWeight = FontWeight.Medium)
                                Text("${trk.artist}${if (trk.album.isNotBlank()) " · ${trk.album}" else ""}", color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            Button(onClick = { musicCtl.playTrack(trk) }) { Text(tr("desk_play")) }
                        }
                    }
                }
            }
        }
    }
}

/** Live Radio stations panel. */
@Composable
fun MusicRadioPanel(musicState: DesktopMusicUiState, musicCtl: DesktopMusicController) {
    val palette = LocalFaserfPalette.current
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(musicState.radioStations, key = { it.id }) { st ->
            FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(st.name, color = palette.text, fontWeight = FontWeight.SemiBold)
                        Text("${st.genre} · Live Stream", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = {
                        musicCtl.playTrack(
                            DesktopMiniBarTrack(id = "radio:${st.id}", title = st.name, artist = st.genre, streamUrl = st.streamUrl, provider = "radio"),
                        )
                    }) { Text("Tune") }
                }
            }
        }
    }
}
