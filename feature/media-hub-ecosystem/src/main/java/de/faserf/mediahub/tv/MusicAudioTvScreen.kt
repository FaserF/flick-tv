// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfPillActionOrb
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.stage.FaserfMediaVisualLook
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaLookMode
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.refreshCastDevices
import de.faserf.mediahub.controller.refreshExtensions
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.mediahub.controller.startTunedRadio
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.ui.MusicArtistDetail
import de.faserf.mediahub.ui.MusicArtistDetailView
import de.faserf.mediahub.ui.MusicCollectionDetail
import de.faserf.mediahub.ui.MusicCollectionDetailView
import kotlinx.coroutines.launch
import java.util.Calendar

private enum class MusicTvHubTab(val id: String, val label: String) {
    HOME("home", "Home"),
    SAMPLES("samples", "Samples"),
    LIBRARY("library", "Library"),
    RADIO("radio", "Radio & Pods"),
    STUDIO("studio", "Studio"),
    SEARCH("search", "Search"),
}

/**
 * Unified 10-ft `Music` TV Virtual App built on `FaserfMediaShell` vNext:
 * - Single floating liquid-glass pill bar (`Home`, `Library`, `Radio`, `Studio` + detached `Search` orb)
 * - Compact Source selector pill & `Immersive` / `Classic Dark` look toggle (zero stacked headers)
 * - Floating mini-player pill opening `TvNowPlayingScreen` (waveform + karaoke lyrics + OLED blackout)
 * - Full Album / Playlist / Artist detail navigation stack
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
    configStore: EcosystemConfigStore? = null,
    @Suppress("UNUSED_PARAMETER")
    onOpenSpotify: (String) -> Unit = {},
    initialAiMood: String = "",
    onAiMoodConsumed: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    topContentInset: Dp = 0.dp,
) {
    val ui by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val cfg = configStore?.current ?: remember { FaserfRuntimeConfig() }

    var activeTab by remember { mutableStateOf(MusicTvHubTab.HOME) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    var showCastPicker by remember { mutableStateOf(false) }
    var activeCollection by remember { mutableStateOf<MusicCollectionDetail?>(null) }
    var activeArtist by remember { mutableStateOf<MusicArtistDetail?>(null) }
    val entryFocus = remember { FocusRequester() }

    var discovery by remember { mutableStateOf<SmartMusicDiscovery?>(null) }
    var aiPlaylistShelf by remember { mutableStateOf<MusicRecShelf?>(null) }
    var focusedRec by remember { mutableStateOf<MusicRecItem?>(null) }
    var activeMood by remember {
        mutableStateOf(SmartMusicRecommendationEngine.moodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)))
    }
    var isGeneratingMood by remember { mutableStateOf(false) }
    var heroStatus by remember { mutableStateOf("") }

    val visualLook = if (ui.amoledBlack) {
        FaserfMediaVisualLook.CLASSIC_DARK
    } else {
        FaserfMediaVisualLook.IMMERSIVE
    }

    fun triggerMoodMix(mood: String) {
        val clean = mood.trim().ifBlank { activeMood }
        activeMood = clean
        isGeneratingMood = true
        heroStatus = "Mixing $clean…"
        scope.launch {
            val shelf = SmartMusicRecommendationEngine.generateAiPlaylist(cfg, clean)
            aiPlaylistShelf = shelf
            shelf.items.firstOrNull()?.let { focusedRec = it }
            heroStatus = "${shelf.items.size} tracks ready"
            isGeneratingMood = false
        }
    }

    fun searchNativeItem(item: MusicRecItem) {
        val query = item.spotifyQuery.ifBlank { "${item.artist} ${item.title}" }.trim()
        controller.searchCatalog(query, ui.activeProviderFilter)
        activeTab = MusicTvHubTab.SEARCH
        heroStatus = "Searching: ${item.title}"
    }

    fun playRecItem(item: MusicRecItem) {
        if (item.streamUrl.isNotBlank()) {
            val track = PlaybackTrack(
                id = item.id,
                uri = item.streamUrl,
                title = item.title,
                artist = item.artist,
                album = item.album,
                artworkUrl = item.artworkUrl,
                durationMs = 0L,
                source = item.source,
            )
            controller.playTrack(track, listOf(track))
            showFullNowPlaying = true
        } else {
            searchNativeItem(item)
        }
    }

    LaunchedEffect(Unit) {
        launch {
            val rec = SmartMusicRecommendationEngine.fetchRecommendations(cfg, mood = initialAiMood)
            discovery = rec
            if (focusedRec == null) {
                focusedRec = rec.hero ?: rec.shelves.firstOrNull()?.items?.firstOrNull()
            }
        }
        controller.connect()
        controller.refreshHomeAndLibrary()
        controller.refreshCastDevices()
    }
    LaunchedEffect(initialAiMood) {
        if (initialAiMood.isNotBlank()) {
            activeTab = MusicTvHubTab.HOME
            triggerMoodMix(initialAiMood)
            onAiMoodConsumed()
        }
    }
    LaunchedEffect(activeTab) {
        when (activeTab) {
            MusicTvHubTab.RADIO -> if (ui.radioStations.isEmpty()) controller.refreshRadioTop()
            MusicTvHubTab.LIBRARY -> {
                controller.refreshLocalAudio()
                controller.refreshServerMusic()
            }
            MusicTvHubTab.STUDIO -> {
                controller.refreshExtensions()
                controller.refreshTogetherRooms()
                controller.refreshCastDevices()
            }
            else -> Unit
        }
    }
    LaunchedEffect(onBindFocusAction, showFullNowPlaying) {
        if (!showFullNowPlaying) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    if (showFullNowPlaying) {
        val ctx = LocalContext.current
        TvNowPlayingScreen(
            controller = controller,
            onBack = { showFullNowPlaying = false },
            onToggleAudioOnly = {
                ctx.sendBroadcast(android.content.Intent("de.faserf.launcher.ACTION_TCL_AUDIO_ONLY").setPackage(ctx.packageName))
            },
        )
        return
    }
    activeArtist?.let { artist ->
        MusicArtistDetailView(
            artist = artist,
            activeTrackId = ui.track?.id,
            onPlayTrack = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
            onStartRadio = {
                controller.startTunedRadio(listOf(artist.name))
                activeArtist = null
                showFullNowPlaying = true
            },
            onOpenAlbum = { album ->
                activeArtist = null
                activeCollection = album
            },
            onOpenSimilarArtist = { name ->
                controller.searchCatalog(name, ui.activeProviderFilter)
                activeArtist = null
                activeTab = MusicTvHubTab.SEARCH
            },
            onBack = { activeArtist = null },
            isTv = true,
        )
        return
    }
    activeCollection?.let { col ->
        MusicCollectionDetailView(
            collection = col,
            activeTrackId = ui.track?.id,
            onPlayTrack = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
            onPlayNext = controller::playNext,
            onBack = { activeCollection = null },
        )
        return
    }

    BackHandler {
        when {
            showCastPicker -> showCastPicker = false
            activeTab != MusicTvHubTab.HOME -> activeTab = MusicTvHubTab.HOME
            else -> onBackHome()
        }
    }

    val musicAccent = M3ExpressiveTokens.AccentPositive
    val sources = remember {
        MusicProviderFilter.entries.map { f ->
            MediaSourceOption(
                id = f.name,
                label = f.shortLabel,
                accentColor = when (f) {
                    MusicProviderFilter.SPOTIFY -> Color(0xFF22C55E)
                    MusicProviderFilter.YOUTUBE_MUSIC -> Color(0xFFEF4444)
                    MusicProviderFilter.SOUNDCLOUD -> Color(0xFFF97316)
                    MusicProviderFilter.JELLYFIN_EMBY -> Color(0xFFA855F7)
                    else -> musicAccent
                },
            )
        }
    }
    val pillTabs = listOf(
        FaserfVirtualTab(MusicTvHubTab.HOME.id, MusicTvHubTab.HOME.label, Icons.Rounded.Explore),
        FaserfVirtualTab(MusicTvHubTab.SAMPLES.id, MusicTvHubTab.SAMPLES.label, Icons.Rounded.PlayArrow),
        FaserfVirtualTab(MusicTvHubTab.LIBRARY.id, MusicTvHubTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicTvHubTab.RADIO.id, MusicTvHubTab.RADIO.label, Icons.Rounded.Radio),
        FaserfVirtualTab(MusicTvHubTab.STUDIO.id, MusicTvHubTab.STUDIO.label, Icons.Rounded.Equalizer),
    )

    val ctx = LocalContext.current
    val backdropUrl = focusedRec?.artworkUrl ?: ui.track?.artworkUrl
    FaserfGlassAmbientStage(
        backdropContent = if (!backdropUrl.isNullOrBlank()) {
            {
                AsyncImage(
                    model = remember(backdropUrl, ctx) {
                        ImageRequest.Builder(ctx).data(backdropUrl).size(1280, 720).allowHardware(true).build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else null,
        accentPrimary = ui.palette.vibrant,
        look = visualLook,
    ) {
        FaserfMediaShell(
            title = stringResource(R.string.media_music_audio),
            accentColor = musicAccent,
            isTv = true,
            onBack = onBackHome,
            tabs = pillTabs,
            selectedTabId = activeTab.id,
            onSelectTab = { id ->
                activeTab = MusicTvHubTab.entries.firstOrNull { it.id == id } ?: MusicTvHubTab.HOME
            },
            sources = sources,
            selectedSourceId = ui.activeProviderFilter.name,
            onSelectSource = { id ->
                val filter = MusicProviderFilter.entries.firstOrNull { it.name == id } ?: MusicProviderFilter.ALL
                controller.setProviderFilter(filter)
            },
            sourceSheetTitle = "Music Source",
            trailingActionOrb = FaserfPillActionOrb(
                icon = Icons.Rounded.Search,
                contentDescription = "Search music",
                selected = activeTab == MusicTvHubTab.SEARCH,
                onClick = { activeTab = MusicTvHubTab.SEARCH },
            ),
            actions = {
                ActionChip(
                    label = if (visualLook == FaserfMediaVisualLook.IMMERSIVE) "Immersive" else "Dark",
                    selected = visualLook == FaserfMediaVisualLook.IMMERSIVE,
                ) {
                    controller.setAmoledBlack(!ui.amoledBlack)
                }
                IconButton(
                    onClick = { showCastPicker = true },
                    modifier = Modifier.size(44.dp).faserfFocus(CircleShape, accent = musicAccent),
                ) {
                    Icon(Icons.Rounded.Cast, "Cast Queue", tint = Color.White)
                }
            },
            miniPlayerSlot = if (ui.track != null) {
                {
                    TvFloatingMiniPlayerPill(
                        track = ui.track,
                        isPlaying = ui.isPlaying,
                        onOpen = { showFullNowPlaying = true },
                        onTogglePlay = controller::togglePlayPause,
                    )
                }
            } else null,
        ) {
            Box(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp)) {
                when (activeTab) {
                    MusicTvHubTab.HOME, MusicTvHubTab.LIBRARY -> ShelvesAndLibrarySection(
                        ui = ui,
                        isLibrary = activeTab == MusicTvHubTab.LIBRARY,
                        onRetry = controller::refreshHomeAndLibrary,
                        onOpenQrLogin = onOpenQrLogin,
                        onPlay = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
                        discovery = discovery,
                        aiPlaylistShelf = aiPlaylistShelf,
                        activeMood = activeMood,
                        isGeneratingMood = isGeneratingMood,
                        onSelectMood = ::triggerMoodMix,
                        onRecFocused = { focusedRec = it },
                        onPlayRec = ::playRecItem,
                        heroContent = {
                            MusicHeroSpotlight(
                                item = focusedRec ?: discovery?.hero,
                                activeMood = activeMood,
                                sourceLabel = discovery?.source.orEmpty(),
                                statusNote = heroStatus,
                                isGenerating = isGeneratingMood,
                                onPlayMix = ::playRecItem,
                                onSearchNative = ::searchNativeItem,
                                onGenerateMoodMix = { triggerMoodMix(activeMood) },
                            )
                        },
                    )
                    MusicTvHubTab.SAMPLES -> de.faserf.mediahub.phone.MusicSamplesTabView(controller = controller)
                    MusicTvHubTab.RADIO -> de.faserf.mediahub.phone.MusicRadioAndPodcastsTabView(controller = controller)
                    MusicTvHubTab.SEARCH -> SearchSection(ui, controller) { t, q ->
                        controller.playTrack(t, q)
                        showFullNowPlaying = true
                    }
                    MusicTvHubTab.STUDIO -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 110.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        item { AudioLabSection(ui, controller, configStore) }
                        item { TogetherSection(ui, controller) }
                        item {
                            if (configStore != null) {
                                de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                            } else {
                                ExtensionsSection(ui, controller, onOpenAdminWeb)
                            }
                        }
                    }
                }
            }
        }

        if (showCastPicker) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.60f))
                    .padding(horizontal = 160.dp, vertical = 96.dp),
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
private fun TvFloatingMiniPlayerPill(
    track: PlaybackTrack?,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
) {
    if (track == null) return
    val ctx = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.78f))
            .faserfFocus(RoundedCornerShape(999.dp), accent = M3ExpressiveTokens.AccentPrimary)
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = remember(track.artworkUrl, ctx) {
                ImageRequest.Builder(ctx).data(track.artworkUrl).size(96, 96).build()
            },
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(38.dp).clip(CircleShape).background(M3ExpressiveTokens.SurfaceContainerHigh),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onTogglePlay, modifier = Modifier.size(38.dp)) {
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play or pause", tint = Color.White)
        }
    }
}
