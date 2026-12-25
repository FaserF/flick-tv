// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfGlassCard
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopMusicApi
import de.faserf.desktop.state.DesktopMusicProvider
import de.faserf.desktop.state.DesktopUiState

/**
 * 100% Native Multi-Provider Music view with SponsorBlock auto-skip awareness,
 * time-synced scrolling lyrics (`line.timeMs <= positionMs`), and an interactive Queue panel.
 */
@Composable
fun MusicView(state: DesktopUiState, controller: DesktopAppController) {
    var query by remember(state.searchQuery) { mutableStateOf(state.searchQuery) }
    var rightTab by remember { mutableStateOf("lyrics") }
    val lyricsListState = rememberLazyListState()
    val palette = LocalFaserfPalette.current
    val positionMs = ((state.playback?.positionSeconds ?: 0.0) * 1000.0).toLong()
    val activeLyricIdx = remember(positionMs, state.musicLyrics) {
        DesktopMusicApi.activeLyricIndex(positionMs, state.musicLyrics)
    }

    LaunchedEffect(activeLyricIdx) {
        if (activeLyricIdx >= 0) {
            lyricsListState.animateScrollToItem(activeLyricIdx)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).testTag("route/music"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FaserfHeroBanner(
            title = tr("desk_route_music"),
            subtitle = tr("desk_music_subtitle"),
            badge = state.selectedMusicProvider.label,
            leadingIcon = Icons.Default.MusicNote,
            actions = {
                if (state.musicSkipSegments.isNotEmpty()) {
                    Text(
                        tr("desk_sponsorblock_active", state.musicSkipSegments.size),
                        color = palette.success,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                OutlinedButton(
                    modifier = Modifier.testTag("action/cast.start"),
                    onClick = controller::castCurrentMusicQueue,
                ) { Text(tr("desk_cast_queue")) }
                de.faserf.desktop.ui.handoff.HandoffActionButton(
                    onClick = {
                        val active = state.activeTrack
                        val queue = state.musicQueue.ifEmpty { listOfNotNull(active) }
                        controller.openHandoff(
                            de.faserf.cast.handoff.UniversalHandoffPayload(
                                kind = de.faserf.cast.handoff.HandoffContentKind.MUSIC_AUDIO,
                                title = active?.title ?: "Desktop Queue",
                                subtitle = active?.artist.orEmpty(),
                                streamUrl = active?.let {
                                    controller.musicApi.resolveStreamUrl(state.preferences.mediaHubBaseUrl, it)
                                }.orEmpty(),
                                trackIds = queue.map { it.id },
                                positionMs = positionMs,
                                provider = active?.provider?.wire,
                            ),
                        )
                    },
                )
            },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (provider in DesktopMusicProvider.entries) {
                ProviderPill(
                    label = provider.label,
                    selected = state.selectedMusicProvider == provider,
                    onClick = { controller.selectMusicProvider(provider) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(tr("desk_search_music_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                modifier = Modifier.testTag("action/music.search"),
                onClick = { controller.searchMusic(query) },
            ) { Text(tr("desk_search")) }
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(modifier = Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.musicTracks.isEmpty()) {
                    item {
                        FaserfEmptyState(
                            icon = Icons.Default.MusicNote,
                            title = tr("desk_route_music"),
                            description = if (state.preferences.mediaHubBaseUrl.isBlank()) {
                                tr("desk_music_configure_hint")
                            } else {
                                tr("desk_music_search_hint")
                            },
                        )
                    }
                } else {
                    items(state.musicTracks, key = { "${it.provider.wire}:${it.id}" }) { track ->
                        FaserfGlassCard(modifier = Modifier.fillMaxWidth(), onClick = { controller.playMusicTrack(track) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(track.title, color = palette.text, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${track.artist} • ${track.provider.label}",
                                        color = palette.textMuted,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Button(onClick = { controller.playMusicTrack(track) }) { Text(tr("desk_play")) }
                            }
                        }
                    }
                }
            }

            FaserfGlassCard(modifier = Modifier.weight(0.42f).fillMaxSize()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProviderPill(tr("desk_music_lyrics"), selected = rightTab == "lyrics") { rightTab = "lyrics" }
                            ProviderPill("${tr("desk_music_queue")} (${state.musicQueue.size})", selected = rightTab == "queue") { rightTab = "queue" }
                        }
                        if (rightTab == "queue" && state.musicQueue.isNotEmpty()) {
                            TextButton(onClick = controller::clearQueue) { Text(tr("desk_clear")) }
                        }
                    }

                    if (rightTab == "lyrics") {
                        if (state.musicLyrics.isEmpty()) {
                            Text(
                                state.activeTrack?.let { "${it.title} — ${it.artist}" } ?: tr("desk_no_lyrics"),
                                color = palette.textMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            LazyColumn(state = lyricsListState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(state.musicLyrics) { idx, line ->
                                    val active = idx == activeLyricIdx
                                    Text(
                                        text = line.text,
                                        color = if (active) palette.accent else palette.textMuted,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        style = if (active) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    } else {
                        if (state.musicQueue.isEmpty()) {
                            FaserfEmptyState(
                                icon = Icons.Default.QueueMusic,
                                title = tr("desk_music_queue"),
                                description = tr("desk_queue_empty"),
                            )
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(state.musicQueue, key = { "q:${it.provider.wire}:${it.id}" }) { track ->
                                    val isCurrent = state.activeTrack?.id == track.id && state.activeTrack?.provider == track.provider
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                color = if (isCurrent) palette.accent else palette.text,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            Text(track.artist, color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(onClick = { controller.playMusicTrack(track) }) { Text(tr("desk_play")) }
                                            TextButton(onClick = { controller.removeFromQueue(track) }) { Text(tr("desk_remove")) }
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
}
