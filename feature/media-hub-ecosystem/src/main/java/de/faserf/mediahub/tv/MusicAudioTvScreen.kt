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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import de.faserf.designsystem.glass.TvAntiBandingBackdrop
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController

private enum class MusicTvSection(val label: String, val icon: ImageVector) {
    Shelves("Home Shelves", Icons.Default.Home),
    Library("Library", Icons.Default.LibraryMusic),
    Search("Instant Search", Icons.Default.Search),
    AudioLab("Audio Lab DSP", Icons.Default.Equalizer),
    Extensions("Extensions", Icons.Default.Extension),
    Together("Together Room", Icons.Default.Groups),
    NowPlaying("Now Playing", Icons.Default.PlayArrow),
}

/**
 * 6th Google TV Tab (`Music & Audio`):
 * - Zero live `RenderNode` blur (`TV_TONAL_GLASS` + `TvAntiBandingBackdrop`)
 * - `48.dp` overscan shelf alignment & explicit `DPAD_DOWN` entry via [onBindFocusAction]
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    var section by remember { mutableStateOf(MusicTvSection.Shelves) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    val entryFocus = remember { FocusRequester() }

    LaunchedEffect(onBindFocusAction, showFullNowPlaying) {
        if (!showFullNowPlaying) {
            onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
        }
    }

    if (showFullNowPlaying) {
        TvNowPlayingScreen(
            controller = controller,
            onBack = { showFullNowPlaying = false },
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        TvAntiBandingBackdrop(dominant = ui.palette.dominant, accent = ui.palette.vibrant)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = FaserfTvTokens.ShelfStartDp.dp,
                    end = FaserfTvTokens.ShelfStartDp.dp,
                    top = 86.dp,
                    bottom = 28.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Music & Audio", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Autonomous Dual-Deck Engine • ${ui.codecBadge} • ${ui.transitionStyle.name}", color = Color(0xCCCBD5E1), fontSize = 13.sp)
                }
                Surface(
                    onClick = { showFullNowPlaying = true },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0xFF38BDF8),
                        contentColor = Color(0xFF020617),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Text("Now Playing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                itemsIndexed(MusicTvSection.entries) { idx, item ->
                    val active = item == section
                    Surface(
                        onClick = {
                            if (item == MusicTvSection.NowPlaying) showFullNowPlaying = true else section = item
                        },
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
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(item.icon, item.label, modifier = Modifier.size(16.dp))
                            Text(item.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            when (section) {
                MusicTvSection.AudioLab -> {
                    Text("DJ Transition Style", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(TransitionStyle.entries) { _, st ->
                            val selected = ui.transitionStyle == st
                            Surface(
                                onClick = { controller.setTransitionStyle(st) },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (selected) Color(0xFF38BDF8) else Color(0x661C1C22),
                                    contentColor = if (selected) Color(0xFF020617) else Color.White,
                                    focusedContainerColor = Color.White,
                                    focusedContentColor = Color(0xFF020617),
                                ),
                            ) {
                                Text(st.name, Modifier.padding(horizontal = 18.dp, vertical = 14.dp), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                else -> {
                    val queueItems = ui.queue.ifEmpty {
                        listOf(PlaybackTrack(id = "demo_1", title = "Connect Media Hub or Play Offline", artist = "Autonomous QuickJS + InnerTube ready"))
                    }
                    Text(section.label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        itemsIndexed(queueItems) { _, track ->
                            Surface(
                                onClick = {
                                    controller.playTrack(track, ui.queue)
                                    showFullNowPlaying = true
                                },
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
                                modifier = Modifier.width(210.dp),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.fillMaxWidth().size(110.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E293B)))
                                    Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist, color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
