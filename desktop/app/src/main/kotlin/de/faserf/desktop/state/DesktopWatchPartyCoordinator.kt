// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.RelayServerFrame
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.sync.WatchPartyRoomState
import de.faserf.desktop.DesktopMpvHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.UUID

/**
 * Persistent Desktop Watch Party v2 coordinator surviving tab switches and wired directly
 * to [DesktopMpvHost] play/pause/seek commands.
 */
object DesktopWatchPartyCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var collectorJob: Job? = null
    private var activeClient: WatchPartyRelayV2Client? = null
    private var attachedMpvHost: DesktopMpvHost? = null

    val peerId: String = "win-${UUID.randomUUID().toString().take(8)}"

    private val _roomState = MutableStateFlow<WatchPartyRoomState?>(null)
    val roomState: StateFlow<WatchPartyRoomState?> = _roomState.asStateFlow()

    private val _status = MutableStateFlow("Ready to create or join a Watch Party v2 room")
    val status: StateFlow<String> = _status.asStateFlow()

    val isConnected: Boolean get() = activeClient != null

    fun attachPlayer(mpvHost: DesktopMpvHost) { attachedMpvHost = mpvHost }

    fun ensureConnected(relayUrl: String, displayName: String, authToken: String?, httpClient: OkHttpClient): WatchPartyRelayV2Client {
        val url = relayUrl.trim().ifBlank { RelayProtocolV2.PUBLIC_RELAY_URL }
        val existing = activeClient
        if (existing != null && existing.config.relayBaseUrl == url) return existing
        disconnect()
        val client = WatchPartyRelayV2Client(
            config = WatchPartyRelayConfig(url, peerId, displayName.ifBlank { "Windows Desktop" }, authToken?.ifBlank { null }),
            httpClient = httpClient,
        )
        activeClient = client
        collectorJob = scope.launch {
            launch { client.roomState.collect { _roomState.value = it } }
            launch { client.frames.collect(::handleFrame) }
        }
        client.connect()
        return client
    }

    fun broadcastPlayback(action: String, positionMs: Long) {
        activeClient?.broadcast(JSONObject().put("kind", "playback").put("action", action).put("positionMs", positionMs))
    }

    fun disconnect() {
        activeClient?.leave()
        activeClient?.disconnect()
        collectorJob?.cancel()
        collectorJob = null
        activeClient = null
        _roomState.value = null
        _status.value = "Disconnected"
    }

    private fun handleFrame(frame: RelayServerFrame) {
        when (frame) {
            is RelayServerFrame.Connected -> _status.value = "Connected to relay"
            is RelayServerFrame.Created -> _status.value = "Hosting room ${frame.sessionId}"
            is RelayServerFrame.Joined -> _status.value = "Joined room ${frame.sessionId}"
            is RelayServerFrame.Resumed -> _status.value = "Resumed room ${frame.sessionId}"
            is RelayServerFrame.PeerJoined -> _status.value = "${frame.peer.displayName} joined"
            is RelayServerFrame.PeerLeft -> _status.value = "Peer left"
            is RelayServerFrame.HostChanged -> _status.value = "Host changed to ${frame.hostPeerId}"
            is RelayServerFrame.Error -> _status.value = "Error (${frame.code}): ${frame.message}"
            is RelayServerFrame.Left, is RelayServerFrame.Ended -> { _roomState.value = null; _status.value = "Room closed" }
            is RelayServerFrame.Message -> {
                if (frame.fromPeerId == peerId) return
                val payload = frame.payload
                if (payload.optString("kind") != "playback") return
                val posSec = payload.optLong("positionMs", 0L).coerceAtLeast(0L) / 1000.0
                val host = attachedMpvHost ?: return
                if (!host.isInitialized) return
                when (payload.optString("action")) {
                    "play" -> { host.seek(posSec); host.setPaused(false) }
                    "pause" -> { host.seek(posSec); host.setPaused(true) }
                    "seek" -> host.seek(posSec)
                }
            }
            else -> Unit
        }
    }
}
