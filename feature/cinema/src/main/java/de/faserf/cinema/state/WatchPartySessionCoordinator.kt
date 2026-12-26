// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import de.faserf.cinemaproto.sync.MediaDescriptor
import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.RelayServerFrame
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.sync.WatchPartyRoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Live playback sync command received from a remote Watch Party v2 peer. */
sealed interface WatchPartySyncCommand {
    data class Play(val positionMs: Long, val fromPeerId: String) : WatchPartySyncCommand
    data class Pause(val positionMs: Long, val fromPeerId: String) : WatchPartySyncCommand
    data class Seek(val positionMs: Long, val fromPeerId: String) : WatchPartySyncCommand
    data class LoadMedia(val descriptor: MediaDescriptor, val positionMs: Long, val fromPeerId: String) : WatchPartySyncCommand
}

/**
 * Process-scoped Watch Party v2 coordinator hoisted above [de.faserf.cinema.ui.WatchPartyV2Sheet]
 * so closing the modal dialog NEVER disconnects the room or interrupts playback sync.
 */
object WatchPartySessionCoordinator {
    const val PUBLIC_RELAY_URL = RelayProtocolV2.PUBLIC_RELAY_URL

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var collectorJob: Job? = null
    private var activeClient: WatchPartyRelayV2Client? = null

    val peerId: String = "peer-${UUID.randomUUID().toString().take(8)}"

    private val _roomState = MutableStateFlow<WatchPartyRoomState?>(null)
    val roomState: StateFlow<WatchPartyRoomState?> = _roomState.asStateFlow()

    private val _statusText = MutableStateFlow<String?>(null)
    val statusText: StateFlow<String?> = _statusText.asStateFlow()

    private val _chatFeed = MutableStateFlow<List<String>>(emptyList())
    val chatFeed: StateFlow<List<String>> = _chatFeed.asStateFlow()

    private val _syncCommands = MutableSharedFlow<WatchPartySyncCommand>(extraBufferCapacity = 32)
    val syncCommands: SharedFlow<WatchPartySyncCommand> = _syncCommands.asSharedFlow()

    val isConnected: Boolean get() = activeClient != null

    fun createRoom(relayUrl: String, displayName: String, roomCode: String = "", locked: Boolean = false): String {
        val client = connectNewClient(relayUrl, displayName)
        val sid = client.create(
            sessionId = roomCode.ifBlank { WatchPartyRelayV2Client.generateRoomCode() },
            locked = locked,
        )
        _statusText.value = "Creating room $sid…"
        return sid
    }

    fun joinRoom(relayUrl: String, displayName: String, roomCode: String): Boolean {
        val client = connectNewClient(relayUrl, displayName)
        val ok = client.join(roomCode)
        _statusText.value = "Joining $roomCode…"
        return ok
    }

    fun resumeRoom(sessionId: String, reconnectToken: String? = null): Boolean {
        val client = activeClient ?: return false
        val token = reconnectToken ?: client.lastReconnectToken ?: return false
        return client.resume(sessionId, token)
    }

    fun leaveRoom() {
        activeClient?.leave()
        activeClient?.disconnect()
        collectorJob?.cancel()
        collectorJob = null
        activeClient = null
        _roomState.value = null
        _statusText.value = "Left room"
    }

    fun endSession() {
        activeClient?.endSession()
        leaveRoom()
    }

    fun transferHost(targetPeerId: String): Boolean = activeClient?.transferHost(targetPeerId) == true

    fun setRoomLocked(locked: Boolean): Boolean =
        activeClient?.broadcast(JSONObject().put("roomLock", locked)) == true

    fun sendChat(displayName: String, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val ok = activeClient?.broadcast(
            JSONObject()
                .put("kind", "chat")
                .put("displayName", displayName)
                .put("text", clean)
                .put("timestampMs", System.currentTimeMillis()),
        ) == true
        if (ok) _chatFeed.value = (_chatFeed.value + "$displayName: $clean").takeLast(20)
        return ok
    }

    fun broadcastPlay(positionMs: Long): Boolean =
        activeClient?.broadcast(JSONObject().put("kind", "playback").put("action", "play").put("positionMs", positionMs)) == true

