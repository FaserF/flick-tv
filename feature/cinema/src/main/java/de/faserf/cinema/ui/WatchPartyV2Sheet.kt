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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.sp
import de.faserf.cinemaproto.sync.WatchPartyEvent
import de.faserf.cinemaproto.sync.WatchPartyPlaybackState
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.sync.WatchPartyRoomState
import de.faserf.designsystem.tokens.FaserfDarkColors
import java.util.UUID

/** Pure helper validating & preparing Open Watch Party v2 session inputs (JVM-testable). */
object WatchPartyV2Helper {
    const val MAX_PEERS: Int = WatchPartyRelayV2Client.MAX_PEERS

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
 * Self-hosted Open Watch Party v2 relay sheet backed by [WatchPartyRelayV2Client].
 * Supports 6-char room codes, up to 8 peers, room locking, atomic host transfer,
 * authenticated session resume, and live playback sync/chat events.
 */
@Composable
fun WatchPartyV2Sheet(
    defaultRelayUrl: String = "",
    displayName: String = "Viewer",
    initialPlayback: WatchPartyPlaybackState? = null,
    onPlaybackSynced: ((WatchPartyPlaybackState) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var relayUrl by remember { mutableStateOf(defaultRelayUrl) }
    var roomCode by remember { mutableStateOf("") }
    var chatDraft by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf<String?>(null) }
    var chatFeed by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeClient by remember { mutableStateOf<WatchPartyRelayV2Client?>(null) }
    val peerId = remember { "peer-${UUID.randomUUID().toString().take(8)}" }
    val roomState: WatchPartyRoomState? = activeClient?.roomState?.collectAsState()?.value

    LaunchedEffect(activeClient) {
        val client = activeClient ?: return@LaunchedEffect
        client.events.collect { ev ->
            when (ev) {
                is WatchPartyEvent.Connected -> statusText = "Connected to relay"
                is WatchPartyEvent.RoomJoined -> statusText = "Joined room ${ev.state.roomCode} (${ev.state.peers.size}/${ev.state.maxPeers})"
                is WatchPartyEvent.PeerJoined -> statusText = "${ev.peer.displayName} joined (${ev.peerCount} peers)"
                is WatchPartyEvent.PeerLeft -> statusText = "Peer left (${ev.peerCount} remaining)"
                is WatchPartyEvent.HostTransferred -> statusText = "Host transferred (epoch ${ev.hostEpoch})"
                is WatchPartyEvent.RoomLockChanged -> statusText = if (ev.isLocked) "Room locked by host" else "Room unlocked"
                is WatchPartyEvent.PlaybackSynced -> {
                    if (ev.senderPeerId != peerId) onPlaybackSynced?.invoke(ev.playback)
                }
                is WatchPartyEvent.ChatMessage -> chatFeed = (chatFeed + "${ev.displayName}: ${ev.text}").takeLast(12)
                is WatchPartyEvent.Error -> statusText = "Relay error (${ev.code}): ${ev.message}"
                is WatchPartyEvent.Disconnected -> statusText = "Disconnected (${ev.reason})"
                is WatchPartyEvent.SessionResumed -> statusText = "Session resumed (${ev.state.roomCode})"
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { activeClient?.disconnect() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = {
            Column {
                Text("Open Watch Party v2", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("Self-hosted relay · max ${WatchPartyV2Helper.MAX_PEERS} peers", color = CinemaColors.TextMuted, fontSize = 11.sp)
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("Self-Hosted Relay URL (wss://...)") },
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
                            val code = roomCode.ifBlank { WatchPartyRelayV2Client.generateRoomCode() }
                            roomCode = code
                            activeClient?.disconnect()
                            val client = WatchPartyRelayV2Client(WatchPartyV2Helper.buildConfig(relayUrl, peerId, displayName))
                            client.connect()
                            client.createRoom(code, initialPlayback = initialPlayback)
                            activeClient = client
                            statusText = "Creating room $code…"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Create") }
                    OutlinedButton(
                        enabled = relayUrl.isNotBlank() && WatchPartyV2Helper.isValidCode(roomCode),
                        onClick = {
                            activeClient?.disconnect()
                            val client = WatchPartyRelayV2Client(WatchPartyV2Helper.buildConfig(relayUrl, peerId, displayName))
                            client.connect()
                            client.joinRoom(roomCode)
                            activeClient = client
                            statusText = "Joining $roomCode…"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Join") }
                }

                roomState?.let { rs ->
                    Surface(shape = RoundedCornerShape(10.dp), color = CinemaColors.Bg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Room ${rs.roomCode} · ${rs.peers.size}/${rs.maxPeers} peers",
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
                                        TextButton(onClick = { activeClient?.transferHost(peer.peerId) }) {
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
                                    Switch(checked = rs.isLocked, onCheckedChange = { activeClient?.setRoomLocked(it) })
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
                                    onClick = {
                                        if (activeClient?.sendChat(chatDraft) == true) chatDraft = ""
                                    },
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
            if (activeClient != null) {
                TextButton(onClick = { activeClient?.disconnect(); activeClient = null; statusText = "Disconnected" }) {
                    Text("Leave")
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
