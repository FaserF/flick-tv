// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediacore.radio.RadioMood
import de.faserf.mediacore.radio.RadioVariety
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.PerDeviceAudioProfileStore
import de.faserf.mediahub.controller.loadMusicSamples
import de.faserf.mediahub.controller.loadPodcastFeed
import de.faserf.mediahub.controller.loadRelatedTracks
import de.faserf.mediahub.controller.loadReplayAndMixes
import de.faserf.mediahub.controller.setAbLoopPoint
import de.faserf.mediahub.controller.setLyricsOptions
import de.faserf.mediahub.controller.startTunedRadio
import de.faserf.mediahub.controller.translateCurrentLyrics
import de.faserf.mediahub.controller.triggerAiDjAndAsk

/** Vertical swipeable Music Samples preview feed. */
@Composable
fun MusicSamplesTabView(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    LaunchedEffect(Unit) { if (ui.samplesFeed.isEmpty()) controller.loadMusicSamples() }

    if (ui.samplesFeed.isEmpty()) {
        Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No samples loaded yet", color = Color.White, fontWeight = FontWeight.SemiBold)
            Button(onClick = { controller.loadMusicSamples() }, modifier = Modifier.padding(top = 8.dp)) { Text("Load Samples") }
        }
        return
    }
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(ui.samplesFeed, key = { "smp:${it.id}" }) { sample ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("PREVIEW", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(sample.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(sample.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.playTrack(sample, ui.samplesFeed) }) { Text("Play Full Song") }
                    OutlinedButton(onClick = { controller.addToQueue(sample) }) { Text("Add to Queue") }
                }
            }
        }
    }
}

/** Unified Radio Tuner + Radio Browser + Podcasts tab content. */
@Composable
fun MusicRadioAndPodcastsTabView(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    var seedsText by remember { mutableStateOf(ui.track?.artist.orEmpty()) }
    var variety by remember { mutableStateOf(RadioVariety.BLEND) }
    var mood by remember { mutableStateOf(RadioMood.ANY) }
    var podUrl by remember { mutableStateOf("") }

    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Dynamic Radio Tuner", color = Color.White, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = seedsText,
                    onValueChange = { seedsText = it },
                    label = { Text("Seed artists (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RadioVariety.entries) { v ->
                        FilterChip(selected = variety == v, onClick = { variety = v }, label = { Text(v.label) })
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RadioMood.entries) { m ->
                        FilterChip(selected = mood == m, onClick = { mood = m }, label = { Text(m.label) })
                    }
                }
                Button(onClick = {
                    val seeds = seedsText.split(",").map(String::trim).filter(String::isNotEmpty)
                    controller.startTunedRadio(seeds, variety, mood)
                }) { Text("Start Tuned Radio") }
            }
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Podcasts (RSS / Atom)", color = Color.White, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = podUrl,
                        onValueChange = { podUrl = it },
                        label = { Text("https://.../feed.xml") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(enabled = podUrl.startsWith("https://"), onClick = { controller.loadPodcastFeed(podUrl.trim()) }) {
                        Text("Load")
                    }
                }
                ui.podcastEpisodes.forEach { ep ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val tr = PlaybackTrack("pod:${ep.id}", ep.audioUrl, ep.title, "Podcast", "", ep.artworkUrl, ep.durationSec * 1000L, "podcast")
                                controller.playTrack(tr, listOf(tr))
                            }.padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(ep.title, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${ep.durationSec / 60}m", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                }
            }
        }
        item { PhoneRadioTab(controller = controller) }
    }
}

/** Studio & Replay tab: Story Cards + AI DJ + Ask Music + DSP/AutoEq + Extension Console. */
@Composable
fun MusicStudioAndReplayTabView(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    var askPrompt by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { controller.loadReplayAndMixes() }

    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Replay Story Card", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(ui.replaySummary.ifBlank { "Play tracks to unlock your personalized Replay summary." }, color = Color.White, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.triggerAiDjAndAsk("") }) { Text("AI DJ Intro") }
                    OutlinedButton(onClick = { controller.loadReplayAndMixes() }) { Text("Refresh") }
                }
                if (ui.aiDjCommentary.isNotBlank()) Text(ui.aiDjCommentary, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = askPrompt,
                        onValueChange = { askPrompt = it },
                        label = { Text("Ask Music AI") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(enabled = askPrompt.isNotBlank(), onClick = { controller.triggerAiDjAndAsk(askPrompt); askPrompt = "" }) {
                        Text("Ask")
                    }
                }
                if (ui.askMusicAnswer.isNotBlank()) Text(ui.askMusicAnswer, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            }
        }
        item { AudioLabExtendedControls(controller = controller) }
        if (ui.extensionConsoleLogs.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Extension Debug Console", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    ui.extensionConsoleLogs.takeLast(12).forEach { line ->
                        Text(line, color = Color.White.copy(alpha = 0.78f), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

/** Compact Stats for Nerds + A-B Loop HUD for Now Playing overlays. */
@Composable
fun MusicStatsForNerdsHud(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    val badge = PerDeviceAudioProfileStore.formatSpectralBadge(ui.spectralReport, ui.codecBadge)
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Stats for Nerds · $badge · Route: ${ui.activeAudioRoute.label}", color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "A ${ui.audioLab.abLoop.startMs?.div(1000)?.let { "${it}s" } ?: "-"}",
                color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.setAbLoopPoint(startMs = ui.positionMs) }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                "B ${ui.audioLab.abLoop.endMs?.div(1000)?.let { "${it}s" } ?: "-"}",
                color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.setAbLoopPoint(endMs = ui.positionMs) }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                "-50ms", color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.setLyricsOptions(offsetMs = ui.lyricsOffsetMs - 50L) }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                "+50ms", color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.setLyricsOptions(offsetMs = ui.lyricsOffsetMs + 50L) }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                "Trans", color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.translateCurrentLyrics() }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                "Related", color = Color.White, fontSize = 10.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { controller.loadRelatedTracks() }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
