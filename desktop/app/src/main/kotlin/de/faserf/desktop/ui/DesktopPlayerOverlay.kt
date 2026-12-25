// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.attachVideoSurface
import de.faserf.desktop.state.cancelNextEpisodeCountdown
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.state.seekAbsolute
import de.faserf.desktop.state.skipCurrentIntroOrSponsor
import de.faserf.desktop.state.toggleAudioVideoMode
import de.faserf.desktop.state.togglePipMode
import de.faserf.desktop.state.toggleStatsOverlay
import java.awt.GraphicsEnvironment
import java.util.Locale

/**
 * Native embedded `libmpv` video plane + full Desktop player overlay with PiP mini-window toggle,
 * trickplay/storyboard scrub preview, SponsorBlock/intro skip, next-episode countdown, stats overlay,
 * keyboard shortcuts (`J/K/L`, `Space`, `,/.`, `[/]`, `S`, `F`, `M`), and 1-tap Audio ↔ Video switch.
 */
@Composable
fun DesktopPlayerOverlay(
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit = {},
) {
    val appState by controller.state.collectAsState()
    val videoState by controller.videoController.state.collectAsState()
    var showControlsSheet by remember { mutableStateOf(false) }
    var scrubbingSec by remember { mutableStateOf<Double?>(null) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(playback.pipMode) {
        runCatching { focusRequester.requestFocus() }
    }

    val containerModifier = if (playback.pipMode) {
        Modifier
            .fillMaxSize()
            .padding(20.dp)
    } else {
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    }

    Box(modifier = containerModifier) {
        val playerBoxModifier = if (playback.pipMode) {
            Modifier
                .align(Alignment.BottomEnd)
                .size(width = 440.dp, height = 264.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(16.dp))
                .background(Color.Black)
        } else {
            Modifier.fillMaxSize()
        }

        Box(
            modifier = playerBoxModifier
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                    val action = resolvePlayerOverlayAction(combo, appState.preferences.hotkeys) ?: return@onPreviewKeyEvent false
                    dispatchPlayerKeyAction(action, playback, controller, onToggleFullscreen)
                },
        ) {
            if (!playback.isAudioOnly && !GraphicsEnvironment.isHeadless() && !LocalDirectCompositionHost.current) {
                EmbeddedMpvVideoPlane(
                    modifier = Modifier.fillMaxSize(),
                    onHwndReady = { hwnd -> controller.attachVideoSurface(hwnd) },
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().background(DesktopColors.Backdrop),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = playback.statusMessage.ifBlank { tr("desk_player_engine_status") },
                            color = DesktopColors.TextMuted,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = if (playback.isAudioOnly) "Audio Mode Active" else playback.streamUrl,
                            color = DesktopColors.TextSubtle,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Top chrome bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(DesktopColors.Overlay)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = playback.title,
                        style = if (playback.pipMode) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                        color = DesktopColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!playback.pipMode) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AssistChip(onClick = controller::cycleShaderPreset, label = { Text(tr("desk_player_shader", playback.shaderPreset.label)) })
                            AssistChip(onClick = controller::toggleHdrOutput, label = { Text(if (playback.hdrActive) tr("desk_player_hdr_auto") else tr("desk_player_sdr")) })
                            AssistChip(onClick = controller::toggleAudioPassthrough, label = { Text(if (playback.passthroughActive) tr("desk_player_wasapi") else tr("desk_player_pcm")) })
                            AssistChip(onClick = { showControlsSheet = !showControlsSheet }, label = { Text("${playback.qualityPreset.uppercase(Locale.US)} · ${"%.2fx".format(Locale.US, playback.speed)}") })
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = controller::toggleAudioVideoMode) {
                        Icon(
                            imageVector = if (playback.isAudioOnly) Icons.Default.Movie else Icons.Default.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (playback.isAudioOnly) "Watch Video" else "Listen in Music")
                    }
                    IconButton(onClick = controller::toggleStatsOverlay) {
                        Icon(Icons.Default.Info, contentDescription = "Stats for Nerds", tint = if (playback.statsVisible) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    IconButton(onClick = controller::togglePipMode) {
                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Picture in Picture", tint = if (playback.pipMode) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    IconButton(onClick = { showControlsSheet = !showControlsSheet }) {
                        Icon(Icons.Default.Tune, contentDescription = "Player Settings", tint = if (showControlsSheet) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    if (!playback.pipMode) {
                        de.faserf.desktop.ui.handoff.HandoffActionButton(
                            compact = true,
                            onClick = {
                                controller.openHandoff(
                                    de.faserf.cast.handoff.UniversalHandoffPayload(
                                        kind = de.faserf.cast.handoff.HandoffContentKind.CINEMA_VIDEO,
                                        title = playback.title,
                                        streamUrl = playback.streamUrl,
                                        positionMs = (playback.positionSeconds * 1000.0).toLong(),
                                        isPlaying = !playback.paused,
                                    ),
                                )
                            },
                        )
                    }
                    IconButton(onClick = controller::stopPlayback) {
                        Icon(Icons.Default.Close, contentDescription = tr("desk_close"), tint = DesktopColors.TextPrimary)
                    }
                }
            }

            // Stats for Nerds HUD
            if (playback.statsVisible) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 84.dp, start = 16.dp),
                    color = DesktopColors.Overlay,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Stats for Nerds", color = DesktopColors.Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(playback.statsSummary.ifBlank { "Engine active · HW=${controller.mpvHost.attachedHwnd}" }, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                        Text("Pos: ${formatVideoTimestamp(playback.positionSeconds)} / ${formatVideoTimestamp(playback.durationSeconds)} · Speed ${playback.speed}x", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Intro / SponsorBlock Skip CTA
            playback.introSkipTargetSec?.let { target ->
                Button(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 128.dp),
                    onClick = controller::skipCurrentIntroOrSponsor,
                ) {
                    Icon(Icons.Default.SkipNext, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Skip Segment → ${formatVideoTimestamp(target)}")
                }
            }

            // Next-Episode Countdown Card
            playback.nextEpisodeTitle?.let { nextTitle ->
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 128.dp),
                    color = DesktopColors.SurfaceElevated,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            Text("Up Next in ${playback.nextEpisodeCountdownSec ?: 10}s", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                            Text(nextTitle, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = controller::cancelNextEpisodeCountdown) { Text(tr("desk_cancel")) }
                    }
                }
            }

            // Bottom transport & scrubber bar
            GlassCard(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(12.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val duration = playback.durationSeconds.coerceAtLeast(1.0)
                    val shownPos = scrubbingSec ?: playback.positionSeconds
                    if (scrubbingSec != null) {
                        val previewFrame = videoState.activeVideo?.storyboardFrames?.firstOrNull() ?: playback.trickplayPreviewUrl
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Preview ${formatVideoTimestamp(shownPos)}", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            if (!previewFrame.isNullOrBlank()) {
                                Text("Storyboard ready", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Slider(
                        value = (shownPos / duration).toFloat().coerceIn(0f, 1f),
                        onValueChange = { frac -> scrubbingSec = frac * duration },
                        onValueChangeFinished = {
                            scrubbingSec?.let(controller::seekAbsolute)
                            scrubbingSec = null
                        },
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = { controller.seekBy(-10.0) }) {
                            Icon(Icons.Default.FastRewind, contentDescription = tr("desk_rewind"), tint = DesktopColors.TextPrimary)
                        }
                        IconButton(onClick = controller::togglePause) {
                            Icon(if (playback.paused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = if (playback.paused) tr("desk_play") else tr("desk_pause"), tint = DesktopColors.Accent)
                        }
                        IconButton(onClick = { controller.seekBy(10.0) }) {
                            Icon(Icons.Default.FastForward, contentDescription = tr("desk_forward"), tint = DesktopColors.TextPrimary)
                        }
                        IconButton(onClick = controller::toggleMute) {
                            Icon(if (playback.muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, contentDescription = tr("desk_mute"), tint = DesktopColors.TextPrimary)
                        }
                        Text(tr("desk_volume_pct", playback.volume.toInt()), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.weight(1f))
                        if (playback.abLoopStartSec != null) {
                            Text(
                                "A-B: ${formatVideoTimestamp(playback.abLoopStartSec)}–${playback.abLoopEndSec?.let(::formatVideoTimestamp) ?: "…"}",
                                color = DesktopColors.Warning,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            "${formatVideoTimestamp(shownPos)} / ${formatVideoTimestamp(playback.durationSeconds)}",
                            color = DesktopColors.TextMuted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen", tint = DesktopColors.TextPrimary)
                        }
                    }
                }
            }

            if (showControlsSheet && !playback.pipMode) {
                DesktopPlayerControlsSheet(
                    playback = playback,
                    controller = controller,
                    onDismiss = { showControlsSheet = false },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                )
            }
        }
    }
}
