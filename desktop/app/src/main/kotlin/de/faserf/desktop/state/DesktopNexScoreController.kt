// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.core.GameCatalog
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.NexScoreBackup
import de.faserf.nexscore.core.NexScoreJsonCodec
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.decks.BuzzTapEngine
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DeckPlayer
import de.faserf.nexscore.decks.DeckType
import de.faserf.nexscore.decks.FactQuestEngine
import de.faserf.nexscore.decks.SipDeckEngine
import de.faserf.nexscore.decks.WayQuestEngine
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.VolleyballGameState
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuBoardState
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuShareCodec
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuVariant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

enum class NexScoreSection { CATALOG, PLAYERS, SCOREBOARDS, SUDOKU, PARTY_DECKS, DIGITAL, HUB_SYNC }

data class DesktopNexScoreState(
    val activeSection: NexScoreSection = NexScoreSection.CATALOG,
    val selectedCategory: GameCategory? = null,
    val catalog: List<GameCatalogEntry> = GameCatalog.ALL_GAMES,
    val players: List<Player> = emptyList(),
    val groups: List<PlayerGroup> = emptyList(),
    val sessions: List<GameSession> = emptyList(),
    val leaderboards: Map<String, List<LeaderboardEntry>> = emptyMap(),
    val selectedScoreboardId: String = "volleyball",
    val volleyballState: VolleyballGameState = VolleyballGameState(),
    val volleyballReportSummary: String = "",
    val activeScoreboardScores: Map<String, Int> = emptyMap(),
    val activeScoreboardSummary: String = "",
    val sudokuState: SudokuBoardState = SudokuGeneratorAndCampaign.generateCampaignLevel(1),
    val sudokuHintText: String = "",
    val sudokuShareCode: String = "",
    val selectedCampaignLevel: Int = 1,
    val activeDeckType: DeckType = DeckType.SIPDECK,
    val deckLanguage: DeckLanguage = DeckLanguage.EN,
    val deckCardTitle: String = "",
    val deckCardSubtitle: String = "",
    val deckCardCount: Int = 0,
    val deckSips: Map<String, Int> = emptyMap(),
    val selectedDigitalId: String = "wizard_digital",
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
    val digitalRound: Int = 0,
    val digitalPhase: String = "READY",
    val digitalScores: Map<String, Int> = emptyMap(),
    val hubRoomCode: String = "",
    val hubConnected: Boolean = false,
    val hubStatus: String = "Disconnected",
    val statusMessage: String = "",
)

