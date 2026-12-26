// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.NexScoreBackup
import de.faserf.nexscore.core.NexScoreJsonCodec
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.decks.BuzzTapState
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.FactQuestState
import de.faserf.nexscore.decks.SipDeckFilter
import de.faserf.nexscore.decks.SipDeckState
import de.faserf.nexscore.decks.WayQuestState
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.VolleyballGameState
import de.faserf.nexscore.sudoku.SudokuBoardState
import de.faserf.nexscore.sudoku.SudokuHintResult
import de.faserf.nexscore.sudoku.SudokuStats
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
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import kotlin.random.Random

enum class NexScoreHubTab { HUB, PLAYERS, HISTORY, LEADERBOARD, ROOM }

enum class RoomConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, HOSTING, ERROR }

data class NexScoreRoomState(
    val roomCode: String = "",
    val status: RoomConnectionStatus = RoomConnectionStatus.DISCONNECTED,
    val isHost: Boolean = false,
    val hubWsUrl: String = "",
    val peers: List<String> = emptyList(),
    val lastEvent: String = "",
    val remoteStateJson: String = "",
)

data class NexScoreUiState(
    val pluginEnabled: Boolean = true,
    val activeTab: NexScoreHubTab = NexScoreHubTab.HUB,
    val activeGameId: String? = null,
    val players: List<Player> = emptyList(),
    val groups: List<PlayerGroup> = emptyList(),
    val sessions: List<GameSession> = emptyList(),
    val leaderboards: Map<String, List<LeaderboardEntry>> = emptyMap(),
    val deckLanguage: DeckLanguage = DeckLanguage.EN,
    val adultModeEnabled: Boolean = false,
    val enableTts: Boolean = true,
    val statusMessage: String = "",
    val room: NexScoreRoomState = NexScoreRoomState(),
    val volleyball: VolleyballGameState = VolleyballGameState(),
    val volleyballSignatures: List<SignaturePath> = emptyList(),
    val sipDeck: SipDeckState = SipDeckState(filter = SipDeckFilter(adultModeEnabled = false)),
    val buzzTap: BuzzTapState = BuzzTapState(adultModeEnabled = false),
    val wayQuest: WayQuestState = WayQuestState(),
    val factQuest: FactQuestState = FactQuestState(),
    val sudoku: SudokuBoardState? = null,
    val sudokuHint: SudokuHintResult? = null,
    val sudokuStats: SudokuStats = SudokuStats(),
    val sudokuCanUndo: Boolean = false,
    val sudokuCanRedo: Boolean = false,
    val sudokuTimeRemainingSec: Int = 600,
    val sudokuVersion: Int = 0,
    val scoreboardVersion: Int = 0,
    val genericTargetScore: Int = 100,
    val genericLowestWins: Boolean = false,
    val dartsBustAlert: String? = null,
    val digitalVersion: Int = 0,
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
)

/**
 * 5-digit Hub REST + WebSocket room client matching `/api/v1/nexscore/rooms`:
 * - POST `/api/v1/nexscore/rooms` to host
 * - POST `/api/v1/nexscore/rooms/{code}/join` to join
 * - WS `/api/v1/nexscore/rooms/{code}/ws` for `state_update` / `state_updated` sync
 */
