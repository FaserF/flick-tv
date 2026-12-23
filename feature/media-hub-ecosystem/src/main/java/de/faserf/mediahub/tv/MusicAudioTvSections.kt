package de.faserf.mediahub.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediahub.MediaHubAudioPrefs
import de.faserf.mediahub.MediaHubEcosystemClient
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.PlaybackOutputMode

internal val AI_MUSIC_MOODS: List<String> = listOf("Focus", "Chill", "Workout", "Synthwave", "Party")

@Composable
internal fun TrackCard(track: PlaybackTrack, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x77141822), contentColor = Color.White,
            focusedContainerColor = Color(0xDD1E293B), focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, FaserfTvTokens.FocusFill), shape = RoundedCornerShape(16.dp)),
        ),
        modifier = Modifier.width(204.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E293B))) {
                if (track.artworkUrl.isNotBlank()) {
                    AsyncImage(model = track.artworkUrl, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist.ifBlank { "Media Hub" }, color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun MusicRecCard(item: MusicRecItem, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    val (sourceLabel, accent) = resolveMusicSourceBadge(item.source, "")
    val shortBadge = when {
        item.source.contains("spotify", ignoreCase = true) -> "SPOTIFY"
        item.source.contains("omniroute", ignoreCase = true) || item.source.equals("ai", ignoreCase = true) -> "AI DJ"
        item.mood.isNotBlank() -> item.mood.uppercase()
        else -> sourceLabel
    }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x88141822), contentColor = Color.White,
            focusedContainerColor = Color(0xDD1E293B), focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.width(164.dp).height(212.dp).onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), Color(0xFF1E293B)))),
                contentAlignment = Alignment.Center,
            ) {
                if (item.artworkUrl.isNotBlank()) {
                    AsyncImage(model = item.artworkUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = accent, modifier = Modifier.size(34.dp))
                }
                Text(
                    shortBadge, color = Color(0xFF020617), fontSize = 8.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(accent, RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(item.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artist, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.reason.isNotBlank()) {
                Text(item.reason, color = Color(0xFF7DD3FC), fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ActionChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Color(0xFF38BDF8) else Color(0x661C1C22),
            contentColor = if (selected) Color(0xFF020617) else Color.White,
            focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
    ) {
        Text(label, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun MoodChipRow(activeMood: String, isGenerating: Boolean, onSelectMood: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        items(AI_MUSIC_MOODS, key = { it }) { mood ->
            val selected = activeMood.equals(mood, ignoreCase = true)
            Surface(
                onClick = { onSelectMood(mood) },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (selected) Color(0xFF818CF8) else Color(0x66141822),
                    contentColor = if (selected) Color(0xFF020617) else Color(0xFFE2E8F0),
                    focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, if (selected) Color(0xFFC4B5FD) else Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp)),
                    focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                ),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(13.dp))
                    Text(if (selected && isGenerating) "$mood…" else mood, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun PairMediaHubBanner(catalogError: String, onOpenQrLogin: () -> Unit, onRetry: () -> Unit) {
    val isAuthError = catalogError.contains("401")
    val tint = if (isAuthError) Color(0xFFFCD34D) else Color(0xFFFCA5A5)
    val bg = if (isAuthError) Color(0x26F59E0B) else Color(0x26EF4444)
    val msg = if (isAuthError) "Pair Media Hub — AI picks remain active below" else catalogError
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
            .border(1.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isAuthError) Icon(Icons.Default.QrCode2, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(msg, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isAuthError) ActionChip("Pair QR", selected = true, onClick = onOpenQrLogin)
            ActionChip("Retry", onClick = onRetry)
        }
    }
}

@Composable
private fun RecShelfHeader(title: String, badge: String, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (badge.isNotBlank()) {
            Text(
                badge.uppercase(), color = Color(0xFF7DD3FC), fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(Color(0x3338BDF8), RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Text("$count", color = Color(0xFF94A3B8), fontSize = 11.sp)
    }
}

@Composable
internal fun ShelvesAndLibrarySection(
    ui: NativePlayerUiState,
    isLibrary: Boolean,
    onRetry: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    discovery: SmartMusicDiscovery? = null,
    aiPlaylistShelf: MusicRecShelf? = null,
    activeMood: String = "",
    isGeneratingMood: Boolean = false,
    onSelectMood: (String) -> Unit = {},
    onRecFocused: (MusicRecItem) -> Unit = {},
    onPlayRec: (MusicRecItem) -> Unit = {},
    heroContent: (@Composable () -> Unit)? = null,
) {
    if (isLibrary) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.catalogError.isNotBlank()) PairMediaHubBanner(ui.catalogError, onOpenQrLogin, onRetry)
            Text("Library", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (ui.libraryTracks.isEmpty()) {
                if (ui.isLoadingCatalog) {
                    de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 0.dp, count = 5, cardWidth = 176.dp, aspectRatio = 1f)
                } else {
                    Text("No tracks loaded yet.", color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(ui.libraryTracks, key = { it.id }) { t -> TrackCard(t) { onPlay(t, ui.libraryTracks) } }
                }
            }
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        if (heroContent != null) item(key = "music_hero") { heroContent() }
        if (ui.catalogError.isNotBlank()) item(key = "pair_banner") { PairMediaHubBanner(ui.catalogError, onOpenQrLogin, onRetry) }
        item(key = "mood_chips") { MoodChipRow(activeMood, isGeneratingMood, onSelectMood) }
        if (aiPlaylistShelf != null && aiPlaylistShelf.items.isNotEmpty()) {
            item(key = "ai_mix_${aiPlaylistShelf.id}") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecShelfHeader(aiPlaylistShelf.title, aiPlaylistShelf.badge, aiPlaylistShelf.items.size)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(aiPlaylistShelf.items, key = { "${aiPlaylistShelf.id}_${it.id}" }) { rec ->
                            MusicRecCard(rec, onFocused = { onRecFocused(rec) }, onClick = { onPlayRec(rec) })
                        }
                    }
                }
            }
        }
        val recShelves = discovery?.shelves.orEmpty().filter { it.items.isNotEmpty() }
        items(recShelves, key = { "rec_${it.id}" }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(shelf.title, shelf.badge, shelf.items.size)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shelf.items, key = { "${shelf.id}_${it.id}" }) { rec ->
                        MusicRecCard(rec, onFocused = { onRecFocused(rec) }, onClick = { onPlayRec(rec) })
                    }
                }
            }
        }
        items(ui.homeShelves, key = { "hub_${it.id}" }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(shelf.title, "Media Hub", shelf.items.size)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(shelf.items, key = { "${shelf.id}_${it.id}" }) { t -> TrackCard(t) { onPlay(t, shelf.items) } }
                }
            }
        }
        if (recShelves.isEmpty() && aiPlaylistShelf == null && ui.homeShelves.isEmpty()) {
            item(key = "empty_state") {
                if (ui.isLoadingCatalog) {
                    de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 180.dp, count = 5, cardWidth = 190.dp, aspectRatio = 1f)
                } else {
                    Text("No music shelves loaded yet.", color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
internal fun SearchSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(340.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x991E293B)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color(0xFF38BDF8)), modifier = Modifier.fillMaxWidth(),
                )
            }
            ActionChip("Search") { controller.searchCatalog(query) }
            ActionChip("Lo-Fi") { query = "lofi"; controller.searchCatalog(query) }
            ActionChip("Synthwave") { query = "synthwave"; controller.searchCatalog(query) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(ui.searchResults, key = { it.id }) { t -> TrackCard(t) { onPlay(t, ui.searchResults) } }
        }
    }
}

