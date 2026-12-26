// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.util.Log
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import kotlin.random.Random

/**
 * 5-digit Hub REST + WebSocket room client matching `/api/v1/nexscore/rooms`:
 * - Bearer auth header on HTTP calls and Bearer + `?token=` on WebSocket upgrade
 * - `GET /rooms`, `POST /rooms`, `DELETE /rooms/{code}`, `POST /rooms/{code}/join`
 * - WS events: `room_snapshot`, `state_updated`, `sudoku_cell_claim`, `gamification_awards`
 */
internal class NexScoreRoomClient(
    private val okHttpClient: OkHttpClient,
    private val hubWsUrlProvider: () -> String,
    private val authTokenProvider: () -> String = { "" },
    private val trustedAuthOriginProvider: () -> String = hubWsUrlProvider,
    private val syncEnabledProvider: () -> Boolean = { true },
    private val onRoomState: (NexScoreRoomState) -> Unit,
    private val onStatusMessage: (String) -> Unit,
    private val onRemoteState: (JSONObject, String) -> Unit = { _, _ -> },
    private val onSudokuCellClaim: (Int, Int, Int, String, Boolean) -> Unit = { _, _, _, _, _ -> },
    private val onGamificationAwards: (JSONObject) -> Unit = {},
) {
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var currentRoom: NexScoreRoomState = NexScoreRoomState()

    fun generateRoomCode(seed: Long? = null): String {
        val rng = if (seed != null) Random(seed) else Random.Default
        return rng.nextInt(10000, 100000).toString()
    }

    fun isValidRoomCode(code: String): Boolean = ROOM_CODE_REGEX.matches(code.trim())

    private fun shouldAttachAuth(targetUrl: String): Boolean {
        val trustedRaw = trustedAuthOriginProvider().trim()
        if (trustedRaw.isBlank()) return false
        val targetOrigin = extractOrigin(toHttpBase(targetUrl)) ?: return false
        val trustedOrigin = extractOrigin(toHttpBase(trustedRaw)) ?: return false
        return targetOrigin == trustedOrigin
    }

    private fun Request.Builder.withAuth(targetUrl: String): Request.Builder {
        val tok = authTokenProvider().trim()
        if (tok.isNotBlank() && shouldAttachAuth(targetUrl)) header("Authorization", "Bearer $tok")
        return this
    }

    fun buildWsUrl(wsBase: String, code: String, playerName: String, playerId: String): String {
        val qName = URLEncoder.encode(playerName, "UTF-8")
        val qId = URLEncoder.encode(playerId, "UTF-8")
        val tok = authTokenProvider().trim()
        val tokSuffix = if (tok.isNotBlank() && shouldAttachAuth(wsBase)) "&token=${URLEncoder.encode(tok, "UTF-8")}" else ""
        return "$wsBase/api/v1/nexscore/rooms/$code/ws?player_name=$qName&player_id=$qId$tokSuffix"
    }

    fun hostRoom(
        wsUrlOverride: String = "",
        gameType: String = "generic",
        hostName: String = "Android Host",
        hostId: String = "android_host",
        initialState: JSONObject = JSONObject(),
    ): String {
        val baseInput = wsUrlOverride.trim().ifBlank { hubWsUrlProvider().trim() }
        val localCode = generateRoomCode()
        if (!syncEnabledProvider() || baseInput.isBlank()) {
            leaveRoom()
            val msg = if (!syncEnabledProvider()) {
                "Multiplayer sync disabled in plugin options (local room)"
            } else {
                "Local room ready (configure Hub URL for remote sync)"
            }
            update(
                NexScoreRoomState(
                    roomCode = localCode,
                    status = RoomConnectionStatus.HOSTING,
                    isHost = true,
                    peers = listOf(hostName),
                    lastEvent = msg,
                ),
            )
            return localCode
        }
        leaveRoom()
        val httpBase = toHttpBase(baseInput)
        val wsBase = toWsBase(baseInput)
        update(
            NexScoreRoomState(
                roomCode = localCode,
                status = RoomConnectionStatus.CONNECTING,
                isHost = true,
                hubWsUrl = "$wsBase/api/v1/nexscore/rooms",
                lastEvent = "Creating room on Hub…",
            ),
        )
        val bodyJson = JSONObject()
            .put("game_type", gameType)
            .put("host_name", hostName)
            .put("host_id", hostId)
            .put("initial_state", initialState)
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/rooms")
            .withAuth(httpBase)
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "Host room failed: ${e.message}")
                update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = "Host failed: ${e.message ?: "network error"}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val code = runCatching {
                        JSONObject(raw).optJSONObject("room")?.optString("code").orEmpty()
                    }.getOrDefault("")
                    if (resp.isSuccessful && isValidRoomCode(code)) {
                        openWebSocket(code, isHost = true, wsBase = wsBase, playerName = hostName, playerId = hostId)
                    } else {
                        update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = "Hub room create HTTP ${resp.code}"))
                    }
                }
            }
        })
        return localCode
    }

    fun joinRoom(
        code: String,
        wsUrlOverride: String = "",
        playerName: String = "Android Player",
        playerId: String = "android_player",
    ): Boolean {
        val clean = code.trim()
        if (!isValidRoomCode(clean)) {
            onStatusMessage("Enter a valid 5-digit room code")
            return false
        }
        val baseInput = wsUrlOverride.trim().ifBlank { hubWsUrlProvider().trim() }
        leaveRoom()
        if (!syncEnabledProvider() || baseInput.isBlank()) {
            update(
                NexScoreRoomState(
                    roomCode = clean,
                    status = RoomConnectionStatus.CONNECTED,
                    isHost = false,
                    peers = listOf(playerName),
                    lastEvent = "Local room ready (configure Hub URL for remote sync)",
                ),
            )
            return true
        }
        val httpBase = toHttpBase(baseInput)
        val wsBase = toWsBase(baseInput)
        update(
            NexScoreRoomState(
                roomCode = clean,
                status = RoomConnectionStatus.CONNECTING,
                isHost = false,
                hubWsUrl = "$wsBase/api/v1/nexscore/rooms/$clean/ws",
                lastEvent = "Joining room $clean…",
            ),
        )
        val bodyJson = JSONObject()
            .put("player_name", playerName)
            .put("player_id", playerId)
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/rooms/$clean/join")
            .withAuth(httpBase)
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "Join room failed: ${e.message}")
                update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = "Join failed: ${e.message ?: "network error"}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        openWebSocket(clean, isHost = false, wsBase = wsBase, playerName = playerName, playerId = playerId)
                    } else {
                        update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = "Hub join HTTP ${resp.code}"))
                    }
                }
            }
        })
        return true
    }

    fun listRooms(onResult: (List<String>) -> Unit) {
        val baseInput = hubWsUrlProvider().trim()
        if (!syncEnabledProvider() || baseInput.isBlank()) {
            onResult(emptyList())
            return
        }
        val httpBase = toHttpBase(baseInput)
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/rooms")
            .withAuth(httpBase)
            .get()
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "List rooms failed: ${e.message}")
                onResult(emptyList())
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val arr = runCatching {
                        JSONObject(resp.body?.string().orEmpty()).optJSONArray("rooms")
                    }.getOrNull() ?: JSONArray()
                    val codes = buildList {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.optString("code")?.takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    onResult(codes)
                }
            }
        })
    }

    fun deleteActiveRoom() {
        val code = currentRoom.roomCode
        val baseInput = hubWsUrlProvider().trim()
        if (code.isNotBlank() && currentRoom.isHost && syncEnabledProvider() && baseInput.isNotBlank()) {
            val httpBase = toHttpBase(baseInput)
            val req = Request.Builder()
                .url("$httpBase/api/v1/nexscore/rooms/$code")
                .withAuth(httpBase)
                .delete()
                .build()
            okHttpClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    Log.w(TAG, "Delete room $code failed: ${e.message}")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                }
            })
        }
        leaveRoom()
    }

    private fun openWebSocket(code: String, isHost: Boolean, wsBase: String, playerName: String, playerId: String) {
        val endpoint = buildWsUrl(wsBase, code, playerName, playerId)
        update(currentRoom.copy(roomCode = code, hubWsUrl = endpoint, status = RoomConnectionStatus.CONNECTING))
        val req = Request.Builder().url(endpoint).withAuth(wsBase).build()
        webSocket = okHttpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                update(
                    currentRoom.copy(
                        roomCode = code,
                        status = if (isHost) RoomConnectionStatus.HOSTING else RoomConnectionStatus.CONNECTED,
                        lastEvent = "Connected to room $code",
                    ),
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket failure in room $code: ${t.message}")
                update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = t.message ?: "WebSocket connection failed"))
            }
        })
    }

    internal fun handleIncomingMessage(text: String) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: run {
            update(currentRoom.copy(lastEvent = text.take(120)))
            return
        }
        when (json.optString("type").lowercase()) {
            "room_snapshot" -> {
                val roomObj = json.optJSONObject("room")
                val peers = parsePeers(roomObj?.optJSONArray("players"))
                val remoteState = roomObj?.optJSONObject("state")
                val gameId = roomObj?.optString("game_id").orEmpty()
                val version = roomObj?.optInt("version", 0) ?: 0
                update(
                    currentRoom.copy(
                        peers = peers,
                        remoteGameId = gameId,
                        remoteVersion = version,
                        lastEvent = "Synced snapshot (${peers.size} players)",
                        remoteStateJson = remoteState?.toString().orEmpty(),
                    ),
                )
                if (remoteState != null && remoteState.length() > 0) onRemoteState(remoteState, gameId)
            }
            "player_joined" -> {
                val name = json.optJSONObject("player")?.optString("name").orEmpty().ifBlank { "Player" }
                update(currentRoom.copy(peers = (currentRoom.peers + name).distinct(), lastEvent = "$name joined"))
            }
            "player_left" -> {
                val name = json.optJSONObject("player")?.optString("name").orEmpty()
                val peers = if (name.isNotBlank()) currentRoom.peers - name else currentRoom.peers
                update(currentRoom.copy(peers = peers, lastEvent = "$name left"))
            }
            "state_updated", "state_update" -> {
                val remoteState = json.optJSONObject("state") ?: json.optJSONObject("payload")
                val gameId = json.optString("game_id", currentRoom.remoteGameId)
                val version = json.optInt("version", currentRoom.remoteVersion + 1)
                if (remoteState != null) {
                    update(
                        currentRoom.copy(
                            remoteGameId = gameId,
                            remoteVersion = version,
                            lastEvent = "Remote update ($gameId v$version)",
                            remoteStateJson = remoteState.toString(),
                        ),
                    )
                    onRemoteState(remoteState, gameId)
                }
            }
            "sudoku_cell_claim" -> {
                val row = json.optInt("row", -1)
                val col = json.optInt("col", -1)
                val value = json.optInt("value", 0)
                val pid = json.optString("player_id")
                val release = json.optBoolean("release", false)
                if (row >= 0 && col >= 0 && pid.isNotBlank()) {
                    val key = row * 9 + col
                    val claims = if (release) currentRoom.remoteCellClaims - key else currentRoom.remoteCellClaims + (key to pid)
                    update(currentRoom.copy(remoteCellClaims = claims, lastEvent = "Cell ($row,$col) claimed by $pid"))
                    onSudokuCellClaim(row, col, value, pid, release)
                }
            }
            "gamification_awards" -> {
                val awards = json.optJSONObject("awards_by_player")
                if (awards != null) {
                    update(currentRoom.copy(lastEvent = "XP & achievements synced"))
                    onGamificationAwards(awards)
                }
            }
            "pong" -> Unit
            else -> update(currentRoom.copy(lastEvent = text.take(120)))
        }
    }

    private fun parsePeers(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                if (name.isNotBlank()) add(name)
            }
        }
    }

    fun leaveRoom() {
        webSocket?.close(1000, "bye")
        webSocket = null
        update(NexScoreRoomState())
    }

    fun broadcastState(statePayload: JSONObject, gameId: String? = null, replace: Boolean = false) {
        if (currentRoom.roomCode.isBlank()) return
        val frame = JSONObject()
            .put("type", "state_update")
            .put("state", statePayload)
            .put("version", currentRoom.remoteVersion + 1)
            .put("replace", replace)
        if (!gameId.isNullOrBlank()) frame.put("game_id", gameId)
        webSocket?.send(frame.toString())
    }

    fun sendSudokuCellClaim(row: Int, col: Int, value: Int, release: Boolean = false) {
        if (currentRoom.roomCode.isBlank()) return
        val frame = JSONObject()
            .put("type", "sudoku_cell_claim")
            .put("cell", row * 9 + col)
            .put("row", row)
            .put("col", col)
            .put("value", value)
            .put("release", release)
        webSocket?.send(frame.toString())
    }

    fun sendSessionEndedEvent(payload: JSONObject) {
        if (currentRoom.roomCode.isBlank()) return
        val frame = JSONObject()
            .put("type", "event")
            .put("event", "session_ended")
            .put("payload", payload)
        webSocket?.send(frame.toString())
    }

    private fun update(next: NexScoreRoomState) {
        currentRoom = next
        onRoomState(next)
    }

    companion object {
        private const val TAG = "NexScoreRoomClient"
        private val ROOM_CODE_REGEX = Regex("^\\d{5}$")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun normalizeBase(raw: String): String =
            raw.trim()
                .trimEnd('/')
                .replace(Regex("/api/v1/nexscore.*$"), "")
                .replace(Regex("/ws/nexscore.*$"), "")

        internal fun extractOrigin(raw: String): String? = runCatching {
            val uri = java.net.URI(raw.trim())
            val scheme = uri.scheme?.lowercase() ?: return@runCatching null
            val host = uri.host?.lowercase() ?: return@runCatching null
            val defaultPort = when (scheme) { "https", "wss" -> 443; "http", "ws" -> 80; else -> -1 }
            val port = if (uri.port > 0) uri.port else defaultPort
            if (port > 0 && port != defaultPort) "$scheme://$host:$port" else "$scheme://$host"
        }.getOrNull()

        internal fun toHttpBase(raw: String): String {
            val base = normalizeBase(raw)
            return when {
                base.startsWith("wss://", ignoreCase = true) -> "https://" + base.drop(6)
                base.startsWith("ws://", ignoreCase = true) -> "http://" + base.drop(5)
                base.startsWith("http://", ignoreCase = true) || base.startsWith("https://", ignoreCase = true) -> base
                else -> "https://$base"
            }
        }

        internal fun toWsBase(raw: String): String {
            val base = normalizeBase(raw)
            return when {
                base.startsWith("https://", ignoreCase = true) -> "wss://" + base.drop(8)
                base.startsWith("http://", ignoreCase = true) -> "ws://" + base.drop(7)
                base.startsWith("ws://", ignoreCase = true) || base.startsWith("wss://", ignoreCase = true) -> base
                else -> "wss://$base"
            }
        }
    }
}
