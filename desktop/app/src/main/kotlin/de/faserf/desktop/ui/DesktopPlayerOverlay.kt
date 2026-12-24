// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController

/** Native `DesktopMpvHost` playback overlay with interactive shader, HDR, and WASAPI controls. */
@Composable
fun DesktopPlayerOverlay(
    playback: ActivePlaybackState,
    controller: DesktopAppController,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .padding(24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(playback.title, style = MaterialTheme.typography.titleLarge, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = controller::cycleShaderPreset,
                        label = { Text(tr("desk_player_shader", playback.shaderPreset.label)) },
                    )
                    AssistChip(
                        onClick = controller::toggleHdrOutput,
                        label = { Text(if (playback.hdrActive) tr("desk_player_hdr_auto") else tr("desk_player_sdr")) },
                    )
                    AssistChip(
                        onClick = controller::toggleAudioPassthrough,
                        label = { Text(if (playback.passthroughActive) tr("desk_player_wasapi") else tr("desk_player_pcm")) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                IconButton(onClick = controller::stopPlayback) {
                    Icon(Icons.Default.Close, contentDescription = tr("desk_close"), tint = DesktopColors.TextPrimary)
                }
            }
        }

        Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = playback.statusMessage.ifBlank { tr("desk_player_engine_status") },
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(playback.streamUrl, color = DesktopColors.TextMuted.copy(alpha = 0.55f), style = MaterialTheme.typography.labelSmall)
        }

        GlassCard(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconButton(onClick = { controller.seekBy(-10.0) }) {
                    Icon(Icons.Default.FastRewind, contentDescription = tr("desk_rewind"), tint = DesktopColors.TextPrimary)
                }
                IconButton(onClick = controller::togglePause) {
                    Icon(
                        if (playback.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (playback.paused) tr("desk_play") else tr("desk_pause"),
                        tint = DesktopColors.Accent,
                    )
                }
                IconButton(onClick = { controller.seekBy(30.0) }) {
                    Icon(Icons.Default.FastForward, contentDescription = tr("desk_forward"), tint = DesktopColors.TextPrimary)
                }
                IconButton(onClick = controller::toggleMute) {
                    Icon(
                        if (playback.muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        contentDescription = tr("desk_mute"),
                        tint = DesktopColors.TextPrimary,
                    )
                }
                Text(tr("desk_volume_pct", playback.volume.toInt()), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Text("${playback.positionSeconds.toInt()}s", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
