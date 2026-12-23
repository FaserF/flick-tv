package de.faserf.mediahub.phone

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.cast.MusicCastBar
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.playServerInstantMix
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.toPlaybackTrack

private enum class MusicPhoneTab(val label: String) {
    DISCOVER("Discover"),
    SEARCH("Search"),
    SERVER("JF & Emby"),
    QUEUE("Queue"),
}

/**
 * Material 3 Expressive Smartphone variant of the 100% Native Core-6 `Music` Virtual App.
 * Unifies Spotify, YouTube Music, SoundCloud, Radio (Media Hub), Jellyfin/Emby Music,
 * and centralized `cast-core` Music Queue casting with zero external app launches.
 */
@Composable
fun MusicPhoneScreen(
    controller: FaserfPlaybackController,
    tier: FaserfGlassTier = FaserfGlassTier.FROST_BLUR,
    onOpenNowPlaying: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsState()
    var activeTab by remember { mutableStateOf(MusicPhoneTab.DISCOVER) }
    var searchQuery by remember { mutableStateOf("") }
    var showCastPicker by remember { mutableStateOf(false) }
    var expandedPlayer by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        controller.connect()
        controller.refreshHomeAndLibrary()
    }

    if (expandedPlayer) {
        ImmersivePlayerOverlay(
            controller = controller,
            tier = tier,
            onCollapse = { expandedPlayer = false },
        )
        return
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF060913))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.media_music_title), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${ui.activeProviderFilter.label} · ${ui.musicBitratePreset.label}",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                    )
                }
                IconButton(onClick = { showCastPicker = true }) {
                    Icon(Icons.Default.Cast, "Cast queue", tint = Color(0xFF38BDF8))
                }
            }

            MusicCastBar(bridge = controller.castBridge, onOpenPicker = { showCastPicker = true })

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MusicProviderFilter.entries, key = { it.name }) { filter ->
                    FilterChip(
                        selected = ui.activeProviderFilter == filter,
                        onClick = {
                            controller.setProviderFilter(filter)
                            if (filter == MusicProviderFilter.JELLYFIN_EMBY) activeTab = MusicPhoneTab.SERVER
                        },
                        label = { Text(filter.shortLabel, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF22C55E),
                            selectedLabelColor = Color(0xFF020617),
                            containerColor = Color(0xFF141822),
                            labelColor = Color(0xFFE2E8F0),
                        ),
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(MusicPhoneTab.entries, key = { it.name }) { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = {
                            activeTab = tab
                            if (tab == MusicPhoneTab.SERVER) controller.refreshServerMusic()
                        },
                        label = { Text(tab.label, fontSize = 12.sp) },
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    MusicPhoneTab.DISCOVER -> DiscoverList(
                        tracks = (ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
                            ui.homeShelves.flatMap { it.items } +
                            ui.libraryTracks)
                            .filter { ui.activeProviderFilter.matchesTrack(it) }
                            .distinctBy { "${it.source}:${it.id}" },
                        error = ui.catalogError,
                        onPlay = { t, list -> controller.playTrack(t, list) },
                        onPlayNext = controller::playNext,
                        onAddToQueue = controller::addToQueue,
                    )
                    MusicPhoneTab.SEARCH -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF141822)).padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.Search, null, tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                                cursorBrush = SolidColor(Color(0xFF38BDF8)),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Go",
                                color = Color(0xFF38BDF8),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { controller.searchCatalog(searchQuery, ui.activeProviderFilter) },
                            )
                        }
                        DiscoverList(
                            tracks = ui.searchResults,
                            error = ui.catalogError,
                            onPlay = { t, list -> controller.playTrack(t, list) },
                            onPlayNext = controller::playNext,
                            onAddToQueue = controller::addToQueue,
                        )
                    }
                    MusicPhoneTab.SERVER -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(MusicBitratePreset.entries, key = { it.wireName }) { preset ->
                                FilterChip(
                                    selected = ui.musicBitratePreset == preset,
                                    onClick = { controller.setMusicBitratePreset(preset) },
                                    label = { Text(preset.label, fontSize = 11.sp) },
                                )
                            }
                            ui.serverMusic.tracks.firstOrNull()?.let { seed ->
                                item(key = "mix") {
                                    FilterChip(
                                        selected = false,
                                        onClick = { controller.playServerInstantMix(seed.id) },
                                        label = { Text(stringResource(R.string.media_instant_mix), fontSize = 11.sp) },
                                    )
                                }
                            }
                        }
                        DiscoverList(
                            tracks = ui.serverMusic.tracks,
                            error = ui.serverMusic.error,
                            onPlay = { t, list -> controller.playTrack(t, list) },
                            onPlayNext = controller::playNext,
                            onAddToQueue = controller::addToQueue,
                        )
                    }
                    MusicPhoneTab.QUEUE -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                        itemsIndexed(ui.queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (track.id == ui.track?.id) Color(0x3338BDF8) else Color(0xFF141822))
                                    .clickable { controller.jumpToQueueIndex(idx) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1)
                                }
                                if (idx > 0) IconButton(onClick = { controller.reorderQueue(idx, idx - 1) }) {
                                    Icon(Icons.Default.ArrowUpward, "Move up", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                if (idx < ui.queue.lastIndex) IconButton(onClick = { controller.reorderQueue(idx, idx + 1) }) {
                                    Icon(Icons.Default.ArrowDownward, "Move down", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { controller.removeFromQueue(idx) }) {
                                    Icon(Icons.Default.DeleteOutline, "Remove", tint = Color(0xFFFCA5A5), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (ui.track != null) {
                ImmersiveMiniPlayer(
                    controller = controller,
                    tier = tier,
                    onExpand = {
                        if (onOpenNowPlaying != null) onOpenNowPlaying() else expandedPlayer = true
                    },
                )
            }
        }

        if (showCastPicker) {
            Box(
                Modifier.fillMaxSize().background(Color(0x99020617)).padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                MusicCastPickerDialog(
                    bridge = controller.castBridge,
                    onSelectPeer = { peer -> controller.castCurrentQueueTo(peer) },
                    onDismiss = { showCastPicker = false },
                )
            }
        }
    }
}

@Composable
private fun DiscoverList(
    tracks: List<PlaybackTrack>,
    error: String,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onAddToQueue: (PlaybackTrack) -> Unit,
) {
    if (tracks.isEmpty()) {
        Text(
            error.ifBlank { "No tracks available for this source yet." },
            color = Color(0xFF94A3B8),
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(tracks, key = { "${it.source}:${it.id}" }) { track ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF141822))
                    .clickable { onPlay(track, tracks) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1E293B)), contentAlignment = Alignment.Center) {
                    if (track.artworkUrl.isNotBlank()) {
                        AsyncImage(model = track.artworkUrl, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Default.MusicNote, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onPlayNext(track) }) {
                    Icon(Icons.Default.QueuePlayNext, "Play next", tint = Color(0xFFCBD5E1), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onAddToQueue(track) }) {
                    Icon(Icons.Default.PlaylistAdd, "Add to queue", tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
