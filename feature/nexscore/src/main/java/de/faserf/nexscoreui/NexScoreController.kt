// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.core.GameCatalog
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.decks.BuzzTapCard
import de.faserf.nexscore.decks.BuzzTapCategory
import de.faserf.nexscore.decks.BuzzTapEngine
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DeckPlayer
import de.faserf.nexscore.decks.DrinkIntensity
import de.faserf.nexscore.decks.FactQuestCard
import de.faserf.nexscore.decks.FactQuestCategory
import de.faserf.nexscore.decks.FactQuestEngine
import de.faserf.nexscore.decks.SipDeckCard
import de.faserf.nexscore.decks.SipDeckEngine
import de.faserf.nexscore.decks.SipDeckFilter
import de.faserf.nexscore.decks.WayQuestCard
import de.faserf.nexscore.decks.WayQuestCategory
import de.faserf.nexscore.decks.WayQuestEngine
import de.faserf.nexscore.digital.ArschlochDigitalEngine
import de.faserf.nexscore.digital.ArschlochState
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelDigitalEngine
import de.faserf.nexscore.digital.KniffelState
import de.faserf.nexscore.digital.Phase10DigitalEngine
import de.faserf.nexscore.digital.Phase10State
import de.faserf.nexscore.digital.QwixxDigitalEngine
import de.faserf.nexscore.digital.QwixxState
import de.faserf.nexscore.digital.RommeDigitalEngine
import de.faserf.nexscore.digital.RommeState
import de.faserf.nexscore.digital.SchafkopfDigitalEngine
import de.faserf.nexscore.digital.SchafkopfState
import de.faserf.nexscore.digital.WizardDigitalEngine
import de.faserf.nexscore.digital.WizardState
import de.faserf.nexscore.scoreboards.ArschlochScoreEngine
import de.faserf.nexscore.scoreboards.DartsScoreEngine
import de.faserf.nexscore.scoreboards.GenericScoreEngine
import de.faserf.nexscore.scoreboards.KniffelScoreEngine
import de.faserf.nexscore.scoreboards.Phase10ScoreEngine
import de.faserf.nexscore.scoreboards.QwixxScoreEngine
import de.faserf.nexscore.scoreboards.RommeScoreEngine
import de.faserf.nexscore.scoreboards.SchafkopfScoreEngine
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.VolleyballMatchReport
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.scoreboards.WizardScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuHintResult
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuShareCodec
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Stateful Android controller for `:feature:nexscore` backed by `de.faserf:nexscore-core`.
 * Manages plugin gating, all 11 scoreboard views, Volleyball reports, 4 party decks,
 * 7 digital AI-bot simulators, and the 4-variant Sudoku campaign.
 */
