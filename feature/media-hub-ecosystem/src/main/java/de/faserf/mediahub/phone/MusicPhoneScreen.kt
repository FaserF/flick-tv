// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.shell.FaserfVirtualLoadingSkeleton
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaArtworkPlaceholder
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.shell.VirtualSkeletonStyle
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.cast.MusicCastBar
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.toPlaybackTrack
import kotlinx.coroutines.launch

private enum class MusicPhoneTab(val id: String, val label: String) {
    DISCOVER("discover", "Discover"),
    LIBRARY("library", "Library"),
    RADIO("radio", "Radio"),
    SEARCH("search", "Search"),
}

/**
 * Specialized `Music` Virtual App built on the shared [FaserfMediaShell] foundation.
 * - Clean 4-tab bottom NavigationBar (zero 3-row neon chip walls)
 * - Single compact top-bar Source Selector chip opening a Material 3 sheet
 * - Real media / clean setup CTA (no fake unplayable pop tracks)
 * - Deterministic duo-tone artwork placeholders (no empty grey squares)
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
    var showQueueSheet by remember { mutableStateOf(false) }
    var showPluginsSheet by remember { mutableStateOf(false) }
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
            showQueueSheet -> showQueueSheet = false
            showPluginsSheet -> showPluginsSheet = false
            activeTab != MusicPhoneTab.DISCOVER -> activeTab = MusicPhoneTab.DISCOVER
            onBack != null -> onBack()
        }
    }

    val musicAccent = Color(0xFF10B981)
    val sources = remember {
        MusicProviderFilter.entries.map { f ->
            MediaSourceOption(
                id = f.name,
                label = f.shortLabel,
                subtitle = "",
                accentColor = when (f) {
                    MusicProviderFilter.SPOTIFY -> Color(0xFF22C55E)
                    MusicProviderFilter.YOUTUBE_MUSIC -> Color(0xFFEF4444)
                    MusicProviderFilter.JELLYFIN_EMBY -> Color(0xFFA855F7)
                    else -> musicAccent
                },
            )
        }
    }
    val tabs = listOf(
        FaserfVirtualTab(MusicPhoneTab.DISCOVER.id, MusicPhoneTab.DISCOVER.label, Icons.Rounded.Explore),
        FaserfVirtualTab(MusicPhoneTab.LIBRARY.id, MusicPhoneTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicPhoneTab.RADIO.id, MusicPhoneTab.RADIO.label, Icons.Rounded.Radio),
        FaserfVirtualTab(MusicPhoneTab.SEARCH.id, MusicPhoneTab.SEARCH.label, Icons.Rounded.Search),
    )

    Box(modifier = modifier.fillMaxSize()) {
        FaserfMediaShell(
            title = stringResource(R.string.media_music_title),
            accentColor = musicAccent,
            isTv = false,
            onBack = {
                when {
                    showQueueSheet -> showQueueSheet = false
                    showPluginsSheet -> showPluginsSheet = false
                    else -> onBack?.invoke()
                }
            },
            tabs = tabs,
            selectedTabId = activeTab.id,
            onSelectTab = { id ->
                showQueueSheet = false
                showPluginsSheet = false
                activeTab = MusicPhoneTab.entries.firstOrNull { it.id == id } ?: MusicPhoneTab.DISCOVER
                if (id == MusicPhoneTab.LIBRARY.id) controller.refreshServerMusic()
            },
            sources = sources,
            selectedSourceId = ui.activeProviderFilter.name,
            onSelectSource = { name ->
                val filter = MusicProviderFilter.entries.firstOrNull { it.name == name } ?: MusicProviderFilter.ALL
                controller.setProviderFilter(filter)
                if (filter == MusicProviderFilter.JELLYFIN_EMBY) controller.refreshServerMusic()
            },
            sourceSheetTitle = "Music source",
            isSyncing = ui.isLoadingCatalog,
            actions = {
                IconButton(onClick = { showQueueSheet = !showQueueSheet; showPluginsSheet = false }) {
                    Icon(Icons.Rounded.QueueMusic, contentDescription = "Queue", tint = if (showQueueSheet) musicAccent else MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { showCastPicker = true }) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast queue", tint = MaterialTheme.colorScheme.onSurface)
                }
            },
            overflowMenuContent = { dismiss ->
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Rounded.Shuffle, null) },
                    text = { Text(if (ui.shuffle) "Shuffle: On" else "Shuffle: Off") },
                    onClick = { dismiss(); controller.toggleShuffle() },
                )
                DropdownMenuItem(
                    leadingIcon = { Icon(if (ui.repeatMode == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null) },
                    text = { Text("Repeat: ${ui.repeatMode}") },
                    onClick = { dismiss(); controller.cycleRepeatMode() },
                )
                if (configStore != null) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.Extension, null) },
                        text = { Text("Extensions & Plugins") },
                        onClick = { dismiss(); showPluginsSheet = true; showQueueSheet = false },
                    )
                }
                if (onOpenSettings != null) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                        text = { Text(stringResource(R.string.media_configure)) },
                        onClick = { dismiss(); onOpenSettings() },
                    )
                }
            },
            miniPlayerSlot = if (ui.track != null) {
                {
                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        ImmersiveMiniPlayer(
                            controller = controller,
                            tier = tier,
                            onExpand = { if (onOpenNowPlaying != null) onOpenNowPlaying() else expandedPlayer = true },
                        )
                    }
                }
            } else null,
        ) {
            MusicCastBar(bridge = controller.castBridge, onOpenPicker = { showCastPicker = true })
            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                when {
                    showPluginsSheet && configStore != null -> de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                    showQueueSheet -> QueueList(ui.queue, ui.track?.id, controller)
                    activeTab == MusicPhoneTab.DISCOVER -> {
                        val combined = (moodTracks +
                            ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
                            ui.homeShelves.flatMap { it.items } +
                            ui.serverMusic.tracks +
                            ui.libraryTracks)
                            .filter { ui.activeProviderFilter.matchesTrack(it) }
                            .distinctBy { "${it.source}:${it.id}" }

                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (configStore != null && configStore.current.mediaHubConfigured) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(listOf("Focus", "Chill", "Workout", "Synth", "Energy")) { mood ->
                                        FilterChip(
                                            selected = activeMood == mood,
                                            onClick = {
                                                activeMood = mood
                                                scope.launch {
                                                    val shelf = SmartMusicRecommendationEngine.generateAiPlaylist(configStore.current, mood)
                                                    moodTracks = shelf.items.map {
                                                        PlaybackTrack(it.id, it.streamUrl, it.title, it.artist, it.album, it.artworkUrl, 0L, it.source)
                                                    }.filter { it.uri.isNotBlank() }
                                                }
                                            },
                                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp)) },
                                            label = { Text(mood, maxLines = 1) },
                                            shape = RoundedCornerShape(999.dp),
                                        )
                                    }
                                }
                            }
                            if (ui.isLoadingCatalog && combined.isEmpty()) {
                                FaserfVirtualLoadingSkeleton(isTv = false, style = VirtualSkeletonStyle.LIST)
                            } else {
                                DiscoverList(
                                    tracks = combined,
                                    error = ui.catalogError,
                                    accentColor = musicAccent,
                                    onPlay = { t, list -> controller.playTrack(t, list) },
                                    onPlayNext = controller::playNext,
                                    onAddToQueue = controller::addToQueue,
                                    onRetry = { controller.refreshHomeAndLibrary() },
                                    onOpenSettings = onOpenSettings,
                                )
                            }
                        }
                    }
                    activeTab == MusicPhoneTab.LIBRARY -> PhoneLibraryTab(controller = controller)
                    activeTab == MusicPhoneTab.RADIO -> PhoneRadioTab(controller = controller)
                    activeTab == MusicPhoneTab.SEARCH -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FaserfGlassSearchBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            onSubmit = { controller.searchCatalog(searchQuery, ui.activeProviderFilter) },
                            placeholder = "Search tracks, artists, albums",
                        )
                        DiscoverList(
                            tracks = ui.searchResults,
                            error = ui.catalogError,
                            accentColor = musicAccent,
                            onPlay = { t, list -> controller.playTrack(t, list) },
                            onPlayNext = controller::playNext,
                            onAddToQueue = controller::addToQueue,
                        )
                    }
                }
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
private fun QueueList(queue: List<PlaybackTrack>, activeId: String?, controller: FaserfPlaybackController) {
    if (queue.isEmpty()) {
        FaserfServiceSetupCard(
            icon = Icons.Rounded.QueueMusic,
            title = "Queue is empty",
            body = "Tap any track to start playing or build your queue.",
            primaryActionLabel = "Done",
            onPrimaryAction = {},
        )
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        itemsIndexed(queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
            val isActive = track.id == activeId
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { controller.jumpToQueueIndex(idx) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1)
                }
                if (idx > 0) IconButton(onClick = { controller.reorderQueue(idx, idx - 1) }) {
                    Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
                if (idx < queue.lastIndex) IconButton(onClick = { controller.reorderQueue(idx, idx + 1) }) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { controller.removeFromQueue(idx) }) {
                    Icon(Icons.Rounded.DeleteOutline, "Remove", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun DiscoverList(
    tracks: List<PlaybackTrack>,
    error: String,
    accentColor: Color,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onAddToQueue: (PlaybackTrack) -> Unit,
    onRetry: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    if (tracks.isEmpty()) {
        val needsSetup = error.contains("not configured", ignoreCase = true) || error.isBlank()
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            FaserfServiceSetupCard(
                icon = Icons.Rounded.MusicNote,
                title = if (needsSetup) "Connect music sources" else "No tracks loaded yet",
                body = if (needsSetup) {
                    "Connect Media Hub or Jellyfin/Emby in Settings to stream Spotify, YouTube Music, SoundCloud and your library."
                } else {
                    error
                },
                primaryActionLabel = if (needsSetup && onOpenSettings != null) stringResource(R.string.media_configure) else stringResource(R.string.media_retry),
                onPrimaryAction = {
                    if (needsSetup && onOpenSettings != null) onOpenSettings() else onRetry?.invoke()
                },
                secondaryActionLabel = if (needsSetup && onOpenSettings != null && onRetry != null) stringResource(R.string.media_retry) else null,
                onSecondaryAction = if (needsSetup && onOpenSettings != null) onRetry else null,
                accentColor = accentColor,
            )
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(tracks, key = { "${it.source}:${it.id}" }) { track ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { onPlay(track, tracks) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(48.dp)) {
                    if (track.artworkUrl.isNotBlank()) {
                        val artCtx = LocalContext.current
                        AsyncImage(
                            model = remember(track.artworkUrl, artCtx) { ImageRequest.Builder(artCtx).data(track.artworkUrl).size(144, 144).build() },
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                        )
                    } else {
                        MediaArtworkPlaceholder(
                            seedKey = "${track.artist}:${track.title}",
                            glyph = Icons.Rounded.MusicNote,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onPlayNext(track) }) {
                    Icon(Icons.Rounded.QueuePlayNext, "Play next", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onAddToQueue(track) }) {
                    Icon(Icons.Rounded.PlaylistAdd, "Add to queue", tint = accentColor, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
