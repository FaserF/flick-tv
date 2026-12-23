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
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController

/** Native `DesktopMpvHost` playback overlay with OSD transport, shader/HDR/WASAPI status. */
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
            Column {
                Text(playback.title, style = MaterialTheme.typography.titleLarge, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = {}, label = { Text("Shader: ${playback.shaderPreset.label}") })
                    AssistChip(onClick = {}, label = { Text(if (playback.hdrActive) "HDR: Auto" else "SDR") })
                    AssistChip(onClick = {}, label = { Text(if (playback.passthroughActive) "WASAPI Passthrough" else "PCM") })
                }
            }
            IconButton(onClick = controller::stopPlayback) {
                Icon(Icons.Default.Close, contentDescription = "Close Player", tint = DesktopColors.TextPrimary)
            }
        }

        Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = playback.statusMessage.ifBlank { "Playing via libmpv (gpu-next / hardware decode)" },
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
                    Icon(Icons.Default.FastRewind, contentDescription = "Rewind 10s", tint = DesktopColors.TextPrimary)
                }
                IconButton(onClick = controller::togglePause) {
                    Icon(
                        if (playback.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (playback.paused) "Play" else "Pause",
                        tint = DesktopColors.Accent,
                    )
                }
                IconButton(onClick = { controller.seekBy(30.0) }) {
                    Icon(Icons.Default.FastForward, contentDescription = "Forward 30s", tint = DesktopColors.TextPrimary)
                }
                IconButton(onClick = controller::toggleMute) {
                    Icon(
                        if (playback.muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        contentDescription = "Mute",
                        tint = DesktopColors.TextPrimary,
                    )
                }
                Text("Vol ${playback.volume.toInt()}%", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Text("${playback.positionSeconds.toInt()}s", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
