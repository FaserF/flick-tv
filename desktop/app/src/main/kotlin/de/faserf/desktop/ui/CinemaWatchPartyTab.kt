// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.DesktopWatchPartyCoordinator

/** Persistent Watch Party v2 tab wired to live `DesktopMpvHost` without disconnecting on tab switch. */
@Composable
fun CinemaWatchPartyTab(state: DesktopUiState, controller: DesktopAppController) {
    val defaultRelay = state.preferences.launcherAccountBaseUrl.ifBlank { state.preferences.mediaHubBaseUrl }
        .ifBlank { RelayProtocolV2.PUBLIC_RELAY_URL }
    var relayUrl by remember(defaultRelay) { mutableStateOf(defaultRelay) }
    var roomCodeInput by remember { mutableStateOf("") }

    val roomState by DesktopWatchPartyCoordinator.roomState.collectAsState()
    val status by DesktopWatchPartyCoordinator.status.collectAsState()

    LaunchedEffect(controller.mpvHost) {
        DesktopWatchPartyCoordinator.attachPlayer(controller.mpvHost)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Watch Party v2", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("Relay Server URL (/v2/relay)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = roomCodeInput,
                        onValueChange = { roomCodeInput = it.uppercase().take(6) },
                        label = { Text("6-Char Room Code") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        val c = DesktopWatchPartyCoordinator.ensureConnected(
                            relayUrl = relayUrl,
                            displayName = state.preferences.receiverName.ifBlank { "Windows Desktop" },
                            authToken = controller.getSecret("launcher_bearer_token"),
                            httpClient = controller.okHttpClient,
                        )
                        val code = c.create(roomCodeInput.ifBlank { WatchPartyRelayV2Client.generateRoomCode() })
                        roomCodeInput = code
                    }) { Text("Create Room") }
                    OutlinedButton(enabled = roomCodeInput.length == 6, onClick = {
                        val c = DesktopWatchPartyCoordinator.ensureConnected(
                            relayUrl = relayUrl,
                            displayName = state.preferences.receiverName.ifBlank { "Windows Desktop" },
                            authToken = controller.getSecret("launcher_bearer_token"),
                            httpClient = controller.okHttpClient,
                        )
                        c.join(roomCodeInput)
                    }) { Text("Join Room") }
                    if (roomState != null) {
                        OutlinedButton(onClick = { DesktopWatchPartyCoordinator.disconnect() }) { Text("Leave") }
                    }
                }
                roomState?.let { rs ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val posMs = ((state.playback?.positionSeconds ?: 0.0) * 1000.0).toLong()
                            DesktopWatchPartyCoordinator.broadcastPlayback(if (state.playback?.paused == true) "pause" else "play", posMs)
                        }) { Text("Sync Current Position") }
                        Text("Room ${rs.sessionId} · ${rs.peers.size}/${rs.maxPeers}", color = DesktopColors.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
            }
        }
        roomState?.let { rs ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                LazyColumn(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rs.peers, key = { it.peerId }) { peer ->
                        Text("${peer.displayName}${if (peer.isHost) " (Host)" else ""}", color = DesktopColors.TextPrimary)
                    }
                }
            }
        }
    }
}
