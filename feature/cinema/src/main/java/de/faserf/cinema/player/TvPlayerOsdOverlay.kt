package de.faserf.cinema.player

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinemaproto.settings.ShaderPreset

/**
 * 10-ft D-Pad player OSD with Trickplay preview, chapter markers, interactive Skip Intro/Credits
 * (plus auto-skip countdown), Next Episode prompt, and quick Audio/Subtitle/Shader/Speed/Offset/
 * Zoom/Sleep-Timer/File-Info drawer.
 */
@Composable
fun TvPlayerOsdOverlay(
    state: CinemaPlayerUiState,
    onTogglePlayPause: () -> Unit,
    onSeekByMs: (Long) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onScrubPreviewMs: (Long?) -> Unit,
    onDismissSkip: () -> Unit,
    onExecuteSkip: () -> Unit,
    onSelectAudio: (Long) -> Unit,
    onSelectSubtitle: (Long?) -> Unit,
    onSelectSpeed: (Double) -> Unit,
    onSelectShader: (ShaderPreset) -> Unit,
    onToggleAmbientGlow: () -> Unit,
    onAdjustAudioOffset: (Int) -> Unit,
    onSelectZoom: (Int, CinemaZoomPreset) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onToggleOsd: () -> Unit,
    onCastCurrent: () -> Unit,
    onClose: () -> Unit,
) {
    var showDrawer by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().clickable { onToggleOsd() }) {
        if (state.isLoading || state.isBuffering || state.isDisplaySwitching) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
        }

        state.error?.let { msg ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xDD1A1111),
            ) {
                Text(msg, color = Color(0xFFFFB4AB), modifier = Modifier.padding(20.dp), fontSize = 16.sp)
            }
        }

        state.activeSkip?.let { prompt ->
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 148.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onExecuteSkip,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xEEFFFFFF), contentColor = Color.Black),
                ) {
                    val suffix = prompt.autoSkipRemainingSeconds?.let { " (${it}s)" }.orEmpty()
                    Text("${prompt.label}$suffix", fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = onDismissSkip, colors = ButtonDefaults.buttonColors(containerColor = Color(0xAA222222))) {
                    Text(stringResource(R.string.cinema_dismiss), color = Color.White)
                }
            }
        }

        AnimatedVisibility(visible = state.isOsdVisible && !state.isInPip, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color(0xBB000000), Color.Transparent, Color(0xDD000000)),
                    ),
                ),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (state.fileInfoSummary.isNotBlank()) {
                            Text(state.fileInfoSummary, color = Color(0xCCFFFFFF), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast", tint = Color.White) }
                    IconButton(onClick = { showDrawer = !showDrawer }) { Icon(Icons.Rounded.Tune, "Settings", tint = Color.White) }
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                }

                Column(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
                ) {
                    state.scrubPreviewMs?.let { previewMs ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                            state.trickplayUrl?.let { url ->
                                AsyncImage(
                                    model = url,
                                    contentDescription = "Preview",
                                    modifier = Modifier.size(width = 160.dp, height = 90.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1F1F23)),
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(CinemaPlayerStateLogic.formatTimeMs(previewMs), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }

                    if (!state.isLive && state.durationMs > 0L) {
                        Slider(
                            value = state.progressFraction,
                            onValueChange = { frac -> onScrubPreviewMs((frac * state.durationMs).toLong()) },
                            onValueChangeFinished = {
                                state.scrubPreviewMs?.let(onSeekToMs)
                                onScrubPreviewMs(null)
                            },
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 13.sp)
                            state.sleepTimerRemainingMin?.let { Text("Sleep in ${it}m", color = Color(0xFF90CAF9), fontSize = 13.sp) }
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.durationMs), color = Color(0xCCFFFFFF), fontSize = 13.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onSeekByMs(-10_000L) }) { Icon(Icons.Rounded.FastRewind, "Rewind 10s", tint = Color.White, modifier = Modifier.size(34.dp)) }
                        Spacer(Modifier.width(18.dp))
                        IconButton(onClick = onTogglePlayPause) {
                            Icon(if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, "Play/Pause", tint = Color.White, modifier = Modifier.size(46.dp))
                        }
                        Spacer(Modifier.width(18.dp))
                        IconButton(onClick = { onSeekByMs(30_000L) }) { Icon(Icons.Rounded.FastForward, "Forward 30s", tint = Color.White, modifier = Modifier.size(34.dp)) }
                    }
                }
            }
        }

        if (showDrawer && !state.isInPip) {
            QuickPlayerDrawer(
                state = state,
                onSelectAudio = onSelectAudio,
                onSelectSubtitle = onSelectSubtitle,
                onSelectSpeed = onSelectSpeed,
                onSelectShader = onSelectShader,
                onToggleAmbientGlow = onToggleAmbientGlow,
                onAdjustAudioOffset = onAdjustAudioOffset,
                onSelectZoom = onSelectZoom,
                onSetSleepTimer = onSetSleepTimer,
                onClose = { showDrawer = false },
            )
        }
    }
}

