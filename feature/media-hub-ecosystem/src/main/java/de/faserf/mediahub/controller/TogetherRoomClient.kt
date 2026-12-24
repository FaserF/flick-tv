package de.faserf.mediahub.controller

import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TogetherSyncEvent(
    val roomId: String,
    val trackId: String,
    val positionMs: Long,
    val playing: Boolean,
    val serverTsMs: Long,
    val memberCount: Int,
)

/**
 * WebSocket client connecting to Media Hub `/api/ws/together/{room_id}` for
 * synchronized group listening with RTT-aware drift updates and reactions.
 */
class TogetherRoomClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val onSync: (TogetherSyncEvent) -> Unit,
    private val onReaction: (String) -> Unit = {},
    private val httpClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 0)
        .newBuilder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build(),
) {
    private val _activeRoomId = MutableStateFlow("")
    val activeRoomId: StateFlow<String> = _activeRoomId.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    fun connect(roomId: String) {
        val cleanId = roomId.trim().uppercase()
        val base = baseUrlProvider().trim().trimEnd('/')
        if (cleanId.isBlank() || base.isBlank()) return
        disconnect()
        val wsBase = when {
            base.startsWith("https://") -> "wss://${base.removePrefix("https://")}"
            base.startsWith("http://") -> "ws://${base.removePrefix("http://")}"
            else -> return
        }
        val reqBuilder = Request.Builder().url("$wsBase/api/ws/together/$cleanId")
        val token = tokenProvider().trim()
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        _activeRoomId.value = cleanId
        webSocket = httpClient.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(ws: WebSocket, response: Response) {
                    _connected.value = true
                }

                override fun onMessage(ws: WebSocket, text: String) {
                    runCatching {
                        val json = JSONObject(text)
                        when (json.optString("type")) {
                            "sync", "state" -> {
                                val room = json.optJSONObject("room") ?: return
                                onSync(
                                    TogetherSyncEvent(
                                        roomId = room.optString("room_id", cleanId),
                                        trackId = room.optString("track_id"),
                                        positionMs = (room.optDouble("position_sec", 0.0) * 1000.0).toLong().coerceAtLeast(0L),
                                        playing = room.optBoolean("playing", false),
                                        serverTsMs = room.optLong("server_ts_ms", System.currentTimeMillis()),
                                        memberCount = room.optInt("participant_count", 1),
                                    ),
                                )
                            }
                            "react" -> {
                                val emoji = json.optJSONObject("event")?.optString("emoji").orEmpty()
                                if (emoji.isNotBlank()) onReaction(emoji)
                            }
                        }
                    }.onFailure { FaserfLogger.w(TAG, "Failed to parse together WS frame", it) }
                }

                override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                    FaserfLogger.w(TAG, "Together WS failed for room $cleanId", t)
                    _connected.value = false
                }

                override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                    _connected.value = false
                }
            },
        )
    }

    fun sendSync(trackId: String, positionMs: Long, playing: Boolean) {
        val ws = webSocket ?: return
        val payload = JSONObject()
            .put("action", "sync")
            .put("track_id", trackId)
            .put("position_sec", positionMs.coerceAtLeast(0L) / 1000.0)
            .put("playing", playing)
            .toString()
        ws.send(payload)
    }

    fun sendReaction(emoji: String, userId: String = "guest") {
        val ws = webSocket ?: return
        val payload = JSONObject()
            .put("action", "react")
            .put("user_id", userId)
            .put("emoji", emoji.take(8))
            .toString()
        ws.send(payload)
    }

    fun disconnect() {
        webSocket?.close(1000, "leave_room")
        webSocket = null
        _connected.value = false
        _activeRoomId.value = ""
    }

    companion object {
        private const val TAG = "TogetherRoomClient"
    }
}
