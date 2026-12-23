package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.discovery.ManualCastPeerResolver
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastPlaybackState
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem

/**
 * Shared Cast device picker, 6-digit ECDH SAS pairing confirmation prompt,
 * and remote transport controls wrapping `de.faserf:cast-core:8.6.0`.
 */
@Composable
fun CinemaCastSheet(
    coordinator: CinemaSessionCoordinator,
    activeItem: MediaItem?,
    onDismiss: () -> Unit,
) {
    val peers by coordinator.castPeerRegistry.peers.collectAsState()
    val session by coordinator.castSender.sessionState.collectAsState()
    val snapshot by coordinator.castSender.latestSnapshot.collectAsState()
    val pairing by coordinator.pendingPairing.collectAsState()
    var manualEndpoint by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text(stringResource(R.string.cinema_cast_to_device), color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                pairing?.let { prompt ->
                    Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.AccentSoft, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Pair with ${prompt.receiverName}", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold)
                            Text("Confirm code: ${prompt.verificationCode}", color = CinemaColors.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { coordinator.answerPairingPrompt(true) }) { Text(stringResource(R.string.cinema_confirm)) }
                                OutlinedButton(onClick = { coordinator.answerPairingPrompt(false) }) { Text(stringResource(R.string.cinema_reject)) }
                            }
                        }
                    }
                }

                if (session is CastSessionState.Connected) {
                    val connected = session as CastSessionState.Connected
                    Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.Bg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Connected: ${connected.receiverName}", color = CinemaColors.Accent, fontWeight = FontWeight.SemiBold)
                            Text(snapshot?.title ?: "Ready", color = CinemaColors.TextPrimary, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val paused = snapshot?.state == CastPlaybackState.PAUSED
                                IconButton(onClick = { coordinator.castSender.sendCommand(if (paused) CastCommand.Play else CastCommand.Pause) }) {
                                    Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, "Play/Pause", tint = CinemaColors.TextPrimary)
                                }
                                IconButton(onClick = { coordinator.castSender.sendCommand(CastCommand.Stop) }) {
                                    Icon(Icons.Rounded.Stop, "Stop", tint = CinemaColors.TextPrimary)
                                }
                                TextButton(onClick = { coordinator.castSender.disconnect() }) { Text(stringResource(R.string.cinema_disconnect)) }
                            }
                        }
                    }
                }

                peers.forEach { peer ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val server = coordinator.vaultManager.activeServer
                            if (activeItem != null && server != null) {
                                coordinator.castItemToPeer(peer, server, CastItem.Video(activeItem.id, activeItem.playbackPositionMs))
                                    .onSuccess { statusMsg = "Casting ${activeItem.name} to ${peer.name}" }
                                    .onFailure { statusMsg = it.message ?: "Cast failed" }
                            } else {
                                coordinator.castSender.connect(peer)
                                statusMsg = "Connecting to ${peer.name}..."
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = CinemaColors.Bg,
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(peer.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${peer.host}:${peer.port} · ${peer.source.name}", color = CinemaColors.TextMuted, fontSize = 11.sp)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = manualEndpoint,
                        onValueChange = { manualEndpoint = it },
                        label = { Text(stringResource(R.string.cinema_manual_host_port)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        ManualCastPeerResolver.resolve(manualEndpoint)
                            .onSuccess { ann ->
                                coordinator.castPeerRegistry.upsert(ann)
                                manualEndpoint = ""
                                statusMsg = "Added ${ann.name}"
                            }
                            .onFailure { statusMsg = it.message ?: "Invalid endpoint" }
                    }) { Text(stringResource(R.string.cinema_add)) }
                }
                statusMsg?.let { Text(it, color = CinemaColors.TextMuted, fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_close)) } },
    )
}
