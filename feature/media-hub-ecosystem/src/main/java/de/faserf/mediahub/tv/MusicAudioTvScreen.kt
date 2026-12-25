package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Storage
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.mediacore.sync.PlaybackTrack
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme as M3MaterialTheme
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.mediahub.cast.MusicCastBar
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.refreshCastDevices
import de.faserf.mediahub.controller.refreshExtensions
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.mediahub.controller.searchCatalog
import kotlinx.coroutines.launch
import java.util.Calendar
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class MusicTvSection(val label: String, val icon: ImageVector) {
    Shelves("Shelves", Icons.Default.Home),
    Library("Library", Icons.Default.LibraryMusic),
    Radio("Radio", Icons.Default.Radio),
    Local("Local", Icons.Default.Folder),
    Server("Jellyfin & Emby", Icons.Default.Storage),
    Search("Search", Icons.Default.Search),
    AudioLab("Audio Lab", Icons.Default.Equalizer),
    Extensions("Extensions", Icons.Default.Extension),
    Together("Together", Icons.Default.Groups),
    NowPlaying("Now Playing", Icons.Default.PlayArrow),
}

/**
 * 100% Native Core-6 `Music` TV Virtual App unifying Spotify, YouTube Music, SoundCloud,
 * Radio (via Media Hub), Jellyfin & Emby Music, and centralized `cast-core` Music Queue casting.
 * Zero external Spotify or YouTube Music app launches occur.
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
    configStore: EcosystemConfigStore? = null,
    // Deprecated no-op kept for caller compatibility; external app launches are disabled.
    @Suppress("UNUSED_PARAMETER")
    onOpenSpotify: (String) -> Unit = {},
    initialAiMood: String = "",
    onAiMoodConsumed: () -> Unit = {},
    topContentInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val ui by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val cfg = configStore?.current ?: remember { FaserfRuntimeConfig() }

    var section by remember { mutableStateOf(MusicTvSection.Shelves) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    var showCastPicker by remember { mutableStateOf(false) }
    val entryFocus = remember { FocusRequester() }

    var discovery by remember { mutableStateOf<SmartMusicDiscovery?>(null) }
    var aiPlaylistShelf by remember { mutableStateOf<MusicRecShelf?>(null) }
    var focusedRec by remember { mutableStateOf<MusicRecItem?>(null) }
    var activeMood by remember {
        mutableStateOf(SmartMusicRecommendationEngine.moodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)))
    }
    var isGeneratingMood by remember { mutableStateOf(false) }
    var heroStatus by remember { mutableStateOf("") }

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
        section = MusicTvSection.Search
        heroStatus = "Searching Hub: ${item.title}"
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
            section = MusicTvSection.Shelves
            triggerMoodMix(initialAiMood)
            onAiMoodConsumed()
        }
    }
    LaunchedEffect(section) {
        when (section) {
            MusicTvSection.Radio -> if (ui.radioStations.isEmpty()) controller.refreshRadioTop()
            MusicTvSection.Local -> controller.refreshLocalAudio()
            MusicTvSection.Server -> controller.refreshServerMusic()
            MusicTvSection.Extensions -> controller.refreshExtensions()
            MusicTvSection.Together -> controller.refreshTogetherRooms()
            MusicTvSection.AudioLab -> controller.refreshCastDevices()
            else -> Unit
        }
    }
    LaunchedEffect(onBindFocusAction, showFullNowPlaying) {
        if (!showFullNowPlaying) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    if (showFullNowPlaying) {
        TvNowPlayingScreen(controller = controller, onBack = { showFullNowPlaying = false })
        return
    }

    BackHandler {
        when {
            showCastPicker -> showCastPicker = false
            section != MusicTvSection.Shelves -> section = MusicTvSection.Shelves
            else -> onBackHome()
        }
    }

    val musicAccent = Color(0xFF10B981)
    val sidebarTabs = remember {
        listOf(
            FaserfVirtualTab(MusicTvSection.Shelves.name, "For You", Icons.Default.Home),
            FaserfVirtualTab(MusicTvSection.Library.name, "Library", Icons.Default.LibraryMusic),
            FaserfVirtualTab(MusicTvSection.Radio.name, "Radio", Icons.Default.Radio),
            FaserfVirtualTab(MusicTvSection.Server.name, "Jellyfin", Icons.Default.Storage),
            FaserfVirtualTab(MusicTvSection.AudioLab.name, "Audio Lab", Icons.Default.Equalizer),
            FaserfVirtualTab(MusicTvSection.Search.name, "Search", Icons.Default.Search),
        )
    }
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

    Box(modifier = Modifier.fillMaxSize().padding(top = topContentInset)) {
        FaserfMediaShell(
            title = stringResource(R.string.media_music_title),
            accentColor = musicAccent,
            isTv = true,
            onBack = onBackHome,
            tabs = sidebarTabs,
            selectedTabId = when (section) {
                MusicTvSection.Local, MusicTvSection.Extensions, MusicTvSection.Together -> MusicTvSection.Shelves.name
                else -> section.name
            },
            onSelectTab = { id ->
                section = MusicTvSection.entries.firstOrNull { it.name == id } ?: MusicTvSection.Shelves
            },
            sources = sources,
            selectedSourceId = ui.activeProviderFilter.name,
            onSelectSource = { name ->
                val filter = MusicProviderFilter.entries.firstOrNull { it.name == name } ?: MusicProviderFilter.ALL
                controller.setProviderFilter(filter)
                if (filter == MusicProviderFilter.JELLYFIN_EMBY) section = MusicTvSection.Server
            },
            sourceSheetTitle = "Music source",
            isSyncing = ui.isLoadingCatalog,
            actions = {
                IconButton(onClick = { showCastPicker = true }) {
                    androidx.compose.material3.Icon(Icons.Default.Cast, contentDescription = "Cast", tint = M3MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { controller.toggleShuffle() }) {
                    androidx.compose.material3.Icon(
                        Icons.Default.Shuffle,
                        contentDescription = if (ui.shuffle) "Shuffle on" else "Shuffle off",
                        tint = if (ui.shuffle) musicAccent else M3MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (ui.track != null) {
                    IconButton(onClick = { showFullNowPlaying = true }) {
                        androidx.compose.material3.Icon(Icons.Default.PlayArrow, contentDescription = "Now Playing", tint = musicAccent)
                    }
                }
            },
            overflowMenuContent = { dismiss ->
                DropdownMenuItem(
                    leadingIcon = { androidx.compose.material3.Icon(if (ui.repeatMode == "one") Icons.Default.RepeatOne else Icons.Default.Repeat, null) },
                    text = { androidx.compose.material3.Text("Repeat: ${ui.repeatMode}") },
                    onClick = { dismiss(); controller.cycleRepeatMode() },
                )
                DropdownMenuItem(
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Folder, null) },
                    text = { androidx.compose.material3.Text("Local Files") },
                    onClick = { dismiss(); section = MusicTvSection.Local },
                )
                DropdownMenuItem(
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Extension, null) },
                    text = { androidx.compose.material3.Text("Extensions & Plugins") },
                    onClick = { dismiss(); section = MusicTvSection.Extensions },
                )
                DropdownMenuItem(
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Groups, null) },
                    text = { androidx.compose.material3.Text("Listen Together") },
                    onClick = { dismiss(); section = MusicTvSection.Together },
                )
                DropdownMenuItem(
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.PlayArrow, null) },
                    text = { androidx.compose.material3.Text("Pair Media Hub QR") },
                    onClick = { dismiss(); onOpenQrLogin() },
                )
            },
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicCastBar(bridge = controller.castBridge, onOpenPicker = { showCastPicker = true })
                    when (section) {
                        MusicTvSection.Shelves, MusicTvSection.Library -> ShelvesAndLibrarySection(
                            ui = ui,
                            isLibrary = section == MusicTvSection.Library,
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
                        MusicTvSection.Radio -> RadioTvSection(ui, controller) { t, q ->
                            controller.playTrack(t, q)
                            showFullNowPlaying = true
                        }
                        MusicTvSection.Local -> LocalTvSection(ui, controller) { t, q ->
                            controller.playTrack(t, q)
                            showFullNowPlaying = true
                        }
                        MusicTvSection.Server -> JellyfinEmbyMusicTvSection(ui, controller) { t, q ->
                            controller.playTrack(t, q)
                            showFullNowPlaying = true
                        }
                        MusicTvSection.Search -> SearchSection(ui, controller) { t, q -> controller.playTrack(t, q); showFullNowPlaying = true }
                        MusicTvSection.Extensions -> if (configStore != null) {
                            de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                        } else {
                            ExtensionsSection(ui, controller, onOpenAdminWeb)
                        }
                        MusicTvSection.AudioLab -> AudioLabSection(ui, controller, configStore)
                        MusicTvSection.Together -> TogetherSection(ui, controller)
                        MusicTvSection.NowPlaying -> Unit
                    }
                }
            }
        }

        if (showCastPicker) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99020617))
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
