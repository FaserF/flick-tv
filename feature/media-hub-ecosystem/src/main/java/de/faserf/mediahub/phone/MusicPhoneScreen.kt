package de.faserf.mediahub.phone

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.designsystem.glass.FaserfGlassTier
import kotlinx.coroutines.launch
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class MusicPhoneTab(val label: String) {
    DISCOVER("Discover"), SEARCH("Search"), LIBRARY("Library"), RADIO("Radio"), SERVER("JF & Emby"), PLUGINS("Plugins"), QUEUE("Queue"),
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
    configStore: EcosystemConfigStore? = null,
    onOpenNowPlaying: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(MusicPhoneTab.DISCOVER) }
    var searchQuery by remember { mutableStateOf("") }
    var showCastPicker by remember { mutableStateOf(false) }
    var expandedPlayer by remember { mutableStateOf(false) }
    var activeMood by remember { mutableStateOf("") }
    var moodTracks by remember { mutableStateOf<List<PlaybackTrack>>(emptyList()) }

    LaunchedEffect(Unit) {
        controller.connect()
        controller.refreshHomeAndLibrary()
    }

    if (expandedPlayer) {
        ImmersivePlayerOverlay(
            controller = controller,
            tier = tier,
            onCollapse = { expandedPlayer = false },
            onCastClick = { expandedPlayer = false; showCastPicker = true },
        )
        return
    }

    BackHandler {
        when {
            showCastPicker -> showCastPicker = false
            activeTab != MusicPhoneTab.DISCOVER -> activeTab = MusicPhoneTab.DISCOVER
            onBack != null -> onBack()
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF060913))) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.media_music_title),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${ui.activeProviderFilter.shortLabel} · ${ui.musicBitratePreset.label}",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (ui.track != null) {
                    Text(
                        text = "Playing",
                        color = M3ExpressiveTokens.SurfaceBase,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(M3ExpressiveTokens.AccentPrimary)
                            .clickable { if (onOpenNowPlaying != null) onOpenNowPlaying() else expandedPlayer = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                IconButton(onClick = { controller.toggleShuffle() }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Shuffle, "Shuffle", tint = if (ui.shuffle) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { controller.cycleRepeatMode() }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        if (ui.repeatMode == "one") Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat",
                        tint = if (ui.repeatMode != "off") M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceSubtle,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (ui.track != null) {
                    val liked = ui.track?.id?.let { it in ui.likedTrackIds } == true
                    IconButton(onClick = { controller.toggleLikeTrack() }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            if (liked) "Unlike" else "Like",
                            tint = if (liked) M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.OnSurfaceSubtle,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(onClick = { showCastPicker = true }) {
                    Icon(Icons.Default.Cast, "Cast queue", tint = M3ExpressiveTokens.AccentPrimary)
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
                            selectedContainerColor = M3ExpressiveTokens.AccentPositive,
                            selectedLabelColor = M3ExpressiveTokens.SurfaceBase,
                            containerColor = FaserfDarkColors.Surface2,
                            labelColor = FaserfDarkColors.Text,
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

            if (configStore != null && activeTab == MusicPhoneTab.DISCOVER) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Focus", "Chill", "Workout", "Synth", "Energy"), key = { it }) { mood ->
                        FilterChip(
                            selected = activeMood == mood,
                            onClick = {
                                activeMood = mood
                                scope.launch {
                                    val shelf = SmartMusicRecommendationEngine.generateAiPlaylist(configStore.current, mood)
                                    moodTracks = shelf.items.map {
                                        PlaybackTrack(
                                            id = it.id,
                                            uri = it.streamUrl,
                                            title = it.title,
                                            artist = it.artist,
                                            album = it.album,
                                            artworkUrl = it.artworkUrl,
                                            durationMs = 0L,
                                            source = it.source,
                                        )
                                    }.filter { it.uri.isNotBlank() }
                                }
                            },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(14.dp)) },
                            label = { Text(mood, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    MusicPhoneTab.DISCOVER -> DiscoverList(
                        tracks = (moodTracks +
                            ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
                            ui.homeShelves.flatMap { it.items } +
                            ui.libraryTracks)
                            .filter { ui.activeProviderFilter.matchesTrack(it) }
                            .distinctBy { "${it.source}:${it.id}" },
                        error = ui.catalogError,
                        onPlay = { t, list -> controller.playTrack(t, list) },
                        onPlayNext = controller::playNext,
                        onAddToQueue = controller::addToQueue,
                        onRetry = { controller.refreshHomeAndLibrary() },
                        onOpenSettings = onOpenSettings,
                    )
                    MusicPhoneTab.SEARCH -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(FaserfDarkColors.Surface2).padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.Search, null, tint = M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(18.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                                cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Go",
                                color = M3ExpressiveTokens.AccentPrimary,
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
                    MusicPhoneTab.LIBRARY -> PhoneLibraryTab(controller = controller)
                    MusicPhoneTab.RADIO -> PhoneRadioTab(controller = controller)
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
                    MusicPhoneTab.PLUGINS -> if (configStore != null) {
                        de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                    } else {
                        Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_plugins_configure_hint), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                    }
                    MusicPhoneTab.QUEUE -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                        itemsIndexed(ui.queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (track.id == ui.track?.id) Color(0x3338BDF8) else FaserfDarkColors.Surface2)
                                    .clickable { controller.jumpToQueueIndex(idx) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1) // i18n-ignore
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
    onRetry: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    if (tracks.isEmpty()) {
        val needsSetup = error.contains("not configured", ignoreCase = true)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF111827))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (needsSetup) "Connect Media Hub" else "No tracks loaded yet",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (needsSetup) {
                    "Add your Media Hub server URL in Settings to browse Spotify, YouTube Music, SoundCloud and Jellyfin/Emby music here."
                } else {
                    error.ifBlank { "Pick a mood chip above or tap Retry to refresh your shelves." }
                },
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (needsSetup && onOpenSettings != null) {
                    Button(onClick = onOpenSettings) {
                        Text(stringResource(R.string.media_configure), maxLines = 1, softWrap = false)
                    }
                }
                if (onRetry != null) {
                    OutlinedButton(onClick = onRetry) {
                        Text(stringResource(R.string.media_retry), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(tracks, key = { "${it.source}:${it.id}" }) { track ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(FaserfDarkColors.Surface2)
                    .clickable { onPlay(track, tracks) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh), contentAlignment = Alignment.Center) {
                    if (track.artworkUrl.isNotBlank()) {
                        val artCtx = LocalContext.current
                        AsyncImage(
                            model = remember(track.artworkUrl, artCtx) { ImageRequest.Builder(artCtx).data(track.artworkUrl).size(132, 132).build() },
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Default.MusicNote, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) // i18n-ignore
                }
                IconButton(onClick = { onPlayNext(track) }) {
                    Icon(Icons.Default.QueuePlayNext, "Play next", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onAddToQueue(track) }) {
                    Icon(Icons.Default.PlaylistAdd, "Add to queue", tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