@Composable
internal fun ExtensionsSection(ui: NativePlayerUiState, controller: FaserfPlaybackController, onOpenAdminWeb: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip("Refresh", onClick = controller::refreshExtensions)
            ActionChip("Update All", onClick = controller::updateAllExtensions)
            ActionChip("Admin WebView", onClick = onOpenAdminWeb)
        }
        if (ui.extensions.isEmpty()) {
            Text(ui.catalogError.ifBlank { "No plugins reported by Media Hub." }, color = Color(0xFF94A3B8), fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.extensions, key = { it.id }) { ext ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x66141822)).padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("${ext.name}  v${ext.version}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (ext.updateAvailable) "Update available" else ext.id, color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        ActionChip(if (ext.enabled) "Enabled" else "Disabled", selected = ext.enabled) { controller.toggleExtension(ext.id, !ext.enabled) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AudioLabSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    configStore: EcosystemConfigStore? = null,
) {
    val scope = rememberCoroutineScope()
    val client = remember(configStore) { configStore?.let(::MediaHubEcosystemClient) }
    var audioPrefs by remember(configStore) {
        mutableStateOf(
            MediaHubAudioPrefs(
                crossfadeSeconds = configStore?.current?.crossfadeSeconds ?: 4,
                djMixEnabled = configStore?.current?.djMixEnabled ?: false,
                gaplessPreload = configStore?.current?.gaplessPreload ?: true,
                normalizeVolume = configStore?.current?.normalizeVolume ?: true,
            ),
        )
    }
    var syncNote by remember { mutableStateOf("") }

    LaunchedEffect(client) {
        client?.fetchAudioPrefs()?.let { audioPrefs = it }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Audio & DJ AutoMix", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (syncNote.isNotBlank()) Text(syncNote, color = Color(0xFF7DD3FC), fontSize = 11.sp)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ActionChip("Crossfade ${audioPrefs.crossfadeSeconds}s", selected = audioPrefs.crossfadeSeconds > 0) {
                            val steps = listOf(0, 2, 4, 6, 8, 12)
                            val next = audioPrefs.copy(crossfadeSeconds = steps[(steps.indexOf(audioPrefs.crossfadeSeconds) + 1) % steps.size])
                            audioPrefs = next
                            client?.let { c -> scope.launch { syncNote = if (c.pushAudioPrefs(next)) "Synced to Media Hub" else "Saved locally" } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.djMixEnabled) "DJ AutoMix: ON" else "DJ AutoMix: OFF", selected = audioPrefs.djMixEnabled) {
                            val next = audioPrefs.copy(djMixEnabled = !audioPrefs.djMixEnabled)
                            audioPrefs = next
                            controller.setTransitionStyle(if (next.djMixEnabled) TransitionStyle.SMART else TransitionStyle.FADE)
                            client?.let { c -> scope.launch { syncNote = if (c.pushAudioPrefs(next)) "DJ AutoMix synced" else "Saved locally" } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.gaplessPreload) "Gapless: ON" else "Gapless: OFF", selected = audioPrefs.gaplessPreload) {
                            val next = audioPrefs.copy(gaplessPreload = !audioPrefs.gaplessPreload)
                            audioPrefs = next
                            client?.let { c -> scope.launch { c.pushAudioPrefs(next) } }
                        }
                    }
                    item {
                        ActionChip(if (audioPrefs.normalizeVolume) "Normalize: ON" else "Normalize: OFF", selected = audioPrefs.normalizeVolume) {
                            val next = audioPrefs.copy(normalizeVolume = !audioPrefs.normalizeVolume)
                            audioPrefs = next
                            client?.let { c -> scope.launch { c.pushAudioPrefs(next) } }
                        }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Output Target", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(PlaybackOutputMode.entries) { m -> ActionChip(m.label, selected = ui.outputMode == m) { controller.setOutputMode(m) } }
                    items(ui.castDevices, key = { it.id }) { d -> ActionChip("Cast: ${d.name}") { controller.castToDevice(d.id) } }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DJ Transition Style", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(TransitionStyle.entries) { st -> ActionChip(st.name, selected = ui.transitionStyle == st) { controller.setTransitionStyle(st) } }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("10-Band EQ Preset", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(FaserfPlaybackController.EQ_PRESETS, key = { it.name }) { p -> ActionChip(p.name, selected = ui.eqPreset.name == p.name) { controller.setEqPreset(p) } }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { spd ->
                    ActionChip("${spd}x", selected = ui.playbackSpeed == spd) { controller.setSpeedAndPitch(spd, ui.playbackPitch) }
                }
                ActionChip(if (ui.skipSilence) "Skip Silence: ON" else "Skip Silence: OFF", selected = ui.skipSilence) { controller.setSkipSilence(!ui.skipSilence) }
            }
        }
    }
}

@Composable
internal fun TogetherSection(ui: NativePlayerUiState, controller: FaserfPlaybackController) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip("Create Room") { controller.createTogetherRoom("Living Room") }
            ActionChip("Refresh Rooms", onClick = controller::refreshTogetherRooms)
            if (ui.togetherRoomCode.isNotBlank()) Text("Active: ${ui.togetherRoomCode}", color = Color(0xFF38BDF8), fontSize = 13.sp)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(ui.togetherRooms, key = { it.id }) { room -> ActionChip("${room.name} (${room.members})") { controller.joinTogetherRoom(room.id) } }
        }
    }
}
