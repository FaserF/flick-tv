package de.faserf.mediahub.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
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
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.PlaybackOutputMode

@Composable
internal fun TrackCard(track: PlaybackTrack, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x77141822),
            contentColor = Color.White,
            focusedContainerColor = Color(0xDD1E293B),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, FaserfTvTokens.FocusFill), shape = RoundedCornerShape(16.dp)),
        ),
        modifier = Modifier.width(204.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().size(116.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E293B))) {
                if (track.artworkUrl.isNotBlank()) {
                    AsyncImage(model = track.artworkUrl, contentDescription = track.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().size(116.dp))
                }
            }
            Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist.ifBlank { "Media Hub" }, color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            focusedContainerColor = FaserfTvTokens.FocusFill,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
    ) {
        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun ShelvesAndLibrarySection(
    ui: NativePlayerUiState,
    isLibrary: Boolean,
    onRetry: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ui.catalogError.isNotBlank()) {
            val isAuthError = ui.catalogError.contains("401")
            val msg = if (isAuthError) "Media Hub sign-in required — pair via QR." else ui.catalogError
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(msg, color = if (isAuthError) Color(0xFFFCD34D) else Color(0xFFFCA5A5), fontSize = 13.sp)
                if (isAuthError) ActionChip("Pair QR", selected = true, onClick = onOpenQrLogin)
                ActionChip("Retry", onClick = onRetry)
            }
        }
        val tracks = if (isLibrary) ui.libraryTracks else ui.homeShelves.flatMap { it.items }.ifEmpty { ui.queue }
        if (isLibrary || ui.homeShelves.isEmpty()) {
            Text(if (isLibrary) "Library" else "Home Shelves", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (tracks.isEmpty()) {
                Text(if (ui.isLoadingCatalog) "Loading from Media Hub..." else "No tracks loaded yet.", color = Color(0xFF94A3B8), fontSize = 13.sp)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(tracks, key = { it.id }) { t -> TrackCard(t) { onPlay(t, tracks) } }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(ui.homeShelves, key = { it.id }) { shelf ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(shelf.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(shelf.items, key = { "${shelf.id}_${it.id}" }) { t -> TrackCard(t) { onPlay(t, shelf.items) } }
                        }
                    }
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
            Box(
                Modifier.width(340.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x991E293B)).padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color(0xFF38BDF8)),
                    modifier = Modifier.fillMaxWidth(),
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("${ext.name}  v${ext.version}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (ext.updateAvailable) "Update available" else ext.id, color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        ActionChip(if (ext.enabled) "Enabled" else "Disabled", selected = ext.enabled) {
                            controller.toggleExtension(ext.id, !ext.enabled)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AudioLabSection(ui: NativePlayerUiState, controller: FaserfPlaybackController) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Output Target", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(PlaybackOutputMode.entries) { m -> ActionChip(m.label, selected = ui.outputMode == m) { controller.setOutputMode(m) } }
            items(ui.castDevices, key = { it.id }) { d -> ActionChip("Cast: ${d.name}") { controller.castToDevice(d.id) } }
        }
        Text("DJ Transition Style", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(TransitionStyle.entries) { st -> ActionChip(st.name, selected = ui.transitionStyle == st) { controller.setTransitionStyle(st) } }
        }
        Text("10-Band EQ Preset", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(FaserfPlaybackController.EQ_PRESETS, key = { it.name }) { p -> ActionChip(p.name, selected = ui.eqPreset.name == p.name) { controller.setEqPreset(p) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { spd ->
                ActionChip("${spd}x", selected = ui.playbackSpeed == spd) { controller.setSpeedAndPitch(spd, ui.playbackPitch) }
            }
            ActionChip(if (ui.skipSilence) "Skip Silence: ON" else "Skip Silence: OFF", selected = ui.skipSilence) {
                controller.setSkipSilence(!ui.skipSilence)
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
            items(ui.togetherRooms, key = { it.id }) { room ->
                ActionChip("${room.name} (${room.members})") { controller.joinTogetherRoom(room.id) }
            }
        }
    }
}
