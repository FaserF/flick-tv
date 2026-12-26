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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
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
    val sudokuVersion: Int = 0,
    val scoreboardVersion: Int = 0,
    val digitalVersion: Int = 0,
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
)

/**
 * 5-digit Hub WebSocket room client handling host/join/leave/broadcast lifecycle.
 */
internal class NexScoreRoomClient(
    private val okHttpClient: OkHttpClient,
    private val hubWsUrlProvider: () -> String,
    private val onRoomState: (NexScoreRoomState) -> Unit,
    private val onStatusMessage: (String) -> Unit,
) {
    private var webSocket: WebSocket? = null
    private var currentRoom: NexScoreRoomState = NexScoreRoomState()

    fun generateRoomCode(seed: Long? = null): String {
        val rng = if (seed != null) Random(seed) else Random.Default
        return rng.nextInt(10000, 100000).toString()
    }

    fun isValidRoomCode(code: String): Boolean = ROOM_CODE_REGEX.matches(code.trim())

    fun hostRoom(wsUrlOverride: String = ""): String {
        val code = generateRoomCode()
        connect(code, isHost = true, wsUrlOverride = wsUrlOverride)
        return code
    }

    fun joinRoom(code: String, wsUrlOverride: String = ""): Boolean {
        val clean = code.trim()
        if (!isValidRoomCode(clean)) {
            onStatusMessage("Enter a valid 5-digit room code")
            return false
        }
        connect(clean, isHost = false, wsUrlOverride = wsUrlOverride)
        return true
    }

    private fun connect(code: String, isHost: Boolean, wsUrlOverride: String) {
        leaveRoom()
        val url = wsUrlOverride.trim().ifBlank { hubWsUrlProvider().trim() }
        if (url.isBlank()) {
            update(
                NexScoreRoomState(
                    roomCode = code,
                    status = if (isHost) RoomConnectionStatus.HOSTING else RoomConnectionStatus.CONNECTED,
                    isHost = isHost,
                    lastEvent = "Local room ready (configure Hub WS URL for remote sync)",
                ),
            )
            return
        }
        val endpoint = url.trimEnd('/') + "/ws/nexscore/$code"
        update(NexScoreRoomState(code, RoomConnectionStatus.CONNECTING, isHost, endpoint))
        val req = Request.Builder().url(endpoint).build()
        webSocket = okHttpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val msg = JSONObject().put("type", if (isHost) "host" else "join").put("room", code)
                webSocket.send(msg.toString())
                update(
                    currentRoom.copy(
                        status = if (isHost) RoomConnectionStatus.HOSTING else RoomConnectionStatus.CONNECTED,
                        lastEvent = "Connected to $code",
                    ),
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                update(currentRoom.copy(lastEvent = text.take(120)))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                update(currentRoom.copy(status = RoomConnectionStatus.ERROR, lastEvent = t.message ?: "Connection failed"))
            }
        })
    }

    fun leaveRoom() {
        webSocket?.close(1000, "bye")
        webSocket = null
        update(NexScoreRoomState())
    }

    fun broadcast(type: String, payload: JSONObject) {
        val code = currentRoom.roomCode
        if (code.isBlank()) return
        webSocket?.send(JSONObject().put("type", type).put("room", code).put("payload", payload).toString())
    }

    private fun update(next: NexScoreRoomState) {
        currentRoom = next
        onRoomState(next)
    }

    companion object {
        private val ROOM_CODE_REGEX = Regex("^\\d{5}$")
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
        }
    }

    fun load(file: File?): NexScoreBackup? {
        if (file == null || !file.isFile) return null
        return runCatching { NexScoreJsonCodec.decodeBackup(file.readText(Charsets.UTF_8)) }.getOrNull()
    }
}
