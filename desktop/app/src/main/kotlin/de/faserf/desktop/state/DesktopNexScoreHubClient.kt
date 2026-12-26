// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.sudoku.SudokuMultiplayerEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Manages Hub multiplayer room REST/WS lifecycle, `state_updated`, `sudoku_cell_claim`, and `gamification_awards`. */
internal class DesktopNexScoreHubClient(
    private val http: OkHttpClient,
    private val hubBaseUrlProvider: () -> String,
    private val hubTokenProvider: () -> String,
    private val _state: MutableStateFlow<DesktopNexScoreState>,
    private val engines: DesktopNexScoreEngines,
    private val sudokuMpEngine: SudokuMultiplayerEngine,
    private val activePlayerIds: () -> List<String>,
    private val playerName: (String) -> String,
    private val onScoreboardChanged: () -> Unit,
) {
    private var roomSocket: WebSocket? = null
    private val localPeerId = "desk-${UUID.randomUUID().toString().take(8)}"

    fun hostHubRoom(gameType: String, hostName: String): Boolean {
        val body = JSONObject().put("game_type", gameType).put("host_name", hostName).put("host_id", localPeerId)
        val req = buildAuthorizedPost("/api/v1/nexscore/rooms", body)
            ?: return false.also { _state.update { it.copy(hubStatus = "Configure Hub URL in Settings") } }
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) { _state.update { it.copy(hubStatus = "Host failed: HTTP ${resp.code}") }; return false }
                val code = JSONObject(resp.body?.string().orEmpty()).optJSONObject("room")?.optString("code").orEmpty()
                if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Invalid room code returned") }; return false }
                connectHubRoom(code, hostName, isHost = true)
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Host room failed" }
            _state.update { it.copy(hubStatus = "Error: ${ex.message}") }
            false
        }
    }

    fun joinHubRoom(rawCode: String, playerName: String): Boolean {
        val code = rawCode.trim()
        if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Room code must be 5 digits") }; return false }
        val body = JSONObject().put("player_name", playerName).put("player_id", localPeerId)
        val req = buildAuthorizedPost("/api/v1/nexscore/rooms/$code/join", body)
            ?: return false.also { _state.update { it.copy(hubRoomCode = code, hubStatus = "Configure Hub URL in Settings") } }
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) { _state.update { it.copy(hubStatus = "Join failed: HTTP ${resp.code}") }; return false }
                connectHubRoom(code, playerName, isHost = false)
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Join room failed" }
            _state.update { it.copy(hubStatus = "Error: ${ex.message}") }
            false
        }
    }

    fun connectHubRoom(rawCode: String, peerName: String = "Desktop", isHost: Boolean = false): Boolean {
        val code = rawCode.trim()
        if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Room code must be 5 digits") }; return false }
        val configuredWs = _state.value.hubOptions.hubWsUrl.trim().trimEnd('/')
        val wsBase = configuredWs.ifEmpty {
            hubBaseUrlProvider().trim().trimEnd('/')
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
        }.ifEmpty {
            _state.update { it.copy(hubRoomCode = code, hubConnected = false, hubStatus = "Configure Hub URL in Settings") }
            return false
        }
        disconnectHubRoom()
        val qName = URLEncoder.encode(peerName, StandardCharsets.UTF_8)
        val req = Request.Builder().url("$wsBase/api/v1/nexscore/rooms/$code/ws?player_name=$qName&player_id=$localPeerId")
            .apply { hubTokenProvider().takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        _state.update { it.copy(hubRoomCode = code, hubIsHost = isHost, hubStatus = "Connecting to $code...") }
        roomSocket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _state.update { it.copy(hubConnected = true, hubStatus = "Connected to room $code") }
            }
            override fun onMessage(webSocket: WebSocket, text: String) = handleHubMessage(text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _state.update { it.copy(hubConnected = false, hubStatus = "Error: ${t.message ?: "offline"}") }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _state.update { it.copy(hubConnected = false, hubStatus = "Disconnected") }
            }
        })
        return true
    }

    fun sendHubStateUpdate(patch: JSONObject, replace: Boolean = false): Boolean =
        roomSocket?.send(
            JSONObject().put("type", "state_update").put("game_id", _state.value.selectedScoreboardId)
                .put("state", patch).put("replace", replace).toString(),
        ) ?: false

    fun sendSudokuCellClaim(row: Int, col: Int, value: Int): Boolean =
        roomSocket?.send(
            JSONObject().put("type", "sudoku_cell_claim").put("row", row).put("col", col).put("value", value).toString(),
        ) ?: false

    fun broadcastCurrentScoreboard() {
        val s = _state.value
        if (s.hubConnected && s.hubOptions.enableMultiplayerSync) {
            sendHubStateUpdate(engines.serializeScoreboardState(s.selectedScoreboardId))
        }
    }

    fun handleHubMessage(raw: String) {
        try {
            val msg = JSONObject(raw)
            when (msg.optString("type").lowercase()) {
                "room_snapshot" -> {
                    val room = msg.optJSONObject("room") ?: return
                    val peersArr = room.optJSONArray("players") ?: JSONArray()
                    val peers = (0 until peersArr.length()).mapNotNull { peersArr.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
                    val st = room.optJSONObject("state") ?: JSONObject()
                    val gameId = room.optString("game_id", room.optString("game_type", _state.value.selectedScoreboardId))
                    if (st.length() > 0 && engines.applyRemoteState(gameId, st)) onScoreboardChanged()
                    _state.update { it.copy(hubPeers = peers, hubRemoteStateJson = st.toString(), hubLastEvent = "Snapshot received (${peers.size} peers)") }
                }
                "state_updated", "state_update" -> msg.optJSONObject("state")?.let { st ->
                    val gameId = msg.optString("game_id", st.optString("game", _state.value.selectedScoreboardId))
                    if (engines.applyRemoteState(gameId, st)) onScoreboardChanged()
                    _state.update { it.copy(hubRemoteStateJson = st.toString(), hubLastEvent = "State updated by ${msg.optString("sender_id", "peer")}") }
                }
                "sudoku_cell_claim" -> {
                    val mp = _state.value.sudokuMultiplayerState
                    val r = msg.optInt("row", -1); val c = msg.optInt("col", -1); val v = msg.optInt("value", 0)
                    val pid = msg.optString("player_id")
                    if (mp != null && r >= 0 && c >= 0 && v > 0 && pid.isNotBlank() && mp.players.any { it.playerId == pid }) {
                        _state.update { it.copy(sudokuMultiplayerState = sudokuMpEngine.placeMove(mp, pid, r, c, v), hubLastEvent = "Sudoku claim r${r + 1}c${c + 1}=$v") }
                    }
                }
                "gamification_awards" -> {
                    val awards = msg.optJSONObject("awards_by_player") ?: return
                    val firstKey = awards.keys().asSequence().firstOrNull() ?: return
                    val a = awards.optJSONObject(firstKey) ?: return
                    _state.update {
                        it.copy(
                            activeAwardPopup = NexScoreAwardPopup(
                                sessionId = msg.optString("session_id"),
                                playerName = playerName(firstKey),
                                xpEarned = a.optInt("xp_awarded", a.optInt("xp_earned", 0)),
                                leveledUp = a.optBoolean("leveled_up", false),
                                newLevel = a.optInt("new_level", 1),
                            ),
                            hubLastEvent = "Gamification awards received",
                        )
                    }
                }
                "player_joined" -> {
                    val n = msg.optJSONObject("player")?.optString("name").orEmpty().ifBlank { "Player" }
                    _state.update { it.copy(hubPeers = (it.hubPeers + n).distinct(), hubLastEvent = "$n joined") }
                }
                "player_left" -> {
                    val n = msg.optJSONObject("player")?.optString("name").orEmpty()
                    _state.update { it.copy(hubPeers = it.hubPeers.filterNot { p -> p == n }, hubLastEvent = "$n left") }
                }
                else -> _state.update { it.copy(hubLastEvent = msg.optString("type", "event")) }
            }
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Invalid Hub WS payload" }
        }
    }

    fun buildAuthorizedPost(path: String, body: JSONObject): Request? {
        val base = hubBaseUrlProvider().trim().trimEnd('/').ifEmpty { return null }
        return Request.Builder().url("$base$path").post(body.toString().toRequestBody(JSON_MEDIA))
            .apply { hubTokenProvider().takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
    }

    fun disconnectHubRoom() {
        roomSocket?.close(1000, "User disconnect")
        roomSocket = null
        _state.update { it.copy(hubConnected = false, hubIsHost = false, hubPeers = emptyList(), hubStatus = "Disconnected") }
    }

    companion object {
        private const val TAG = "DesktopNexScoreHub"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val ROOM_CODE_REGEX = Regex("^\\d{5}$")
    }
}
