// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import de.faserf.cinema.state.WatchPartySessionCoordinator
import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.designsystem.tokens.FaserfDarkColors

/** Pure helper validating & preparing Open Watch Party v2 session inputs (JVM-testable). */
object WatchPartyV2Helper {
    const val MAX_PEERS: Int = RelayProtocolV2.MAX_ROOM_SIZE

    fun normalizeCode(raw: String): String =
        WatchPartyRelayV2Client.normalizeRoomCode(raw.filter { it.isLetterOrDigit() })
            .filter { it.isLetterOrDigit() }
            .take(WatchPartyRelayV2Client.ROOM_CODE_LENGTH)

    fun isValidCode(raw: String): Boolean = WatchPartyRelayV2Client.isValidRoomCode(raw)

    fun buildConfig(
        relayUrl: String,
        peerId: String,
        displayName: String,
        authToken: String? = null,
        maxPeers: Int = MAX_PEERS,
    ): WatchPartyRelayConfig = WatchPartyRelayConfig(
        relayBaseUrl = relayUrl.trim(),
        peerId = peerId,
        displayName = displayName.trim().ifBlank { "Viewer" },
        authToken = authToken?.trim()?.ifBlank { null },
        maxPeers = maxPeers.coerceIn(1, MAX_PEERS),
    )
}

/**
 * Watch Party v2 sheet backed by process-scoped [WatchPartySessionCoordinator].
 * Closing this dialog leaves the active room connected so playback stays synchronized.
 */
@Composable
fun WatchPartyV2Sheet(
    defaultRelayUrl: String = "",
    displayName: String = "Viewer",
    onDismiss: () -> Unit,
) {
    val selfHostedDefault = defaultRelayUrl.ifBlank { "/v2/relay" }
    var relayUrl by remember { mutableStateOf(selfHostedDefault) }
    var roomCode by remember { mutableStateOf("") }
    var chatDraft by remember { mutableStateOf("") }

    val roomState by WatchPartySessionCoordinator.roomState.collectAsState()
    val statusText by WatchPartySessionCoordinator.statusText.collectAsState()
    val chatFeed by WatchPartySessionCoordinator.chatFeed.collectAsState()
    val peerId = WatchPartySessionCoordinator.peerId

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = {
            Column {
                Text("Watch Party v2", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("relay_protocol v2 · max ${WatchPartyV2Helper.MAX_PEERS} peers · persists on close", color = CinemaColors.TextMuted, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = relayUrl == selfHostedDefault,
                        onClick = { relayUrl = selfHostedDefault },
                        label = { Text("Self-Hosted") },
                    )
                    FilterChip(
                        selected = relayUrl == WatchPartySessionCoordinator.PUBLIC_RELAY_URL,
                        onClick = { relayUrl = WatchPartySessionCoordinator.PUBLIC_RELAY_URL },
                        label = { Text("OpenWatchParty") },
                    )
                }
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("Relay WebSocket URL (/v2/relay)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = roomCode,
                    onValueChange = { roomCode = WatchPartyV2Helper.normalizeCode(it) },
                    label = { Text("6-char Room Code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = relayUrl.isNotBlank(),
                        onClick = {
                            roomCode = WatchPartySessionCoordinator.createRoom(relayUrl, displayName, roomCode)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Create") }
                    OutlinedButton(
                        enabled = relayUrl.isNotBlank() && WatchPartyV2Helper.isValidCode(roomCode),
                        onClick = {
                            WatchPartySessionCoordinator.joinRoom(relayUrl, displayName, roomCode)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Join") }
                }

                roomState?.let { rs ->
                    Surface(shape = RoundedCornerShape(10.dp), color = CinemaColors.Bg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Room ${rs.sessionId} · ${rs.peers.size}/${rs.maxPeers} peers",
                                    color = CinemaColors.Accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    if (rs.isLocked) "LOCKED" else "OPEN",
                                    color = if (rs.isLocked) FaserfDarkColors.Warn else FaserfDarkColors.Ok,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            rs.peers.forEach { peer ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${peer.displayName}${if (peer.isHost) " (Host)" else ""}",
                                        color = CinemaColors.TextPrimary,
                                        fontSize = 12.sp,
                                    )
                                    if (rs.isHost(peerId) && peer.peerId != peerId) {
                                        TextButton(onClick = { WatchPartySessionCoordinator.transferHost(peer.peerId) }) {
                                            Text("Transfer Host", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                            if (rs.isHost(peerId)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("Lock room admission", color = CinemaColors.TextMuted, fontSize = 12.sp)
                                    Switch(checked = rs.isLocked, onCheckedChange = { WatchPartySessionCoordinator.setRoomLocked(it) })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = chatDraft,
                                    onValueChange = { chatDraft = it },
                                    label = { Text("Chat") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    enabled = chatDraft.isNotBlank(),
                                    onClick = { if (WatchPartySessionCoordinator.sendChat(displayName, chatDraft)) chatDraft = "" },
                                ) { Text("Send") }
                            }
                        }
                    }
                }
                if (chatFeed.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        chatFeed.takeLast(4).forEach { line ->
                            Text(line, color = CinemaColors.TextMuted, fontSize = 11.sp)
                        }
                    }
                }
                statusText?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            if (roomState != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (roomState?.isHost(peerId) == true) {
                        TextButton(onClick = { WatchPartySessionCoordinator.endSession() }) { Text("End") }
                    }
                    TextButton(onClick = { WatchPartySessionCoordinator.leaveRoom() }) { Text("Leave") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Compatibility alias forwarding to [WatchPartyV2Sheet]. */
@Composable
fun WatchPartyDialog(
    defaultRelayUrl: String = "",
    displayName: String = "Viewer",
    onDismiss: () -> Unit,
) = WatchPartyV2Sheet(defaultRelayUrl = defaultRelayUrl, displayName = displayName, onDismiss = onDismiss)
