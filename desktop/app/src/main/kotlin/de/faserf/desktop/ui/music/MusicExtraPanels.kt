// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfGlassCard
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopMusicApi
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMusicStatsSummary
import de.faserf.desktop.state.DesktopMusicUiState
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.ProviderPill

/** Right dock inside `MusicView`: Karaoke Lyrics (+ Romanization/Translation/Genius Meaning), Queue & Audio Lab. */
@Composable
fun MusicRightDockPanel(
    state: DesktopUiState,
    musicState: DesktopMusicUiState,
    controller: DesktopAppController,
    musicCtl: DesktopMusicController,
    positionMs: Long,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    var dockTab by remember { mutableStateOf("lyrics") }
    val lyricsListState = rememberLazyListState()
    val adjustedMs = (positionMs + musicState.lyricsOffsetMs).coerceAtLeast(0L)
    val activeLyricIdx = remember(adjustedMs, state.musicLyrics) {
        DesktopMusicApi.activeLyricIndex(adjustedMs, state.musicLyrics)
    }

    val baseUrl = state.preferences.mediaHubBaseUrl
    val currentTrack = musicState.currentTrack

    LaunchedEffect(activeLyricIdx) {
        if (activeLyricIdx >= 0) lyricsListState.animateScrollToItem(activeLyricIdx)
    }
    LaunchedEffect(currentTrack?.id, musicState.showTranslation, state.musicLyrics.size, baseUrl) {
        if (musicState.showTranslation && state.musicLyrics.isNotEmpty() && baseUrl.isNotBlank()) {
            val translated = musicCtl.parityClient.translateLyrics(
                baseUrl = baseUrl,
                lines = state.musicLyrics.map { it.text },
                targetLang = "en",
            )
            musicCtl.setLyricsTranslations(translated)
        } else if (!musicState.showTranslation) {
            musicCtl.setLyricsTranslations(emptyList())
        }
    }
    LaunchedEffect(currentTrack?.id, baseUrl) {
        if (currentTrack != null && baseUrl.isNotBlank()) {
            val meaning = musicCtl.parityClient.fetchSongMeaning(baseUrl, currentTrack.title, currentTrack.artist)
            musicCtl.setSongMeaning(meaning)
            val related = musicCtl.parityClient.fetchRelated(baseUrl, currentTrack.title, currentTrack.artist, currentTrack.album, currentTrack.id)
            musicCtl.setRelatedCredits(related)
        }
    }

    FaserfGlassCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProviderPill(tr("desk_music_lyrics"), dockTab == "lyrics") { dockTab = "lyrics" }
                    ProviderPill("${tr("desk_music_queue")} (${musicState.queue.size})", dockTab == "queue") { dockTab = "queue" }
                    ProviderPill("Related", dockTab == "related") { dockTab = "related" }
                    ProviderPill("DSP", dockTab == "dsp") { dockTab = "dsp" }
                }
                if (dockTab == "queue" && musicState.queue.isNotEmpty()) {
                    TextButton(onClick = musicCtl::clearQueue) { Text(tr("desk_clear")) }
                }
            }

            when (dockTab) {
                "dsp" -> DesktopAudioLabPanel(
                    music = musicCtl,
                    onApplyMpvProps = { props -> props.forEach { (k, v) -> controller.mpvHost.setProperty(k, v) } },
                )

                "related" -> {
                    val rel = musicState.relatedCredits
                    if (rel.primaryArtist.isNotBlank() || rel.album.isNotBlank()) {
                        Text("Credits", color = DesktopColors.Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOfNotNull(
                                rel.primaryArtist.takeIf { it.isNotBlank() }?.let { "Artist: $it" },
                                rel.album.takeIf { it.isNotBlank() }?.let { "Album: $it" },
                            ).joinToString(" · "),
                            color = palette.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (rel.similarTracks.isEmpty()) {
                        Text("No related tracks loaded yet.", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(rel.similarTracks, key = { "rel:${it.id}" }) { trk ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(trk.title, color = palette.text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        Text(trk.artist, color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(onClick = { musicCtl.playTrack(trk) }) { Text(tr("desk_play")) }
                                }
                            }
                        }
                    }
                }

                "lyrics" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProviderPill("Romaji", musicState.showRomanization) { musicCtl.toggleRomanization() }
                        ProviderPill("Translate", musicState.showTranslation) { musicCtl.toggleTranslation() }
                        TextButton(onClick = { musicCtl.adjustLyricsOffset(-250) }) { Text("-0.25s") }
                        TextButton(onClick = { musicCtl.adjustLyricsOffset(250) }) { Text("+0.25s") }
                    }
                    if (state.musicLyrics.isEmpty()) {
                        Text(
                            musicState.currentTrack?.let { "${it.title} — ${it.artist}" } ?: tr("desk_no_lyrics"),
                            color = palette.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LazyColumn(state = lyricsListState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(state.musicLyrics) { idx, line ->
                                val active = idx == activeLyricIdx
                                val translatedLine = musicState.lyricsTranslations.getOrNull(idx).orEmpty()
                                Column {
                                    Text(
                                        text = if (active) "▶ ${line.text}" else line.text,
                                        color = if (active) palette.accent else palette.textMuted,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        style = if (active) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                                    )
                                    if (musicState.showTranslation && translatedLine.isNotBlank() && translatedLine != line.text) {
                                        Text(translatedLine, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                    if (musicState.songMeaning.isNotBlank()) {
                        HorizontalDivider(color = DesktopColors.Border)
                        Text("Genius Meaning", color = DesktopColors.Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(musicState.songMeaning, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }

                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill(if (musicState.shuffle) "Shuffle On" else "Shuffle", musicState.shuffle) { musicCtl.toggleShuffle() }
                        ProviderPill("Repeat: ${musicState.repeatMode}", musicState.repeatMode != "off") { musicCtl.cycleRepeatMode() }
                    }
                    if (musicState.queue.isEmpty()) {
                        FaserfEmptyState(icon = Icons.Default.QueueMusic, title = tr("desk_music_queue"), description = tr("desk_queue_empty"))
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(musicState.queue, key = { idx, trk -> "q:$idx:${trk.id}" }) { idx, track ->
                                val isCurrent = musicState.currentTrack?.id == track.id
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(track.title, color = if (isCurrent) palette.accent else palette.text, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                                        Text(track.artist, color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (idx > 0) TextButton(onClick = { musicCtl.reorderQueue(idx, idx - 1) }) { Text("↑") }
                                        TextButton(onClick = { musicCtl.playTrack(track) }) { Text(tr("desk_play")) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Together Room collaborative listening panel. */
@Composable
fun MusicTogetherPanel(state: DesktopUiState, musicState: DesktopMusicUiState, musicCtl: DesktopMusicController) {
    var codeInput by remember { mutableStateOf(musicState.togetherRoomCode) }
    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Listen Together Room", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (musicState.togetherRoomCode.isBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = codeInput, onValueChange = { codeInput = it }, label = { Text("Room Code (blank to create)") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        musicCtl.joinOrCreateTogetherRoom(
                            code = codeInput,
                            displayName = state.preferences.receiverName,
                            baseUrl = state.preferences.mediaHubBaseUrl,
                        )
                    }) { Text("Start / Join") }
                }
                if (musicState.togetherStatus.isNotBlank()) {
                    Text(musicState.togetherStatus, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
            } else {
                Text("Active Room: ${musicState.togetherRoomCode}", color = DesktopColors.AccentSecondary, fontWeight = FontWeight.Bold)
                if (musicState.togetherStatus.isNotBlank()) {
                    Text(musicState.togetherStatus, color = DesktopColors.TextSubtle, style = MaterialTheme.typography.labelSmall)
                }
                Text("Connected Peers: ${musicState.togetherPeers.joinToString(", ")}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = musicCtl::leaveTogetherRoom) { Text("Leave Room") }
            }
        }
    }
}

/** Provider Vault credentials & login status panel (Spotify, YouTube Music, SoundCloud, Jellyfin). */
@Composable
fun MusicVaultPanel(state: DesktopUiState, controller: DesktopAppController) {
    var selectedProvider by remember { mutableStateOf("spotify") }
    var tokenInput by remember { mutableStateOf("") }
    var savedMsg by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var configuredMap by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val providers = remember {
        listOf("spotify" to "Spotify", "youtube_music" to "YouTube Music", "soundcloud" to "SoundCloud", "jellyfin" to "Jellyfin")
    }

    LaunchedEffect(refreshTick) {
        configuredMap = withContext(Dispatchers.IO) {
            providers.associate { (id, _) -> id to controller.getSecret("music_vault_$id").isNotBlank() }
        }
    }

    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Provider Vault", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                providers.forEach { (id, label) ->
                    val configured = configuredMap[id] == true
                    ProviderPill(if (configured) "$label ✓" else label, selectedProvider == id) { selectedProvider = id }
                }
            }
            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = { Text("OAuth Token / Cookie for $selectedProvider") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = tokenInput.isNotBlank(), onClick = {
                    controller.saveSecret("music_vault_$selectedProvider", tokenInput)
                    tokenInput = ""
                    refreshTick++
                    savedMsg = "Saved $selectedProvider credential in Desktop DPAPI vault"
                }) { Text("Save to Vault") }
                OutlinedButton(onClick = {
                    controller.saveSecret("music_vault_$selectedProvider", "")
                    refreshTick++
                    savedMsg = "Cleared $selectedProvider credential"
                }) { Text("Clear") }
            }
            if (savedMsg.isNotBlank()) Text(savedMsg, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Listening Stats / Replay modal (30d / All-Time). */
@Composable
fun MusicStatsReplayDialog(
    stats: DesktopMusicStatsSummary,
    onChangeRange: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Listening Stats & Replay", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("7d" to "7 Days", "30d" to "30 Days", "all" to "All Time").forEach { (k, label) ->
                        ProviderPill(label, stats.rangeKey == k) { onChangeRange(k) }
                    }
                }
                Text("Total Listening: ${stats.totalMinutes} min · ${stats.totalPlays} plays", color = DesktopColors.Accent, fontWeight = FontWeight.SemiBold)
                if (stats.topArtists.isNotEmpty()) {
                    Text("Top Artists", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelLarge)
                    stats.topArtists.take(5).forEach { (name, count) ->
                        Text("• $name ($count plays)", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (stats.topTracks.isNotEmpty()) {
                    Text("Top Tracks", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelLarge)
                    stats.topTracks.take(5).forEach { (title, count) ->
                        Text("• $title ($count plays)", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Done") } },
    )
}
