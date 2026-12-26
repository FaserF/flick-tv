// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.platform.LocalConfiguration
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
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.stage.FaserfMediaVisualLook
import de.faserf.mediahub.controller.MediaLookMode
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.shell.VirtualSkeletonStyle
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.cast.MusicCastBar
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.registerAudioDeviceAutoSwitch
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.mediahub.ui.MusicArtistDetail
import de.faserf.mediahub.ui.MusicArtistDetailView
import kotlinx.coroutines.launch

private enum class MusicPhoneTab(val id: String, val label: String) {
    HOME("home", "Home"),
    SAMPLES("samples", "Samples"),
    LIBRARY("library", "Library"),
    RADIO("radio", "Radio & Pods"),
    STUDIO("studio", "Studio"),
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
    isTv: Boolean = false,
    onOpenNowPlaying: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onConfigureSection: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    androidx.compose.runtime.DisposableEffect(ctx, controller) {
        val cb = controller.registerAudioDeviceAutoSwitch(ctx)
        onDispose {
            if (cb != null) {
                (ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager)
                    ?.unregisterAudioDeviceCallback(cb)
            }
        }
    }
    var activeTab by remember { mutableStateOf(MusicPhoneTab.HOME) }
    var searchQuery by remember { mutableStateOf("") }
    var showCastPicker by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showPluginsSheet by remember { mutableStateOf(false) }
    var expandedPlayer by remember { mutableStateOf(false) }
    var activeCollection by remember { mutableStateOf<de.faserf.mediahub.ui.MusicCollectionDetail?>(null) }
    var activeArtist by remember { mutableStateOf<MusicArtistDetail?>(null) }
    var activeMood by remember { mutableStateOf("") }
    var moodTracks by remember { mutableStateOf<List<PlaybackTrack>>(emptyList()) }

    LaunchedEffect(Unit) {
        controller.connect()
        controller.refreshHomeAndLibrary()
        controller.refreshServerMusic()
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
    activeArtist?.let { artist ->
        MusicArtistDetailView(
            artist = artist,
            activeTrackId = ui.track?.id,
            onPlayTrack = { t, list -> controller.playTrack(t, list) },
            onStartRadio = {
                controller.searchCatalog(artist.name, ui.activeProviderFilter)
                activeArtist = null
                activeTab = MusicPhoneTab.SEARCH
            },
            onOpenAlbum = { album ->
                activeArtist = null
                activeCollection = album
            },
            onOpenSimilarArtist = { name ->
                controller.searchCatalog(name, ui.activeProviderFilter)
                activeArtist = null
                activeTab = MusicPhoneTab.SEARCH
            },
            onBack = { activeArtist = null },
            isTv = isTv,
        )
        return
    }
    activeCollection?.let { col ->
        de.faserf.mediahub.ui.MusicCollectionDetailView(
            collection = col,
            activeTrackId = ui.track?.id,
            onPlayTrack = { t, list -> controller.playTrack(t, list) },
            onPlayNext = controller::playNext,
            onBack = { activeCollection = null },
        )
        return
    }

    BackHandler {
        when {
            showCastPicker -> showCastPicker = false
            showQueueSheet -> showQueueSheet = false
            showPluginsSheet -> showPluginsSheet = false
            activeTab != MusicPhoneTab.HOME -> activeTab = MusicPhoneTab.HOME
            onBack != null -> onBack()
        }
    }

    val musicAccent = MaterialTheme.colorScheme.secondary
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
        FaserfVirtualTab(MusicPhoneTab.HOME.id, MusicPhoneTab.HOME.label, Icons.Rounded.Explore),
        FaserfVirtualTab(MusicPhoneTab.SAMPLES.id, MusicPhoneTab.SAMPLES.label, Icons.Rounded.MusicNote),
        FaserfVirtualTab(MusicPhoneTab.LIBRARY.id, MusicPhoneTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicPhoneTab.RADIO.id, MusicPhoneTab.RADIO.label, Icons.Rounded.Radio),
        FaserfVirtualTab(MusicPhoneTab.STUDIO.id, MusicPhoneTab.STUDIO.label, Icons.Rounded.AutoAwesome),
    )