class NexScoreController(
    private val storageFile: File? = null,
    private val isPluginEnabledProvider: () -> Boolean = { true },
    hubWsUrlProvider: () -> String = { "" },
    okHttpClient: OkHttpClient = OkHttpClient(),
) {
    val wizardEngine = WizardScoreEngine()
    val qwixxEngine = QwixxScoreEngine()
    val schafkopfEngine = SchafkopfScoreEngine()
    val kniffelEngine = KniffelScoreEngine()
    val arschlochEngine = ArschlochScoreEngine()
    val dartsEngine = DartsScoreEngine()
    val phase10Engine = Phase10ScoreEngine()
    val rommeEngine = RommeScoreEngine()
    val genericEngine = GenericScoreEngine()
    val volleyballEngine = VolleyballScoreEngine()

    val sipDeckEngine = SipDeckEngine()
    val buzzTapEngine = BuzzTapEngine()
    val wayQuestEngine = WayQuestEngine()
    val factQuestEngine = FactQuestEngine()

    val wizardDigital = WizardDigitalEngine()
    val qwixxDigital = QwixxDigitalEngine()
    val kniffelDigital = KniffelDigitalEngine()
    val arschlochDigital = ArschlochDigitalEngine()
    val phase10Digital = Phase10DigitalEngine()
    val rommeDigital = RommeDigitalEngine()
    val schafkopfDigital = SchafkopfDigitalEngine()

    var wizardDigitalState: WizardState? = null; private set
    var qwixxDigitalState: QwixxState? = null; private set
    var kniffelDigitalState: KniffelState? = null; private set
    var arschlochDigitalState: ArschlochState? = null; private set
    var phase10DigitalState: Phase10State? = null; private set
    var rommeDigitalState: RommeState? = null; private set
    var schafkopfDigitalState: SchafkopfState? = null; private set

    private val _state = MutableStateFlow(NexScoreUiState(pluginEnabled = isPluginEnabledProvider()))
    val state: StateFlow<NexScoreUiState> = _state.asStateFlow()

    private val roomClient = NexScoreRoomClient(
        okHttpClient = okHttpClient,
        hubWsUrlProvider = hubWsUrlProvider,
        onRoomState = { room -> _state.update { it.copy(room = room) } },
        onStatusMessage = { msg -> _state.update { it.copy(statusMessage = msg) } },
    )

    init {
        NexScorePersistence.load(storageFile)?.let { decoded ->
            _state.update {
                it.copy(
                    players = decoded.players,
                    groups = decoded.groups,
                    sessions = decoded.sessions,
                    leaderboards = decoded.leaderboards,
                )
            }
        }
        if (_state.value.players.isEmpty()) {
            _state.update {
                it.copy(
                    players = listOf(
                        Player("p1", "Alice", "#6366F1", "🎯"),
                        Player("p2", "Bob", "#10B981", "🎲"),
                        Player("p3", "Cara", "#F59E0B", "🃏"),
                        Player("p4", "Dan", "#EC4899", "🏆"),
                    ),
                )
            }
        }
        initScoreboards()
        syncDeckConfigs()
    }

    /** Catalog including both Indoor DVV/BVV and Beach Volleyball entries (11 scoreboard cards total). */
    val catalogEntries: List<GameCatalogEntry> by lazy {
        val base = GameCatalog.ALL_GAMES.toMutableList()
        val vbIdx = base.indexOfFirst { it.id == "volleyball" }
        if (vbIdx >= 0) {
            base[vbIdx] = base[vbIdx].copy(displayName = "Volleyball (DVV / BVV)")
            base.add(
                vbIdx + 1,
                GameCatalogEntry(
                    id = "volleyball_beach",
                    displayName = "Beach Volleyball",
                    category = GameCategory.SCOREBOARD,
                    minPlayers = 4,
                    maxPlayers = 4,
                    emoji = "🏖️",
                    description = "Beach Bo3 (21/15) scorer with auto side-switch every 7/5 pts & PDF report.",
                ),
            )
        }
        base
    }

    fun refreshPluginGate(): Boolean {
        val enabled = isPluginEnabledProvider()
        _state.update { it.copy(pluginEnabled = enabled) }
        return enabled
    }

    fun selectTab(tab: NexScoreHubTab) = _state.update { it.copy(activeTab = tab) }

    fun openGame(gameId: String?) {
        if (!refreshPluginGate() && gameId != null) return
        when (gameId) {
            "volleyball" -> if (volleyballEngine.state.ruleSet == VolleyballRuleSet.BEACH) {
                setupVolleyball(VolleyballRuleSet.DVV, volleyballEngine.state.teamAName, volleyballEngine.state.teamBName)
            }
            "volleyball_beach" -> setupVolleyball(VolleyballRuleSet.BEACH, "Pair A", "Pair B")
            "sudoku" -> if (_state.value.sudoku == null) startSudoku(SudokuVariant.STANDARD_9X9, SudokuDifficulty.EASY)
            "wizard_digital" -> if (wizardDigitalState == null) startDigitalGame(gameId)
            "qwixx_digital" -> if (qwixxDigitalState == null) startDigitalGame(gameId)
            "kniffel_digital" -> if (kniffelDigitalState == null) startDigitalGame(gameId)
            "arschloch_digital" -> if (arschlochDigitalState == null) startDigitalGame(gameId)
            "phase10_digital" -> if (phase10DigitalState == null) startDigitalGame(gameId)
            "romme_digital" -> if (rommeDigitalState == null) startDigitalGame(gameId)
            "schafkopf_digital" -> if (schafkopfDigitalState == null) startDigitalGame(gameId)
        }
        _state.update { it.copy(activeGameId = gameId, statusMessage = "") }
    }

    // --- Players, Groups, History, Leaderboards ---

    fun addPlayer(name: String, color: String = "#6366F1", emoji: String = "🎮") {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val p = Player("p_${UUID.randomUUID().toString().take(6)}", clean, color, emoji)
        _state.update { it.copy(players = it.players + p) }
        saveToDisk()
    }

    fun removePlayer(playerId: String) {
        _state.update { it.copy(players = it.players.filterNot { p -> p.id == playerId }) }
        saveToDisk()
    }

    fun addGroup(name: String, memberIds: List<String>) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        _state.update { it.copy(groups = it.groups + PlayerGroup("g_${UUID.randomUUID().toString().take(6)}", clean, memberIds)) }
        saveToDisk()
    }

    fun recordSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}") {
        val now = Instant.now().toString()
        val session = GameSession("s_${UUID.randomUUID().toString().take(8)}", gameType, now, now, 0L, scores.keys.toList(), scores, gameDataJson, null, true)
        val topScore = scores.values.maxOrNull()
        _state.update { cur ->
            val currentBoard = cur.leaderboards[gameType].orEmpty().associateBy { it.playerId }.toMutableMap()
            scores.forEach { (pid, sc) ->
                val name = cur.players.firstOrNull { it.id == pid }?.name ?: pid
                val prev = currentBoard[pid] ?: LeaderboardEntry(pid, name)
                currentBoard[pid] = prev.copy(
                    playerName = name,
                    gamesPlayed = prev.gamesPlayed + 1,
                    wins = prev.wins + if (topScore != null && sc == topScore) 1 else 0,
                    totalScore = prev.totalScore + sc,
                    bestScore = maxOf(prev.bestScore, sc),
                )
            }
            val sortedBoard = currentBoard.values.sortedWith(compareByDescending<LeaderboardEntry> { it.wins }.thenByDescending { it.totalScore })
            cur.copy(sessions = listOf(session) + cur.sessions, leaderboards = cur.leaderboards + (gameType to sortedBoard), statusMessage = "Saved $gameType session")
        }
        saveToDisk()
        roomClient.broadcast("session_saved", JSONObject().put("gameType", gameType))
    }

    private fun initScoreboards() {
        val ids = activePlayerIds().ifEmpty { listOf("p1", "p2") }
        val four = (ids + listOf("p3", "p4")).distinct().take(4)
        wizardEngine.initGame(ids)
        qwixxEngine.initPlayers(ids)
        schafkopfEngine.initPlayers(four)
        kniffelEngine.initPlayers(ids)
        arschlochEngine.initPlayers(ids)
        dartsEngine.initPlayers(ids, targetScore = 501)
        phase10Engine.initPlayers(ids)
        rommeEngine.initPlayers(ids)
        genericEngine.initPlayers(ids)
        volleyballEngine.setupMatch(VolleyballRuleSet.DVV, "Team A", "Team B", startedAtIso = Instant.now().toString())
        _state.update { it.copy(volleyball = volleyballEngine.state) }
    }

    fun activePlayerIds(): List<String> = _state.value.players.filterNot { it.isDeleted }.map { it.id }

    fun playerName(id: String): String = _state.value.players.firstOrNull { it.id == id }?.name ?: id

    fun bumpScoreboard() = _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, volleyball = volleyballEngine.state) }

    // --- Volleyball ---

    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        volleyballEngine.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        _state.update { it.copy(volleyball = volleyballEngine.state, volleyballSignatures = emptyList()) }
    }

    fun volleyballAddPoint(team: String) {
        volleyballEngine.addPoint(team, Instant.now().toString())
        _state.update { it.copy(volleyball = volleyballEngine.state) }
        roomClient.broadcast("volleyball_point", JSONObject().put("team", team).put("scoreA", volleyballEngine.state.currentSet.scoreA).put("scoreB", volleyballEngine.state.currentSet.scoreB))
    }

    fun volleyballUndo() { volleyballEngine.undo(); _state.update { it.copy(volleyball = volleyballEngine.state) } }
    fun volleyballRedo() { volleyballEngine.redo(); _state.update { it.copy(volleyball = volleyballEngine.state) } }
    fun volleyballTimeout(team: String) { volleyballEngine.takeTimeout(team, Instant.now().toString()); _state.update { it.copy(volleyball = volleyballEngine.state) } }
    fun volleyballConfirmSwitch() { volleyballEngine.confirmSideSwitch(); _state.update { it.copy(volleyball = volleyballEngine.state) } }
    fun saveVolleyballSignature(signature: SignaturePath) = _state.update { cur ->
        cur.copy(volleyballSignatures = cur.volleyballSignatures.filterNot { it.signerRole == signature.signerRole } + signature)
    }
    fun buildVolleyballReport(): VolleyballMatchReport = VolleyballScoreEngine.buildMatchReportSummary(volleyballEngine.state, _state.value.volleyballSignatures)

    // --- Party Decks ---

    private fun deckPlayers(): List<DeckPlayer> = _state.value.players.filterNot { it.isDeleted }.map { DeckPlayer(it.id, it.name) }
    fun setDeckLanguage(lang: DeckLanguage) = _state.update { it.copy(deckLanguage = lang) }
    fun setAdultMode(enabled: Boolean) { _state.update { it.copy(adultModeEnabled = enabled) }; syncDeckConfigs() }
    fun updateSipDeckFilter(filter: SipDeckFilter) { sipDeckEngine.updateFilter(filter); _state.update { it.copy(sipDeck = sipDeckEngine.state, adultModeEnabled = filter.adultModeEnabled) } }
    fun drawSipCard(): SipDeckCard? = sipDeckEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(sipDeck = sipDeckEngine.state) } }
    fun drawBuzzTapCard(): BuzzTapCard? = buzzTapEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(buzzTap = buzzTapEngine.state) } }
    fun configureBuzzTap(categories: Set<BuzzTapCategory>, intensity: DrinkIntensity, twoPlayerOnly: Boolean, adult: Boolean) {
        buzzTapEngine.configure(categories = categories, intensity = intensity, twoPlayerSafeOnly = twoPlayerOnly, adultModeEnabled = adult)
        _state.update { it.copy(buzzTap = buzzTapEngine.state, adultModeEnabled = adult) }
    }
    fun drawWayQuestCard(): WayQuestCard? = wayQuestEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(wayQuest = wayQuestEngine.state) } }
    fun setWayQuestCategories(cats: Set<WayQuestCategory>) { wayQuestEngine.setCategories(cats); _state.update { it.copy(wayQuest = wayQuestEngine.state) } }
    fun drawFactQuestCard(): FactQuestCard? = factQuestEngine.drawNext().also { _state.update { st -> st.copy(factQuest = factQuestEngine.state) } }
    fun setFactQuestCategories(cats: Set<FactQuestCategory>) { factQuestEngine.setCategories(cats); _state.update { it.copy(factQuest = factQuestEngine.state) } }

    private fun syncDeckConfigs() {
        val adult = _state.value.adultModeEnabled
        sipDeckEngine.updateFilter(sipDeckEngine.state.filter.copy(adultModeEnabled = adult))
        buzzTapEngine.configure(adultModeEnabled = adult)
        _state.update { it.copy(sipDeck = sipDeckEngine.state, buzzTap = buzzTapEngine.state, wayQuest = wayQuestEngine.state, factQuest = factQuestEngine.state) }
    }

    // --- Sudoku ---

    fun startSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, mode: SudokuMode = SudokuMode.CLASSIC, theme: SudokuTheme = SudokuTheme.AETHER) {
        _state.update { it.copy(sudoku = SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, "nexscore:${System.currentTimeMillis()}", mode, theme), sudokuHint = null, sudokuVersion = it.sudokuVersion + 1) }
    }

    fun startSudokuCampaignLevel(levelId: Int) {
        _state.update { it.copy(sudoku = SudokuGeneratorAndCampaign.generateCampaignLevel(levelId), sudokuHint = null, sudokuVersion = it.sudokuVersion + 1) }
    }

    fun selectSudokuCell(row: Int, col: Int) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(selectedRow = row, selectedCol = col)) }
    fun toggleSudokuNotes() = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(notesMode = !cur.sudoku.notesMode)) }
    fun setSudokuTheme(theme: SudokuTheme) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(theme = theme)) }

    fun inputSudokuDigit(digit: Int) = _state.update { cur ->
        val b = cur.sudoku ?: return@update cur
        val r = b.selectedRow ?: return@update cur
        val c = b.selectedCol ?: return@update cur
        val idx = r * b.variant.size + c
        val cell = b.grid[idx]
        if (cell.isOriginal || b.isFinished) return@update cur
        val nextCell = if (b.notesMode && digit in 1..b.variant.size) {
            cell.copy(notes = if (digit in cell.notes) cell.notes - digit else cell.notes + digit)
        } else {
            cell.copy(currentValue = digit, isError = digit != 0 && digit != cell.value, notes = emptySet())
        }
        val nextGrid = b.grid.toMutableList().apply { set(idx, nextCell) }
        val nextMistakes = if (!b.notesMode && nextCell.isError) b.mistakes + 1 else b.mistakes
        val solved = nextGrid.all { it.currentValue == it.value }
        cur.copy(sudoku = b.copy(grid = nextGrid, mistakes = nextMistakes, isFinished = solved || (b.mode == SudokuMode.CLASSIC && nextMistakes >= b.maxMistakes), highlightedHintCell = null), sudokuHint = null, sudokuVersion = cur.sudokuVersion + 1)
    }

    fun requestSudokuHint(): SudokuHintResult? {
        val b = _state.value.sudoku ?: return null
        val selected = if (b.selectedRow != null && b.selectedCol != null) b.selectedRow!! * b.variant.size + b.selectedCol!! else null
        val hint = SudokuSolverAndAnalyzer.findHint(b.grid, b.variant, selected) ?: return null
        _state.update { it.copy(sudoku = b.copy(hasUsedHint = true, highlightedHintCell = hint.cellIndex, lastHint = hint.hint), sudokuHint = hint) }
        return hint
    }

    fun encodeSudokuShare(): String? = _state.value.sudoku?.let { SudokuShareCodec.encode(it) }
    fun importSudokuShare(code: String): Boolean {
        val decoded = SudokuShareCodec.decode(code) ?: return false
        _state.update { it.copy(sudoku = decoded, sudokuHint = null, statusMessage = "Imported shared puzzle") }
        return true
    }

    // --- Digital AI-bot simulators (all 7 engines) ---

    fun setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }

    fun startDigitalGame(gameId: String) {
        val ids = activePlayerIds().ifEmpty { listOf("p1", "p2", "p3", "p4") }
        when (gameId) {
            "wizard_digital" -> wizardDigitalState = wizardDigital.dealRound(wizardDigital.initializeGame(ids.take(4).ifEmpty { listOf("p1", "p2", "p3") }, totalRounds = 5))
            "qwixx_digital" -> qwixxDigitalState = qwixxDigital.rollDice(qwixxDigital.initializeGame(ids.take(4)))
            "kniffel_digital" -> kniffelDigitalState = kniffelDigital.rollDice(kniffelDigital.initializeGame(ids.take(4)))
            "arschloch_digital" -> arschlochDigitalState = arschlochDigital.dealRound(arschlochDigital.initializeGame((ids + listOf("p3", "p4")).distinct().take(4)))
            "phase10_digital" -> phase10DigitalState = phase10Digital.dealRound(phase10Digital.initializeGame(ids.take(4)))
            "romme_digital" -> rommeDigitalState = rommeDigital.dealRound(rommeDigital.initializeGame(ids.take(4)))
            "schafkopf_digital" -> schafkopfDigitalState = schafkopfDigital.dealRound(schafkopfDigital.initializeGame((ids + listOf("p2", "p3", "p4")).distinct().take(4)))
        }
        _state.update { it.copy(digitalVersion = it.digitalVersion + 1) }
    }

    fun playBotTurn(gameId: String) {
        val diff = _state.value.botDifficulty
        when (gameId) {
            "wizard_digital" -> wizardDigitalState?.let { st ->
                wizardDigitalState = if (st.phase.name == "BIDDING") {
                    wizardDigital.placeBid(st, st.currentPlayerId, wizardDigital.computeBotBid(st, st.currentPlayerId, diff))
                } else {
                    wizardDigital.playCard(st, st.currentPlayerId, wizardDigital.chooseBotCard(st, st.currentPlayerId, diff))
                }
            }
            "qwixx_digital" -> qwixxDigitalState?.let { st ->
                val white = qwixxDigital.chooseBotWhiteMove(st, st.activePlayerId, diff)
                var next = if (white != null) qwixxDigital.crossWhiteSum(st, st.activePlayerId, white) else qwixxDigital.skipPhase(st)
                if (next.phase.name == "COLOR_DECISION") {
                    val colorMove = qwixxDigital.chooseBotColorMove(next, next.activePlayerId, diff)
                    next = if (colorMove != null) qwixxDigital.crossColorSum(next, next.activePlayerId, colorMove.first, colorMove.second) else qwixxDigital.skipPhase(next)
                }
                qwixxDigitalState = if (next.phase.name == "ROLLING") qwixxDigital.rollDice(next) else qwixxDigital.endTurn(next)
            }
            "kniffel_digital" -> kniffelDigitalState?.let { st ->
                val holds = kniffelDigital.chooseBotHolds(st, diff)
                var next = if (holds != null) kniffelDigital.setHolds(st, holds) else st
                if (holds != null && next.rollsLeft > 0) next = kniffelDigital.rollDice(next)
                kniffelDigitalState = kniffelDigital.scoreCategory(next, kniffelDigital.chooseBotCategory(next, diff))
            }
            "arschloch_digital" -> arschlochDigitalState?.let { st ->
                val move = arschlochDigital.chooseBotMove(st, st.currentPlayerId, diff)
                arschlochDigitalState = if (move != null) arschlochDigital.playCards(st, st.currentPlayerId, move) else arschlochDigital.pass(st, st.currentPlayerId)
            }
            "phase10_digital" -> phase10DigitalState?.let { st -> phase10DigitalState = phase10Digital.playBotTurn(st, st.currentPlayerId, diff) }
            "romme_digital" -> rommeDigitalState?.let { st -> rommeDigitalState = rommeDigital.playBotTurn(st, st.currentPlayerId, diff) }
            "schafkopf_digital" -> schafkopfDigitalState?.let { st ->
                schafkopfDigitalState = if (st.phase.name == "GAME_SELECT") {
                    val (contract, suit) = schafkopfDigital.chooseBotContract(st, st.currentPlayerId, diff)
                    schafkopfDigital.selectContract(st, st.currentPlayerId, contract, suit)
                } else {
                    schafkopfDigital.playCard(st, st.currentPlayerId, schafkopfDigital.chooseBotCard(st, st.currentPlayerId, diff))
                }
            }
        }
        _state.update { it.copy(digitalVersion = it.digitalVersion + 1) }
    }

    // --- Multiplayer & Persistence delegates ---

    fun generateRoomCode(seed: Long? = null): String = roomClient.generateRoomCode(seed)
    fun isValidRoomCode(code: String): Boolean = roomClient.isValidRoomCode(code)
    fun hostRoom(wsUrlOverride: String = ""): String = roomClient.hostRoom(wsUrlOverride)
    fun joinRoom(code: String, wsUrlOverride: String = ""): Boolean = roomClient.joinRoom(code, wsUrlOverride)
    fun leaveRoom() = roomClient.leaveRoom()
    fun saveToDisk() = NexScorePersistence.save(storageFile, _state.value)
}
