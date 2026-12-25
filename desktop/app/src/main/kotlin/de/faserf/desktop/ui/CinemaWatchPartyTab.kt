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
import androidx.compose.runtime.DisposableEffect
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
import de.faserf.cinemaproto.sync.WatchPartyPlaybackState
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import java.util.UUID

/** Watch Party v2 room orchestration powered by `WatchPartyRelayV2Client`. */
@Composable
fun CinemaWatchPartyTab(state: DesktopUiState, controller: DesktopAppController) {
    val defaultRelay = state.preferences.launcherAccountBaseUrl.ifBlank { state.preferences.mediaHubBaseUrl }
    var relayUrl by remember(defaultRelay) { mutableStateOf(defaultRelay) }
    var roomCodeInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Ready to create or join a Watch Party v2 room") }
    var client by remember { mutableStateOf<WatchPartyRelayV2Client?>(null) }

    val roomState = client?.roomState?.collectAsState()?.value

    DisposableEffect(Unit) {
        onDispose { client?.disconnect() }
    }

    LaunchedEffect(client) {
        val active = client ?: return@LaunchedEffect
        active.events.collect { ev ->
            status = ev.javaClass.simpleName
        }
    }

    fun ensureClient(): WatchPartyRelayV2Client? {
        val url = relayUrl.trim()
        if (url.isEmpty()) {
            status = "Enter Watch Party Relay URL first"
            return null
        }
        val existing = client
        if (existing != null && existing.config.relayBaseUrl == url) return existing
        existing?.disconnect()
        val created = WatchPartyRelayV2Client(
            config = WatchPartyRelayConfig(
                relayBaseUrl = url,
                peerId = "win-${UUID.randomUUID().toString().take(8)}",
                displayName = state.preferences.receiverName.ifBlank { "Windows Desktop" },
                authToken = controller.getSecret("launcher_bearer_token").ifBlank { null },
            ),
            httpClient = controller.okHttpClient,
        )
        created.connect()
        client = created
        return created
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Watch Party v2", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("Relay Server URL") },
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
                        val c = ensureClient() ?: return@Button
                        val pb = state.playback?.let {
                            WatchPartyPlaybackState(
                                itemId = it.mediaItemId ?: it.videoId ?: it.title,
                                positionMs = (it.positionSeconds * 1000.0).toLong(),
                                isPaused = it.paused,
                                playbackRate = it.speed,
                            )
                        }
                        val code = c.createRoom(initialPlayback = pb)
                        roomCodeInput = code
                        status = "Created room $code"
                    }) { Text("Create Room") }
                    OutlinedButton(enabled = roomCodeInput.length == 6, onClick = {
                        val c = ensureClient() ?: return@OutlinedButton
                        c.joinRoom(roomCodeInput)
                        status = "Joining room $roomCodeInput..."
                    }) { Text("Join Room") }
                    if (client != null) {
                        OutlinedButton(onClick = {
                            client?.disconnect()
                            client = null
                            status = "Disconnected from Watch Party"
                        }) { Text("Leave") }
                    }
                }
            }
        }

        if (roomState != null) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Room ${roomState.roomCode} · ${roomState.peers.size}/${roomState.maxPeers} peers", color = DesktopColors.Accent, fontWeight = FontWeight.SemiBold)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(roomState.peers, key = { it.peerId }) { peer ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${peer.displayName}${if (peer.isHost) " (Host)" else ""}",
                                    color = DesktopColors.TextPrimary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "${peer.positionMs / 1000}s${peer.latencyMs?.let { " · ${it}ms" }.orEmpty()}",
                                    color = DesktopColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