    val visualLook = if (ui.amoledBlack) {
        FaserfMediaVisualLook.CLASSIC_DARK
    } else {
        FaserfMediaVisualLook.IMMERSIVE
    }
    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = ui.palette.vibrant,
        look = visualLook,
    ) {
        FaserfMediaShell(
            title = stringResource(R.string.media_music_title),
            accentColor = musicAccent,
            isTv = isTv,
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
                activeTab = MusicPhoneTab.entries.firstOrNull { it.id == id } ?: MusicPhoneTab.HOME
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
            trailingActionOrb = de.faserf.designsystem.shell.FaserfPillActionOrb(
                icon = Icons.Rounded.Search,
                contentDescription = "Search music",
                selected = activeTab == MusicPhoneTab.SEARCH,
                onClick = { showQueueSheet = false; showPluginsSheet = false; activeTab = MusicPhoneTab.SEARCH },
            ),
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
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                    text = { Text(if (ui.amoledBlack) "Look: Classic Dark" else "Look: Immersive") },
                    onClick = { dismiss(); controller.setAmoledBlack(!ui.amoledBlack) },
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
            val musicAvail = configStore?.let { de.faserf.common.FeatureAvailabilityResolver.forFeature(it.current, "music") }
            if (musicAvail != null && !musicAvail.available) {
                val activeLocale = LocalConfiguration.current.locales.get(0) ?: java.util.Locale.US
                val isDe = remember(activeLocale) { activeLocale.language.equals("de", ignoreCase = true) }
                androidx.compose.material3.Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.20f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { onConfigureSection?.invoke(musicAvail.settingsSectionId) ?: onOpenSettings?.invoke() },
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(musicAvail.localizedHint(isDe), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(if (isDe) "Konfigurieren" else "Configure", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                when {
                    showPluginsSheet && configStore != null -> de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                    showQueueSheet -> QueueList(ui.queue, ui.track?.id, controller, onDone = { showQueueSheet = false })
                    else -> androidx.compose.animation.AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(190, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized)) +
                                androidx.compose.animation.slideInHorizontally(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()) { dir * (it / 18) })
                                .togetherWith(
                                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(130)) +
                                        androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(150)) { -dir * (it / 24) },
                                )
                        },
                        label = "music_tab_transition",
                    ) { tab ->
                    when (tab) {
                    MusicPhoneTab.HOME -> {
                        val combined = (moodTracks +
                            ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
                            ui.homeShelves.flatMap { it.items } +
                            ui.serverMusic.tracks +
                            ui.libraryTracks)
                            .filter { ui.activeProviderFilter.matchesTrack(it) }
                            .distinctBy { "${it.source}:${it.id}" }

                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (configStore != null && configStore.current.mediaHubConfigured && (combined.isNotEmpty() || !ui.catalogError.contains("401"))) {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(end = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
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
                                FaserfVirtualLoadingSkeleton(isTv = isTv, style = VirtualSkeletonStyle.LIST)
                            } else {
                                val authExpired = ui.catalogError.contains("401") ||
                                    ui.catalogError.contains("403") ||
                                    ui.catalogError.contains("token", ignoreCase = true) ||
                                    ui.catalogError.contains("auth", ignoreCase = true)
                                if (authExpired && combined.isNotEmpty()) {
                                    androidx.compose.material3.Surface(
                                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.20f),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().clickable { onOpenSettings?.invoke() },
                                    ) {
                                        Text(
                                            text = "Media Hub auth expired · Showing Jellyfin Music",
                                            color = MaterialTheme.colorScheme.tertiary,
                                            fontSize = 11.5.sp,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                                DiscoverList(
                                    tracks = combined,
                                    error = ui.catalogError,
                                    accentColor = musicAccent,
                                    onPlay = { t, list -> controller.playTrack(t, list) },
                                    onPlayNext = controller::playNext,
                                    onAddToQueue = controller::addToQueue,
                                    onRetry = {
                                        controller.refreshHomeAndLibrary()
                                        controller.refreshServerMusic()
                                    },
                                    onOpenSettings = onOpenSettings,
                                )
                            }
                        }
                    }
                    MusicPhoneTab.SAMPLES -> MusicSamplesTabView(controller = controller)
                    MusicPhoneTab.LIBRARY -> PhoneLibraryTab(
                        controller = controller,
                        onOpenCollection = { col -> activeCollection = col },
                    )
                    MusicPhoneTab.RADIO -> MusicRadioAndPodcastsTabView(controller = controller)
                    MusicPhoneTab.STUDIO -> MusicStudioAndReplayTabView(controller = controller)
                    MusicPhoneTab.SEARCH -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            }
        }

        if (showCastPicker) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.60f)).padding(20.dp),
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
