package de.faserf.mediahub.tv

import de.faserf.mediahub.R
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
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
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
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.launch
import java.util.Calendar

private enum class MusicTvSection(val label: String, val icon: ImageVector) {
    Shelves("Shelves", Icons.Default.Home),
    Library("Library", Icons.Default.LibraryMusic),
    Search("Search", Icons.Default.Search),
    AudioLab("Audio Lab", Icons.Default.Equalizer),
    Extensions("Extensions", Icons.Default.Extension),
    Together("Together", Icons.Default.Groups),
    NowPlaying("Now Playing", Icons.Default.PlayArrow),
}

/**
 * 6th Google TV Tab (`Music & Audio`) featuring AI DJ Hero Spotlight, instant OmniRoute /
 * Spotify Discovery shelves (even before Media Hub QR pairing), and full Media Hub controls.
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
    configStore: EcosystemConfigStore? = null,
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

    fun playRecItem(item: MusicRecItem) {
        val spotifyQuery = item.spotifyQuery.ifBlank { "${item.artist} ${item.title}" }
        when {
            item.streamUrl.isNotBlank() -> {
                val track = PlaybackTrack(
                    id = item.id,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    artworkUrl = item.artworkUrl,
                    durationMs = 0L,
                )
                controller.playTrack(track, listOf(track))
                showFullNowPlaying = true
            }
            cfg.mediaHubConfigured && !ui.catalogError.contains("401") -> {
                controller.searchCatalog("${item.artist} ${item.title}")
                section = MusicTvSection.Search
                heroStatus = "Searching Media Hub: ${item.title}"
            }
            else -> onOpenSpotify(spotifyQuery)
        }
    }

    fun openSpotifyItem(item: MusicRecItem) {
        onOpenSpotify(item.spotifyQuery.ifBlank { "${item.artist} ${item.title}" })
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

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to ui.palette.vibrant.copy(alpha = 0.16f),
                            0.45f to ui.palette.dominant.copy(alpha = 0.08f),
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(1400f, 80f),
                        radius = 1400f,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 44.dp, end = 44.dp, top = topContentInset + 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.media_music_audio), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                    val subtitle = ui.statusMessage.ifBlank { "${ui.outputMode.label} • ${ui.codecBadge} • ${ui.transitionStyle.name} • EQ ${ui.eqPreset.name}" }
                    Text(subtitle, color = Color(0xCCCBD5E1), fontSize = 12.sp)
                }
                ActionChip("Now Playing", selected = true) { showFullNowPlaying = true }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                itemsIndexed(MusicTvSection.entries) { idx, item ->
                    val active = item == section
                    Surface(
                        onClick = { if (item == MusicTvSection.NowPlaying) showFullNowPlaying = true else section = item },
                        modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (active) FaserfTvTokens.FocusFill else Color(0x55141822),
                            contentColor = if (active) FaserfTvTokens.FocusInverseText else Color(0xFFE2E8F0),
                            focusedContainerColor = FaserfTvTokens.FocusFill,
                            focusedContentColor = FaserfTvTokens.FocusInverseText,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                        ),
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(item.icon, item.label, modifier = Modifier.size(15.dp))
                            Text(item.label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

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
                            onOpenSpotify = ::openSpotifyItem,
                            onGenerateMoodMix = { triggerMoodMix(activeMood) },
                        )
                    },
                )
                MusicTvSection.Search -> SearchSection(ui, controller) { t, q -> controller.playTrack(t, q); showFullNowPlaying = true }
                MusicTvSection.Extensions -> ExtensionsSection(ui, controller, onOpenAdminWeb)
                MusicTvSection.AudioLab -> AudioLabSection(ui, controller, configStore)
                MusicTvSection.Together -> TogetherSection(ui, controller)
                MusicTvSection.NowPlaying -> Unit
            }
        }
    }
}
