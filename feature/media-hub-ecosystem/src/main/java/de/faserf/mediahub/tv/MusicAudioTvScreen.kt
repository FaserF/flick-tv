package de.faserf.mediahub.tv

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
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediahub.controller.FaserfPlaybackController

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
 * 6th Google TV Tab (`Music & Audio`) backed by real Media3 + Media Hub v1 APIs.
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
) {
    val ui by controller.uiState.collectAsState()
    var section by remember { mutableStateOf(MusicTvSection.Shelves) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    val entryFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        controller.connect()
        controller.refreshHomeAndLibrary()
        controller.refreshCastDevices()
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
                            0.0f to ui.palette.vibrant.copy(alpha = 0.22f),
                            0.50f to ui.palette.dominant.copy(alpha = 0.10f),
                            1.0f to Color.Transparent,
                        ),
                        center = Offset(1400f, 120f),
                        radius = 1200f,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 44.dp, end = 44.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Music & Audio", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                    val subtitle = ui.statusMessage.ifBlank { "${ui.outputMode.label} • ${ui.codecBadge} • ${ui.transitionStyle.name} • EQ ${ui.eqPreset.name}" }
                    Text(subtitle, color = Color(0xCCCBD5E1), fontSize = 13.sp)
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
                )
                MusicTvSection.Search -> SearchSection(ui, controller) { t, q -> controller.playTrack(t, q); showFullNowPlaying = true }
                MusicTvSection.Extensions -> ExtensionsSection(ui, controller, onOpenAdminWeb)
                MusicTvSection.AudioLab -> AudioLabSection(ui, controller)
                MusicTvSection.Together -> TogetherSection(ui, controller)
                MusicTvSection.NowPlaying -> Unit
            }
        }
    }
}
