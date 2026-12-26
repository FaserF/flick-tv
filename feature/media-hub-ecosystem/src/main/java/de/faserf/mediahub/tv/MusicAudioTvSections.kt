package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal val AI_MUSIC_MOODS: List<String> = listOf("Focus", "Chill", "Workout", "Synthwave", "Party")

@Composable
internal fun TrackCard(track: PlaybackTrack, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.47f), contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.87f), focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, FaserfTvTokens.FocusFill), shape = RoundedCornerShape(16.dp)),
        ),
        modifier = Modifier.width(204.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(10.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh)) {
                if (track.artworkUrl.isNotBlank()) {
                    val ctx = LocalContext.current
                    AsyncImage(
                        model = remember(track.artworkUrl, ctx) { ImageRequest.Builder(ctx).data(track.artworkUrl).size(408, 232).build() },
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (track.source.isNotBlank()) {
                    Text(
                        providerBadgeLabel(track.source),
                        color = M3ExpressiveTokens.SurfaceBase,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(M3ExpressiveTokens.AccentPrimary, RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist.ifBlank { "Media Hub" }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun MusicRecCard(item: MusicRecItem, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    val (sourceLabel, accent) = resolveMusicSourceBadge(item.source, "")
    val shortBadge = when {
        item.source.contains("spotify", ignoreCase = true) -> "SPOTIFY"
        item.source.contains("youtube", ignoreCase = true) || item.source.contains("ytm", ignoreCase = true) -> "YT MUSIC"
        item.source.contains("soundcloud", ignoreCase = true) -> "SC"
        item.source.contains("jellyfin", ignoreCase = true) -> "JELLYFIN"
        item.source.contains("emby", ignoreCase = true) -> "EMBY"
        item.source.contains("radio", ignoreCase = true) -> "RADIO"
        item.source.contains("omniroute", ignoreCase = true) || item.source.equals("ai", ignoreCase = true) -> "AI DJ"
        item.mood.isNotBlank() -> item.mood.uppercase()
        else -> sourceLabel
    }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.53f), contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.87f), focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.13f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.width(164.dp).height(212.dp).onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), M3ExpressiveTokens.SurfaceContainerHigh))),
                contentAlignment = Alignment.Center,
            ) {
                if (item.artworkUrl.isNotBlank()) {
                    val ctx = LocalContext.current
                    AsyncImage(
                        model = remember(item.artworkUrl, ctx) { ImageRequest.Builder(ctx).data(item.artworkUrl).size(328, 216).build() },
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = accent, modifier = Modifier.size(34.dp))
                }
                Text(
                    shortBadge, color = M3ExpressiveTokens.SurfaceBase, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(accent, RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(item.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.reason.isNotBlank()) {
                Text(item.reason, color = FaserfDarkColors.Info, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            containerColor = if (selected) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.40f),
            contentColor = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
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
                    containerColor = if (selected) M3ExpressiveTokens.AccentTertiary else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.40f),
                    contentColor = if (selected) M3ExpressiveTokens.SurfaceBase else FaserfDarkColors.Text,
                    focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, if (selected) M3ExpressiveTokens.AccentTertiary else M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp)),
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
    val tint = if (isAuthError) M3ExpressiveTokens.AccentWarning else M3ExpressiveTokens.AccentDanger
    val bg = if (isAuthError) M3ExpressiveTokens.AccentWarning.copy(alpha = 0.15f) else M3ExpressiveTokens.AccentDanger.copy(alpha = 0.15f)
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
                badge.uppercase(), color = FaserfDarkColors.Info, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f), RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Text("$count", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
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
        val filteredLibrary = ui.libraryTracks.filter { ui.activeProviderFilter.matchesTrack(it) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.catalogError.isNotBlank()) PairMediaHubBanner(ui.catalogError, onOpenQrLogin, onRetry)
            Text("Library · ${ui.activeProviderFilter.label}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (filteredLibrary.isEmpty()) {
                if (ui.isLoadingCatalog) {
                    de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 0.dp, count = 5, cardWidth = 176.dp, aspectRatio = 1f)
                } else {
                    Text("No tracks loaded for ${ui.activeProviderFilter.label} yet.", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(filteredLibrary, key = { it.id }) { t -> TrackCard(t) { onPlay(t, filteredLibrary) } }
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
        val filteredProviderShelves = ui.providerShelves.mapNotNull { shelf ->
            val items = shelf.items.map { it.toPlaybackTrack() }.filter { ui.activeProviderFilter.matchesTrack(it) }
            if (items.isEmpty()) null else shelf.id to (shelf.title to items)
        }
        items(filteredProviderShelves, key = { "multi_${it.first}" }) { (_, titleAndItems) ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(titleAndItems.first, ui.activeProviderFilter.shortLabel, titleAndItems.second.size)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(titleAndItems.second, key = { "${it.source}_${it.id}" }) { t -> TrackCard(t) { onPlay(t, titleAndItems.second) } }
                }
            }
        }
        val filteredHomeShelves = ui.homeShelves.mapNotNull { shelf ->
            val items = shelf.items.filter { ui.activeProviderFilter.matchesTrack(it) }
            if (items.isEmpty()) null else shelf.copy(items = items)
        }
        items(filteredHomeShelves, key = { "hub_${it.id}" }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(shelf.title, "Media Hub", shelf.items.size)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(shelf.items, key = { "${shelf.id}_${it.id}" }) { t -> TrackCard(t) { onPlay(t, shelf.items) } }
                }
            }
        }
        if (recShelves.isEmpty() && aiPlaylistShelf == null && filteredHomeShelves.isEmpty() && filteredProviderShelves.isEmpty()) {
            item(key = "empty_state") {
                if (ui.isLoadingCatalog) {
                    de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 180.dp, count = 5, cardWidth = 190.dp, aspectRatio = 1f)
                } else {
                    Text(stringResource(R.string.media_no_music_shelves), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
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
            Box(Modifier.width(340.dp).clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.60f)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary), modifier = Modifier.fillMaxWidth(),
                )
            }
            ActionChip("Search") { controller.searchCatalog(query, ui.activeProviderFilter) }
            ActionChip("Lo-Fi") { query = "lofi"; controller.searchCatalog(query, ui.activeProviderFilter) }
            ActionChip("Synthwave") { query = "synthwave"; controller.searchCatalog(query, ui.activeProviderFilter) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(ui.searchResults, key = { it.id }) { t -> TrackCard(t) { onPlay(t, ui.searchResults) } }
        }
    }
}

@Composable
internal fun RadioTvSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Live Radio (HTTPS • ${radioTracks.size})", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (radioTracks.isEmpty()) {
            ActionChip("Load Stations") { controller.refreshRadioTop() }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(radioTracks, key = { it.id }) { t -> TrackCard(t) { onPlay(t, radioTracks) } }
            }
        }
    }
}

@Composable
internal fun LocalTvSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Local Audio (${localTracks.size})", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (localTracks.isEmpty()) {
            ActionChip("Scan Local Audio") { controller.refreshLocalAudio() }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(localTracks, key = { it.id }) { t -> TrackCard(t) { onPlay(t, localTracks) } }
            }
        }
    }
}