internal class NexScoreRoomClient(
    private val okHttpClient: OkHttpClient,
    private val hubWsUrlProvider: () -> String,
    private val onRoomState: (NexScoreRoomState) -> Unit,
    private val onStatusMessage: (String) -> Unit,
    private val onRemoteState: (JSONObject) -> Unit = {},
) {
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var currentRoom: NexScoreRoomState = NexScoreRoomState()

    fun generateRoomCode(seed: Long? = null): String {
        val rng = if (seed != null) Random(seed) else Random.Default
        return rng.nextInt(10000, 100000).toString()
    }

    fun isValidRoomCode(code: String): Boolean = ROOM_CODE_REGEX.matches(code.trim())

    fun hostRoom(
        wsUrlOverride: String = "",
        gameType: String = "generic",
        hostName: String = "Android Host",
        hostId: String = "android_host",
        initialState: JSONObject = JSONObject(),
    ): String {
        val baseInput = wsUrlOverride.trim().ifBlank { hubWsUrlProvider().trim() }
        val localCode = generateRoomCode()
        if (baseInput.isBlank()) {
            leaveRoom()
            update(
                NexScoreRoomState(
                    roomCode = localCode,
                    status = RoomConnectionStatus.HOSTING,
                    isHost = true,
                    peers = listOf(hostName),
                    lastEvent = "Local room ready (configure Hub URL for remote sync)",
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
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                update(
                    currentRoom.copy(
                        status = RoomConnectionStatus.ERROR,
                        lastEvent = "Host failed: ${e.message ?: "network error"}",
                    ),
                )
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
                        update(
                            currentRoom.copy(
                                status = RoomConnectionStatus.ERROR,
                                lastEvent = "Hub room create HTTP ${resp.code}",
                            ),
                        )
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
        if (baseInput.isBlank()) {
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
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                update(
                    currentRoom.copy(
                        status = RoomConnectionStatus.ERROR,
                        lastEvent = "Join failed: ${e.message ?: "network error"}",
                    ),
                )
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        openWebSocket(clean, isHost = false, wsBase = wsBase, playerName = playerName, playerId = playerId)
                    } else {
                        update(
                            currentRoom.copy(
                                status = RoomConnectionStatus.ERROR,
                                lastEvent = "Hub join HTTP ${resp.code}",
                            ),
                        )
                    }
                }
            }
        })
        return true
    }

    private fun openWebSocket(code: String, isHost: Boolean, wsBase: String, playerName: String, playerId: String) {
        val qName = URLEncoder.encode(playerName, "UTF-8")
        val qId = URLEncoder.encode(playerId, "UTF-8")
        val endpoint = "$wsBase/api/v1/nexscore/rooms/$code/ws?player_name=$qName&player_id=$qId"
        update(currentRoom.copy(roomCode = code, hubWsUrl = endpoint, status = RoomConnectionStatus.CONNECTING))
        val req = Request.Builder().url(endpoint).build()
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
                update(
                    currentRoom.copy(
                        status = RoomConnectionStatus.ERROR,
                        lastEvent = t.message ?: "WebSocket connection failed",
                    ),
                )
            }
        })
    }

    private fun handleIncomingMessage(text: String) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: run {
            update(currentRoom.copy(lastEvent = text.take(120)))
            return
        }
        when (json.optString("type").lowercase()) {
            "room_snapshot" -> {
                val roomObj = json.optJSONObject("room")
                val peers = parsePeers(roomObj?.optJSONArray("players"))
                val remoteState = roomObj?.optJSONObject("state")
                update(
                    currentRoom.copy(
                        peers = peers,
                        lastEvent = "Synced snapshot (${peers.size} players)",
                        remoteStateJson = remoteState?.toString().orEmpty(),
                    ),
                )
                if (remoteState != null && remoteState.length() > 0) onRemoteState(remoteState)
            }
            "player_joined" -> {
                val name = json.optJSONObject("player")?.optString("name").orEmpty().ifBlank { "Player" }
                val peers = (currentRoom.peers + name).distinct()
                update(currentRoom.copy(peers = peers, lastEvent = "$name joined"))
            }
            "player_left" -> {
                val name = json.optJSONObject("player")?.optString("name").orEmpty()
                val peers = if (name.isNotBlank()) currentRoom.peers - name else currentRoom.peers
                update(currentRoom.copy(peers = peers, lastEvent = "$name left"))
            }
            "state_updated", "state_update" -> {
                val remoteState = json.optJSONObject("state") ?: json.optJSONObject("payload")
                if (remoteState != null) {
                    update(
                        currentRoom.copy(
                            lastEvent = "Remote state update received",
                            remoteStateJson = remoteState.toString(),
                        ),
                    )
                    onRemoteState(remoteState)
                }
            }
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

    fun broadcastState(statePayload: JSONObject, replace: Boolean = false) {
        if (currentRoom.roomCode.isBlank()) return
        val frame = JSONObject()
            .put("type", "state_update")
            .put("state", statePayload)
            .put("replace", replace)
        webSocket?.send(frame.toString())
    }

    fun broadcast(type: String, payload: JSONObject) {
        broadcastState(JSONObject().put("event", type).put("data", payload))
    }

    private fun update(next: NexScoreRoomState) {
        currentRoom = next
        onRoomState(next)
    }

    companion object {
        private val ROOM_CODE_REGEX = Regex("^\\d{5}$")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun normalizeBase(raw: String): String =
            raw.trim()
                .trimEnd('/')
                .replace(Regex("/api/v1/nexscore.*$"), "")
                .replace(Regex("/ws/nexscore.*$"), "")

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

internal object NexScorePersistence {
    fun save(file: File?, state: NexScoreUiState) {
        if (file == null) return
        runCatching {
            file.parentFile?.mkdirs()
            val backup = NexScoreBackup(
                exportedAtIso = Instant.now().toString(),
                players = state.players,
                groups = state.groups,
                sessions = state.sessions,
                leaderboards = state.leaderboards,
            )
            file.writeText(NexScoreJsonCodec.encodeBackup(backup), Charsets.UTF_8)
            statsFile(file)?.writeText(state.sudokuStats.toJson().toString(), Charsets.UTF_8)
        }
    }

    fun load(file: File?): NexScoreBackup? {
        if (file == null || !file.isFile) return null
        return runCatching { NexScoreJsonCodec.decodeBackup(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun loadSudokuStats(file: File?): SudokuStats {
        val sf = statsFile(file) ?: return SudokuStats()
        if (!sf.isFile) return SudokuStats()
        return runCatching { SudokuStats.fromJson(JSONObject(sf.readText(Charsets.UTF_8))) }.getOrDefault(SudokuStats())
    }

    private fun statsFile(file: File?): File? = file?.parentFile?.let { File(it, "${file.nameWithoutExtension}_sudoku_stats.json") }
}