@Composable
private fun QuickPlayerDrawer(
    state: CinemaPlayerUiState,
    onSelectAudio: (Long) -> Unit,
    onSelectSubtitle: (Long?) -> Unit,
    onSelectSpeed: (Double) -> Unit,
    onSelectShader: (ShaderPreset) -> Unit,
    onToggleAmbientGlow: () -> Unit,
    onAdjustAudioOffset: (Int) -> Unit,
    onSelectZoom: (Int, CinemaZoomPreset) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onClose: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0x88000000)).clickable { onClose() }) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xF0151821),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.cinema_audio_subtitles), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.audioTracks) { track ->
                        FilterChip(
                            selected = track.selected,
                            onClick = { onSelectAudio(track.id) },
                            label = { Text(track.title ?: track.language ?: "Audio ${track.id}") },
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.subtitleTracks.none { it.selected },
                            onClick = { onSelectSubtitle(null) },
                            label = { Text(stringResource(R.string.cinema_sub_off)) },
                        )
                    }
                    items(state.subtitleTracks) { track ->
                        FilterChip(
                            selected = track.selected,
                            onClick = { onSelectSubtitle(track.id) },
                            label = { Text(track.title ?: track.language ?: "Sub ${track.id}") },
                        )
                    }
                }
                Text("Speed (${state.speed}x) · Audio Offset (${state.audioOffsetMs}ms)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CinemaPlayerStateLogic.SPEED_PRESETS) { spd ->
                        FilterChip(selected = state.speed == spd, onClick = { onSelectSpeed(spd) }, label = { Text("${spd}x") })
                    }
                    item { FilterChip(selected = false, onClick = { onAdjustAudioOffset(-50) }, label = { Text(stringResource(R.string.cinema_offset_minus_50)) }) }
                    item { FilterChip(selected = false, onClick = { onAdjustAudioOffset(50) }, label = { Text(stringResource(R.string.cinema_offset_plus_50)) }) }
                }
                Text("Shaders, Zoom (${state.zoomPercent}%) & Sleep Timer", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ShaderPreset.entries.filter { it != ShaderPreset.CUSTOM }) { preset ->
                        FilterChip(selected = state.activeShader == preset, onClick = { onSelectShader(preset) }, label = { Text(preset.label) })
                    }
                    item { FilterChip(selected = state.ambientGlowEnabled, onClick = onToggleAmbientGlow, label = { Text(stringResource(R.string.cinema_ambient_glow)) }) }
                    items(CinemaZoomPreset.entries) { zoom ->
                        FilterChip(selected = state.zoomPreset == zoom, onClick = { onSelectZoom(state.zoomPercent, zoom) }, label = { Text(zoom.label) })
                    }
                    item { FilterChip(selected = state.sleepTimerRemainingMin == null, onClick = { onSetSleepTimer(null) }, label = { Text(stringResource(R.string.cinema_timer_off)) }) }
                    items(CinemaPlayerStateLogic.SLEEP_TIMER_PRESETS_MIN) { min ->
                        FilterChip(selected = state.sleepTimerRemainingMin == min, onClick = { onSetSleepTimer(min) }, label = { Text("${min}m") })
                    }
                }
            }
        }
    }
}