    fun broadcastPause(positionMs: Long): Boolean =
        activeClient?.broadcast(JSONObject().put("kind", "playback").put("action", "pause").put("positionMs", positionMs)) == true

    fun broadcastSeek(positionMs: Long): Boolean =
        activeClient?.broadcast(JSONObject().put("kind", "playback").put("action", "seek").put("positionMs", positionMs)) == true

    fun broadcastLoadMedia(descriptor: MediaDescriptor, positionMs: Long = 0L): Boolean =
        activeClient?.broadcast(
            JSONObject()
                .put("kind", "playback")
                .put("action", "load")
                .put("positionMs", positionMs)
                .put("media", descriptor.toJson()),
        ) == true

    private fun connectNewClient(relayUrl: String, displayName: String): WatchPartyRelayV2Client {
        collectorJob?.cancel()
        activeClient?.disconnect()
        val cfg = WatchPartyRelayConfig(
            relayBaseUrl = relayUrl.trim().ifBlank { PUBLIC_RELAY_URL },
            peerId = peerId,
            displayName = displayName.trim().ifBlank { "Viewer" },
            maxPeers = RelayProtocolV2.MAX_ROOM_SIZE,
        )
        val client = WatchPartyRelayV2Client(cfg)
        activeClient = client
        collectorJob = scope.launch {
            client.roomState.collect { _roomState.value = it }
        }
        scope.launch {
            client.frames.collect { frame ->
                if (activeClient !== client) return@collect
                handleFrame(frame)
            }
        }
        client.connect()
        return client
    }

    private fun handleFrame(frame: RelayServerFrame) {
        when (frame) {
            is RelayServerFrame.Connected -> _statusText.value = "Connected to relay"
            is RelayServerFrame.Created -> _statusText.value = "Hosted room ${frame.sessionId} (${frame.peers.size}/${RelayProtocolV2.MAX_ROOM_SIZE})"
            is RelayServerFrame.Joined -> _statusText.value = "Joined room ${frame.sessionId} (${frame.peers.size}/${RelayProtocolV2.MAX_ROOM_SIZE})"
            is RelayServerFrame.Resumed -> _statusText.value = "Resumed room ${frame.sessionId}"
            is RelayServerFrame.PeerJoined -> _statusText.value = "${frame.peer.displayName} joined"
            is RelayServerFrame.PeerLeft -> _statusText.value = "Peer left"
            is RelayServerFrame.HostChanged -> _statusText.value = "Host transferred to ${frame.hostPeerId}"
            is RelayServerFrame.HostTransferEligibility -> Unit
            is RelayServerFrame.Error -> _statusText.value = "Relay error (${frame.code}): ${frame.message}"
            is RelayServerFrame.Left -> { _roomState.value = null; _statusText.value = "Left room" }
            is RelayServerFrame.Ended -> { _roomState.value = null; _statusText.value = "Session ended by host" }
            is RelayServerFrame.Disconnected -> _statusText.value = "Disconnected (${frame.reason})"
            is RelayServerFrame.Pong -> Unit
            is RelayServerFrame.Message -> {
                if (frame.fromPeerId == peerId) return
                val payload = frame.payload
                when (payload.optString("kind")) {
                    "chat" -> {
                        val sender = payload.optString("displayName").ifBlank { frame.fromPeerId }
                        val text = payload.optString("text")
                        if (text.isNotBlank()) _chatFeed.value = (_chatFeed.value + "$sender: $text").takeLast(20)
                    }
                    "playback" -> {
                        val posMs = payload.optLong("positionMs", 0L).coerceAtLeast(0L)
                        when (payload.optString("action")) {
                            "play" -> _syncCommands.tryEmit(WatchPartySyncCommand.Play(posMs, frame.fromPeerId))
                            "pause" -> _syncCommands.tryEmit(WatchPartySyncCommand.Pause(posMs, frame.fromPeerId))
                            "seek" -> _syncCommands.tryEmit(WatchPartySyncCommand.Seek(posMs, frame.fromPeerId))
                            "load" -> MediaDescriptor.fromJson(payload.optJSONObject("media"))?.let {
                                _syncCommands.tryEmit(WatchPartySyncCommand.LoadMedia(it, posMs, frame.fromPeerId))
                            }
                        }
                    }
                }
            }
        }
    }
}