/** Compose Desktop coordinator wrapping all `de.faserf:nexscore-core` engines and persistence. */
class DesktopNexScoreController(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val http: OkHttpClient = OkHttpClient(),
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    seed: Long = 42L,
) : Closeable {
    private val storageFile: Path = dataDir.resolve("nexscore.json")
    private val engines = DesktopNexScoreEngines(seed = seed)
    private val sipDeck by lazy { SipDeckEngine(seed = seed) }
    private val buzzTap by lazy { BuzzTapEngine(seed = seed) }
    private val wayQuest by lazy { WayQuestEngine(seed = seed) }
    private val factQuest by lazy { FactQuestEngine(seed = seed) }
    private var roomSocket: WebSocket? = null

    private val _state = MutableStateFlow(DesktopNexScoreState())
    val state: StateFlow<DesktopNexScoreState> = _state.asStateFlow()

    init {
        loadFromDisk()
        engines.initScoreboards(activePlayerIds())
        _state.update { s ->
            s.copy(volleyballState = engines.volleyball.state, sudokuShareCode = SudokuShareCodec.encode(s.sudokuState))
        }
        syncScoreboardSnapshot()
        syncDigitalSnapshot()
    }

    fun selectSection(section: NexScoreSection) = _state.update { it.copy(activeSection = section) }
    fun selectCategory(category: GameCategory?) = _state.update { it.copy(selectedCategory = category) }

    fun addPlayer(name: String, emoji: String? = null, avatarColor: String = "#4F46E5"): Player? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val player = Player(id = "p-${UUID.randomUUID().toString().take(8)}", name = trimmed, avatarColor = avatarColor, emoji = emoji)
        _state.update { it.copy(players = it.players + player, statusMessage = "Added $trimmed") }
        saveToDisk()
        return player
    }

    fun removePlayer(playerId: String) {
        _state.update { s ->
            s.copy(
                players = s.players.filterNot { it.id == playerId },
                groups = s.groups.map { g -> g.copy(playerIds = g.playerIds.filterNot { it == playerId }) },
            )
        }
        saveToDisk()
    }

    fun recordCompletedSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}"): GameSession {
        val now = Instant.now().toString()
        val session = GameSession(
            id = "s-${UUID.randomUUID().toString().take(8)}",
            gameType = gameType,
            startTimeIso = now,
            endTimeIso = now,
            players = scores.keys.toList(),
            scores = scores,
            gameDataJson = gameDataJson,
            completed = true,
        )
        _state.update { s ->
            val updated = s.sessions + session
            s.copy(sessions = updated, leaderboards = rebuildLeaderboards(s.players, updated))
        }
        saveToDisk()
        return session
    }

    fun selectScoreboard(id: String) {
        if (id !in SCOREBOARD_IDS) return
        val rs = if (id == "volleyball_beach") VolleyballRuleSet.BEACH else if (id == "volleyball" && engines.volleyball.state.ruleSet == VolleyballRuleSet.BEACH) VolleyballRuleSet.DVV else null
        if (rs != null && engines.volleyball.state.ruleSet != rs) setupVolleyball(rs, engines.volleyball.state.teamAName, engines.volleyball.state.teamBName)
        _state.update { it.copy(selectedScoreboardId = id) }
        syncScoreboardSnapshot()
    }

    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        engines.volleyball.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        val sbId = if (ruleSet == VolleyballRuleSet.BEACH) "volleyball_beach" else "volleyball"
        _state.update { it.copy(selectedScoreboardId = sbId, volleyballState = engines.volleyball.state, volleyballReportSummary = "") }
        syncScoreboardSnapshot()
    }

    fun addVolleyballPoint(team: String): Boolean = engines.volleyball.addPoint(team, Instant.now().toString()).also { if (it) { _state.update { s -> s.copy(volleyballState = engines.volleyball.state) }; syncScoreboardSnapshot() } }
    fun removeVolleyballPoint(team: String): Boolean = engines.volleyball.removePoint(team).also { if (it) { _state.update { s -> s.copy(volleyballState = engines.volleyball.state) }; syncScoreboardSnapshot() } }
    fun undoVolleyball(): Boolean = engines.volleyball.undo().also { if (it) { _state.update { s -> s.copy(volleyballState = engines.volleyball.state) }; syncScoreboardSnapshot() } }
    fun confirmVolleyballSideSwitch() { engines.volleyball.confirmSideSwitch(); _state.update { it.copy(volleyballState = engines.volleyball.state) } }
    fun takeVolleyballTimeout(team: String): Boolean = engines.volleyball.takeTimeout(team, Instant.now().toString()).also { ok -> _state.update { it.copy(volleyballState = engines.volleyball.state, statusMessage = if (ok) "Timeout $team" else "No timeouts left") } }
    fun buildVolleyballReport(): String = VolleyballScoreEngine.buildMatchReportSummary(engines.volleyball.state).summaryText.also { txt -> _state.update { it.copy(volleyballReportSummary = txt) } }
    fun recordScoreboardSamplePoint() { engines.recordScoreboardSamplePoint(_state.value.selectedScoreboardId, activePlayerIds()); syncScoreboardSnapshot() }

    fun newSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, seed: String = UUID.randomUUID().toString()) {
        val board = SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, seed)
        _state.update { it.copy(sudokuState = board, sudokuHintText = "", sudokuShareCode = SudokuShareCodec.encode(board)) }
    }

    fun loadCampaignLevel(levelId: Int) {
        val clamped = levelId.coerceIn(1, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
        val board = SudokuGeneratorAndCampaign.generateCampaignLevel(clamped)
        _state.update { it.copy(selectedCampaignLevel = clamped, sudokuState = board, sudokuHintText = "", sudokuShareCode = SudokuShareCodec.encode(board)) }
    }

    fun placeSudokuValue(row: Int, col: Int, value: Int) {
        val next = _state.value.sudokuState.placeValue(row, col, value)
        _state.update { it.copy(sudokuState = next, sudokuHintText = if (next.isFinished) "Solved!" else "") }
    }

    fun toggleSudokuNotes() = _state.update { it.copy(sudokuState = it.sudokuState.copy(notesMode = !it.sudokuState.notesMode)) }

    fun requestSudokuHint(): String {
        val board = _state.value.sudokuState
        val r = board.selectedRow
        val c = board.selectedCol
        val sel = if (r != null && c != null) r * board.variant.size + c else null
        val hint = SudokuSolverAndAnalyzer.findHint(board.grid, board.variant, sel) ?: return ""
        val text = "${hint.hint.name}: r${hint.row + 1}c${hint.col + 1} = ${hint.value}"
        _state.update { it.copy(sudokuState = board.copy(hasUsedHint = true, highlightedHintCell = hint.cellIndex, lastHint = hint.hint), sudokuHintText = text) }
        return text
    }

    fun importSudokuShareCode(code: String): Boolean {
        val decoded = SudokuShareCodec.decode(code) ?: return false
        _state.update { it.copy(sudokuState = decoded, sudokuShareCode = code.trim(), sudokuHintText = "Imported puzzle") }
        return true
    }

    fun selectDeck(type: DeckType) = _state.update { it.copy(activeDeckType = type, deckCardTitle = "", deckCardSubtitle = "") }
    fun setDeckLanguage(lang: DeckLanguage) = _state.update { it.copy(deckLanguage = lang) }

    fun drawDeckCard(): Boolean {
        val lang = _state.value.deckLanguage
        val dp = activePlayerIds().mapIndexed { i, id -> DeckPlayer(id, _state.value.players.firstOrNull { it.id == id }?.name ?: "P${i + 1}") }
        return when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> sipDeck.drawNext(dp)?.let { c -> updateDeckUi("${c.emoji} ${c.category.name}", c.text(lang), sipDeck.state.playedCards.size, sipDeck.state.playerSips); true } ?: false
            DeckType.BUZZTAP -> buzzTap.drawNext(dp)?.let { c -> updateDeckUi("${c.emoji} ${c.category.name}", c.text(lang), buzzTap.state.playedCards.size, buzzTap.state.playerSips); true } ?: false
            DeckType.WAYQUEST -> wayQuest.drawNext(dp)?.let { c -> updateDeckUi("${c.emoji} ${c.category.name}", c.text(lang), wayQuest.state.playedCards.size, wayQuest.state.scores); true } ?: false
            DeckType.FACTQUEST -> factQuest.drawNext()?.let { c -> updateDeckUi("${c.emoji} ${c.category.name}", c.text(lang), factQuest.state.playedCards.size, emptyMap()); true } ?: false
        }
    }

    fun completeDeckCard(skipped: Boolean) {
        when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> { sipDeck.completeCard(skipped); _state.update { it.copy(deckSips = sipDeck.state.playerSips) } }
            DeckType.BUZZTAP -> { buzzTap.completeCard(skipped); _state.update { it.copy(deckSips = buzzTap.state.playerSips) } }
            else -> Unit
        }
    }

    fun undoDeck(): Boolean = when (_state.value.activeDeckType) {
        DeckType.SIPDECK -> sipDeck.undo()
        DeckType.BUZZTAP -> buzzTap.undo()
        DeckType.WAYQUEST -> wayQuest.undo()
        DeckType.FACTQUEST -> factQuest.undo()
    }

    fun selectDigitalGame(id: String) {
        if (id !in DIGITAL_IDS) return
        _state.update { it.copy(selectedDigitalId = id) }
        syncDigitalSnapshot()
    }

    fun setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }

    fun resetDigitalGame(id: String = _state.value.selectedDigitalId) {
        engines.resetDigital(id)
        syncDigitalSnapshot()
    }

    fun stepDigitalBotTurn() {
        engines.stepDigital(_state.value.selectedDigitalId, _state.value.botDifficulty)
        syncDigitalSnapshot()
    }

    fun connectHubRoom(rawCode: String): Boolean {
        val code = rawCode.trim().uppercase()
        if (!ROOM_CODE_REGEX.matches(code)) {
            _state.update { it.copy(hubStatus = "Room code must be 4-8 alphanumeric chars") }
            return false
        }
        val base = hubBaseUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) {
            _state.update { it.copy(hubRoomCode = code, hubConnected = false, hubStatus = "Configure Hub URL in Settings") }
            return false
        }
        disconnectHubRoom()
        val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val req = Request.Builder().url("$wsBase/ws/nexscore/room/$code").apply {
            hubTokenProvider().takeIf { it.isNotBlank() }?.let { addHeader("Authorization", "Bearer $it") }
        }.build()
        _state.update { it.copy(hubRoomCode = code, hubStatus = "Connecting to $code...") }
        roomSocket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _state.update { it.copy(hubConnected = true, hubStatus = "Connected to room $code") }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _state.update { it.copy(hubConnected = false, hubStatus = "Error: ${t.message ?: "offline"}") }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _state.update { it.copy(hubConnected = false, hubStatus = "Disconnected") }
            }
        })
        return true
    }

    fun disconnectHubRoom() {
        roomSocket?.close(1000, "User disconnect")
        roomSocket = null
        _state.update { it.copy(hubConnected = false, hubStatus = "Disconnected") }
    }

    override fun close() = disconnectHubRoom()

    private fun updateDeckUi(title: String, subtitle: String, count: Int, sips: Map<String, Int>) {
        _state.update { it.copy(deckCardTitle = title, deckCardSubtitle = subtitle, deckCardCount = count, deckSips = sips) }
    }

    private fun syncScoreboardSnapshot() {
        val (scores, summary) = engines.scoreboardSnapshot(_state.value.selectedScoreboardId)
        _state.update { it.copy(activeScoreboardScores = scores, activeScoreboardSummary = summary) }
    }

    private fun syncDigitalSnapshot() {
        val (round, phase, scores) = engines.digitalSnapshot(_state.value.selectedDigitalId)
        _state.update { it.copy(digitalRound = round, digitalPhase = phase, digitalScores = scores) }
    }

    private fun activePlayerIds(): List<String> =
        _state.value.players.takeIf { it.size >= 4 }?.map { it.id }
            ?: (_state.value.players.map { it.id } + DEFAULT_BOTS).distinct().take(4)

    private fun rebuildLeaderboards(players: List<Player>, sessions: List<GameSession>): Map<String, List<LeaderboardEntry>> {
        val names = players.associate { it.id to it.name }
        return sessions.filter { it.completed }.groupBy { it.gameType }.mapValues { (_, list) ->
            val stats = linkedMapOf<String, LeaderboardEntry>()
            for (sess in list) {
                val top = sess.scores.values.maxOrNull() ?: continue
                for ((pid, sc) in sess.scores) {
                    val prev = stats[pid] ?: LeaderboardEntry(pid, names[pid] ?: pid)
                    stats[pid] = prev.copy(
                        gamesPlayed = prev.gamesPlayed + 1,
                        wins = prev.wins + if (sc == top) 1 else 0,
                        totalScore = prev.totalScore + sc,
                        bestScore = maxOf(prev.bestScore, sc),
                    )
                }
            }
            stats.values.sortedWith(compareByDescending<LeaderboardEntry> { it.wins }.thenByDescending { it.totalScore })
        }
    }

    private fun loadFromDisk() {
        if (!Files.isRegularFile(storageFile)) return
        try {
            val backup = NexScoreJsonCodec.decodeBackup(Files.readString(storageFile, StandardCharsets.UTF_8))
            _state.update { it.copy(players = backup.players, groups = backup.groups, sessions = backup.sessions, leaderboards = backup.leaderboards) }
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Could not decode nexscore.json" }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Could not read nexscore.json" }
        }
    }

    private fun saveToDisk() {
        try {
            DesktopCache.createPrivateDirectories(dataDir)
            val s = _state.value
            val json = NexScoreJsonCodec.encodeBackup(
                NexScoreBackup(exportedAtIso = Instant.now().toString(), players = s.players, groups = s.groups, sessions = s.sessions, leaderboards = s.leaderboards),
            )
            Files.writeString(storageFile, json, StandardCharsets.UTF_8)
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Could not persist nexscore.json" }
        }
    }

    companion object {
        private const val TAG = "DesktopNexScore"
        private val ROOM_CODE_REGEX = Regex("^[A-Z0-9]{4,8}$")
        val DEFAULT_BOTS = listOf("bot-1", "bot-2", "bot-3", "bot-4")
        val SCOREBOARD_IDS = listOf("wizard", "qwixx", "schafkopf", "kniffel", "arschloch", "darts", "phase10", "romme", "generic", "volleyball", "volleyball_beach")
        val DIGITAL_IDS = listOf("wizard_digital", "schafkopf_digital", "arschloch_digital", "kniffel_digital", "qwixx_digital", "romme_digital", "phase10_digital")
    }
}
