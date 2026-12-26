// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.core.GameCatalog
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.decks.*
import de.faserf.nexscore.digital.*
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.sudoku.*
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
 * Manages plugin gating, 11 scoreboards, Volleyball reports, 4 party decks,
 * 7 interactive digital AI games, Sudoku + Daily/Stats/Undo-Redo, and 5-digit Hub rooms.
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

    private val sudokuOps = NexScoreSudokuOps()
    private val _state = MutableStateFlow(NexScoreUiState(pluginEnabled = isPluginEnabledProvider()))
    val state: StateFlow<NexScoreUiState> = _state.asStateFlow()

    private val roomClient = NexScoreRoomClient(
        okHttpClient = okHttpClient,
        hubWsUrlProvider = hubWsUrlProvider,
        onRoomState = { room -> _state.update { it.copy(room = room) } },
        onStatusMessage = { msg -> _state.update { it.copy(statusMessage = msg) } },
        onRemoteState = { json -> applyRemoteState(json) },
    )

    init {
        NexScorePersistence.load(storageFile)?.let { decoded ->
            _state.update {
                it.copy(players = decoded.players, groups = decoded.groups, sessions = decoded.sessions, leaderboards = decoded.leaderboards)
            }
        }
        val loadedStats = NexScorePersistence.loadSudokuStats(storageFile)
        if (_state.value.players.isEmpty()) {
            _state.update {
                it.copy(
                    players = listOf(
                        Player("p1", "Alice", "#6366F1", "🎯"),
                        Player("p2", "Bob", "#10B981", "🎲"),
                        Player("p3", "Cara", "#F59E0B", "🃏"),
                        Player("p4", "Dan", "#EC4899", "🏆"),
                    ),
                    sudokuStats = loadedStats,
                )
            }
        } else {
            _state.update { it.copy(sudokuStats = loadedStats) }
        }
        NexScoreScoreboardSync.initAll(this, activePlayerIds())
        _state.update { it.copy(volleyball = volleyballEngine.state) }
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

    fun refreshPluginGate(): Boolean = isPluginEnabledProvider().also { en -> _state.update { it.copy(pluginEnabled = en) } }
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
            else -> if (gameId != null) syncPlayersIntoScoreboards()
        }
        _state.update { it.copy(activeGameId = gameId, statusMessage = "", dartsBustAlert = null) }
    }

    // --- Players, Groups, History, Leaderboards ---

    fun addPlayer(name: String, color: String = "#6366F1", emoji: String = "🎮") {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val p = Player("p_${UUID.randomUUID().toString().take(6)}", clean, color, emoji)
        _state.update { it.copy(players = it.players + p) }
        syncPlayersIntoScoreboards()
        saveToDisk()
    }

    fun updatePlayer(playerId: String, name: String, emoji: String? = null, color: String? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        _state.update { cur ->
            cur.copy(players = cur.players.map { if (it.id == playerId) it.copy(name = clean, emoji = emoji ?: it.emoji, avatarColor = color ?: it.avatarColor) else it })
        }
        saveToDisk()
    }

    fun removePlayer(playerId: String) {
        _state.update { cur ->
            cur.copy(
                players = cur.players.filterNot { it.id == playerId },
                groups = cur.groups.map { g -> g.copy(playerIds = g.playerIds.filterNot { it == playerId }) },
            )
        }
        syncPlayersIntoScoreboards()
        saveToDisk()
    }

    fun addGroup(name: String, memberIds: List<String>) {
        val clean = name.trim()
        if (clean.isEmpty() || memberIds.isEmpty()) return
        _state.update { it.copy(groups = it.groups + PlayerGroup("g_${UUID.randomUUID().toString().take(6)}", clean, memberIds.distinct())) }
        saveToDisk()
    }

    fun deleteGroup(groupId: String) {
        _state.update { it.copy(groups = it.groups.filterNot { g -> g.id == groupId }) }
        saveToDisk()
    }

    fun recordSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}") {
        val now = Instant.now().toString()
        val session = GameSession("s_${UUID.randomUUID().toString().take(8)}", gameType, now, now, 0L, scores.keys.toList(), scores, gameDataJson, null, true)
        val topScore = scores.values.maxOrNull()
        _state.update { cur ->
            val board = cur.leaderboards[gameType].orEmpty().associateBy { it.playerId }.toMutableMap()
            scores.forEach { (pid, sc) ->
                val name = cur.players.firstOrNull { it.id == pid }?.name ?: pid
                val prev = board[pid] ?: LeaderboardEntry(pid, name)
                board[pid] = prev.copy(playerName = name, gamesPlayed = prev.gamesPlayed + 1, wins = prev.wins + if (topScore != null && sc == topScore) 1 else 0, totalScore = prev.totalScore + sc, bestScore = maxOf(prev.bestScore, sc))
            }
            val sorted = board.values.sortedWith(compareByDescending<LeaderboardEntry> { it.wins }.thenByDescending { it.totalScore })
            cur.copy(sessions = listOf(session) + cur.sessions, leaderboards = cur.leaderboards + (gameType to sorted), statusMessage = "Saved $gameType session")
        }
        saveToDisk()
        broadcastStateSummary(gameType, scores)
    }

    fun syncPlayersIntoScoreboards() {
        NexScoreScoreboardSync.syncRoster(this, activePlayerIds())
        bumpScoreboard()
    }

    fun activePlayerIds(): List<String> = _state.value.players.filterNot { it.isDeleted }.map { it.id }
    fun playerName(id: String): String = _state.value.players.firstOrNull { it.id == id }?.name ?: id
    fun bumpScoreboard() = _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, volleyball = volleyballEngine.state.copy(teamAName = it.volleyball.teamAName, teamBName = it.volleyball.teamBName)) }
    fun undoScoreboard(gameId: String) { NexScoreScoreboardSync.undo(this, gameId); bumpScoreboard() }
    fun redoScoreboard(gameId: String) { NexScoreScoreboardSync.redo(this, gameId); bumpScoreboard() }

    fun recordDartsRound(playerId: String, round: DartRound) {
        val before = dartsEngine.remainingScores()[playerId] ?: return
        dartsEngine.addRound(playerId, round)
        val after = dartsEngine.remainingScores()[playerId] ?: before
        val bustMsg = if (round.roundTotal > 0 && after == before) "BUST! ${playerName(playerId)} stays at $before" else null
        _state.update { it.copy(dartsBustAlert = bustMsg, scoreboardVersion = it.scoreboardVersion + 1) }
    }

    fun setupDarts(targetScore: Int, finishType: DartsFinishType = DartsFinishType.DOUBLE) {
        dartsEngine.initPlayers(activePlayerIds().ifEmpty { listOf("p1", "p2") }, targetScore, finishType)
        _state.update { it.copy(dartsBustAlert = null, scoreboardVersion = it.scoreboardVersion + 1) }
    }

    fun setGenericConfig(targetScore: Int, lowestWins: Boolean) = _state.update { it.copy(genericTargetScore = targetScore.coerceAtLeast(1), genericLowestWins = lowestWins) }

    // --- Volleyball ---

    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        volleyballEngine.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        _state.update { it.copy(volleyball = volleyballEngine.state, volleyballSignatures = emptyList()) }
    }

    fun renameVolleyballTeams(teamA: String, teamB: String) {
        _state.update { it.copy(volleyball = it.volleyball.copy(teamAName = teamA.trim().ifBlank { "Team A" }, teamBName = teamB.trim().ifBlank { "Team B" })) }
    }

    fun volleyballAddPoint(team: String) {
        volleyballEngine.addPoint(team, Instant.now().toString())
        bumpScoreboard()
        broadcastStateSummary("volleyball", mapOf("teamA" to volleyballEngine.state.currentSet.scoreA, "teamB" to volleyballEngine.state.currentSet.scoreB))
    }

    fun volleyballRemovePoint(team: String) { volleyballEngine.removePoint(team); bumpScoreboard() }
    fun volleyballUndo() { volleyballEngine.undo(); bumpScoreboard() }
    fun volleyballRedo() { volleyballEngine.redo(); bumpScoreboard() }
    fun volleyballTimeout(team: String) { volleyballEngine.takeTimeout(team, Instant.now().toString()); bumpScoreboard() }
    fun volleyballConfirmSwitch() { volleyballEngine.confirmSideSwitch(); bumpScoreboard() }
    fun saveVolleyballSignature(signature: SignaturePath) = _state.update { cur ->
        cur.copy(volleyballSignatures = cur.volleyballSignatures.filterNot { it.signerRole == signature.signerRole } + signature)
    }
    fun buildVolleyballReport(): VolleyballMatchReport = VolleyballScoreEngine.buildMatchReportSummary(_state.value.volleyball, _state.value.volleyballSignatures)

    // --- Party Decks ---

    private fun deckPlayers(): List<DeckPlayer> = _state.value.players.filterNot { it.isDeleted }.map { DeckPlayer(it.id, it.name) }
    fun setDeckLanguage(lang: DeckLanguage) = _state.update { it.copy(deckLanguage = lang) }
    fun setAdultMode(enabled: Boolean) { _state.update { it.copy(adultModeEnabled = enabled) }; syncDeckConfigs() }
    fun updateSipDeckFilter(filter: SipDeckFilter) { sipDeckEngine.updateFilter(filter); _state.update { it.copy(sipDeck = sipDeckEngine.state, adultModeEnabled = filter.adultModeEnabled) } }
    fun drawSipCard(): SipDeckCard? = sipDeckEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(sipDeck = sipDeckEngine.state) } }
    fun completeSipCard(skipped: Boolean) { sipDeckEngine.completeCard(skipped); _state.update { it.copy(sipDeck = sipDeckEngine.state) } }
    fun adjustSip(playerId: String, delta: Int) { if (delta >= 0) sipDeckEngine.incrementSips(playerId, delta) else sipDeckEngine.decrementSips(playerId, -delta); _state.update { it.copy(sipDeck = sipDeckEngine.state) } }
    fun cureVirus(cardId: String) { sipDeckEngine.cureVirus(cardId); _state.update { it.copy(sipDeck = sipDeckEngine.state) } }
    fun drawBuzzTapCard(): BuzzTapCard? = buzzTapEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(buzzTap = buzzTapEngine.state) } }
    fun completeBuzzTapCard(skipped: Boolean) { buzzTapEngine.completeCard(skipped); _state.update { it.copy(buzzTap = buzzTapEngine.state) } }
    fun configureBuzzTap(categories: Set<BuzzTapCategory>, intensity: DrinkIntensity, twoPlayerOnly: Boolean, adult: Boolean) { buzzTapEngine.configure(categories, intensity, 1.0, twoPlayerOnly, adult); _state.update { it.copy(buzzTap = buzzTapEngine.state, adultModeEnabled = adult) } }
    fun drawWayQuestCard(): WayQuestCard? = wayQuestEngine.drawNext(deckPlayers()).also { _state.update { st -> st.copy(wayQuest = wayQuestEngine.state) } }
    fun recordWayQuestWinner(playerId: String?) { wayQuestEngine.recordWinner(playerId); _state.update { it.copy(wayQuest = wayQuestEngine.state) } }
    fun setWayQuestCategories(cats: Set<WayQuestCategory>) { wayQuestEngine.setCategories(cats); _state.update { it.copy(wayQuest = wayQuestEngine.state) } }
    fun drawFactQuestCard(): FactQuestCard? = factQuestEngine.drawNext().also { _state.update { st -> st.copy(factQuest = factQuestEngine.state) } }
    fun setFactQuestCategories(cats: Set<FactQuestCategory>) { factQuestEngine.setCategories(cats); _state.update { it.copy(factQuest = factQuestEngine.state) } }
    fun undoDeck(gameId: String): Boolean {
        val ok = when (gameId) { "sipdeck" -> sipDeckEngine.undo(); "buzztap" -> buzzTapEngine.undo(); "wayquest" -> wayQuestEngine.undo(); "factquest" -> factQuestEngine.undo(); else -> false }
        _state.update { it.copy(sipDeck = sipDeckEngine.state, buzzTap = buzzTapEngine.state, wayQuest = wayQuestEngine.state, factQuest = factQuestEngine.state) }
        return ok
    }
    private fun syncDeckConfigs() {
        val adult = _state.value.adultModeEnabled
        sipDeckEngine.updateFilter(sipDeckEngine.state.filter.copy(adultModeEnabled = adult))
        buzzTapEngine.configure(adultModeEnabled = adult)
        _state.update { it.copy(sipDeck = sipDeckEngine.state, buzzTap = buzzTapEngine.state, wayQuest = wayQuestEngine.state, factQuest = factQuestEngine.state) }
    }

    // --- Sudoku ---

    fun startSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, mode: SudokuMode = SudokuMode.CLASSIC, theme: SudokuTheme = SudokuTheme.AETHER, seed: String = "nexscore:${System.currentTimeMillis()}") {
        val board = sudokuOps.newBoard(variant, difficulty, mode, theme, seed)
        _state.update { it.copy(sudoku = board, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(difficulty), sudokuVersion = it.sudokuVersion + 1) }
    }
    fun startDailySudoku(variant: SudokuVariant = SudokuVariant.STANDARD_9X9, difficulty: SudokuDifficulty = SudokuDifficulty.MEDIUM) {
        val board = sudokuOps.newDaily(variant, difficulty)
        _state.update { it.copy(sudoku = board, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(difficulty), statusMessage = "Daily Sudoku loaded", sudokuVersion = it.sudokuVersion + 1) }
    }
    fun startSudokuCampaignLevel(levelId: Int) {
        val board = sudokuOps.newCampaign(levelId)
        _state.update { it.copy(sudoku = board, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(board.difficulty), sudokuVersion = it.sudokuVersion + 1) }
    }
    fun selectSudokuCell(row: Int, col: Int) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(selectedRow = row, selectedCol = col)) }
    fun toggleSudokuNotes() = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(notesMode = !cur.sudoku.notesMode)) }
    fun setSudokuTheme(theme: SudokuTheme) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(theme = theme)) }
    fun inputSudokuDigit(digit: Int) { var save = false; _state.update { cur -> val (n, s) = sudokuOps.applyDigit(cur, digit); save = s; n }; if (save) saveToDisk() }
    fun undoSudoku() = _state.update(sudokuOps::undo)
    fun redoSudoku() = _state.update(sudokuOps::redo)
    fun tickSudokuTimer() = _state.update(sudokuOps::tick)
    fun requestSudokuHint(): SudokuHintResult? = _state.value.sudoku?.let { b ->
        sudokuOps.findHint(b)?.also { h -> _state.update { it.copy(sudoku = b.copy(hasUsedHint = true, highlightedHintCell = h.cellIndex, lastHint = h.hint), sudokuHint = h) } }
    }
    fun encodeSudokuShare(): String? = sudokuOps.encode(_state.value.sudoku)
    fun importSudokuShare(code: String): Boolean = sudokuOps.decode(code)?.let { d ->
        _state.update { it.copy(sudoku = d, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, statusMessage = "Imported shared puzzle") }; true
    } ?: false

    // --- Digital AI-bot & human play (all 7 engines) ---

    fun setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }

    fun startDigitalGame(gameId: String) {
        val ids = activePlayerIds().ifEmpty { listOf("p1", "p2", "p3", "p4") }
        when (gameId) {
            "wizard_digital" -> wizardDigitalState = wizardDigital.initializeGame((ids + listOf("p2", "p3")).distinct().take(4), totalRounds = 5)
            "qwixx_digital" -> qwixxDigitalState = qwixxDigital.rollDice(qwixxDigital.initializeGame(ids.take(4)))
            "kniffel_digital" -> kniffelDigitalState = kniffelDigital.rollDice(kniffelDigital.initializeGame(ids.take(4)))
            "arschloch_digital" -> arschlochDigitalState = arschlochDigital.initializeGame((ids + listOf("p2", "p3", "p4")).distinct().take(4))
            "phase10_digital" -> phase10DigitalState = phase10Digital.initializeGame((ids + listOf("p2")).distinct().take(4))
            "romme_digital" -> rommeDigitalState = rommeDigital.initializeGame((ids + listOf("p2")).distinct().take(4))
            "schafkopf_digital" -> schafkopfDigitalState = schafkopfDigital.initializeGame((ids + listOf("p2", "p3", "p4")).distinct().take(4))
        }
        bumpDigital()
    }

    fun playBotTurn(gameId: String) {
        val diff = _state.value.botDifficulty
        when (gameId) {
            "wizard_digital" -> wizardDigitalState = wizardDigitalState?.let { NexScoreDigitalActions.stepWizardBot(this, it, diff) }
            "qwixx_digital" -> qwixxDigitalState = qwixxDigitalState?.let { NexScoreDigitalActions.stepQwixxBot(this, it, diff) }
            "kniffel_digital" -> kniffelDigitalState = kniffelDigitalState?.let { NexScoreDigitalActions.stepKniffelBot(this, it, diff) }
            "arschloch_digital" -> arschlochDigitalState = arschlochDigitalState?.let { NexScoreDigitalActions.stepArschlochBot(this, it, diff) }
            "phase10_digital" -> phase10DigitalState = phase10DigitalState?.let { NexScoreDigitalActions.stepPhase10Bot(this, it, diff) }
            "romme_digital" -> rommeDigitalState = rommeDigitalState?.let { NexScoreDigitalActions.stepRommeBot(this, it, diff) }
            "schafkopf_digital" -> schafkopfDigitalState = schafkopfDigitalState?.let { NexScoreDigitalActions.stepSchafkopfBot(this, it, diff) }
        }
        bumpDigital()
    }

    fun wizardHumanBid(bid: Int) { wizardDigitalState?.let { st -> NexScoreDigitalActions.playHumanWizardBid(this, st, bid)?.let { wizardDigitalState = it; bumpDigital() } } }
    fun wizardHumanPlayCard(card: WizardCard) { wizardDigitalState?.let { st -> NexScoreDigitalActions.playHumanWizardCard(this, st, card)?.let { wizardDigitalState = it; bumpDigital() } } }
    fun wizardNextRound() { wizardDigitalState?.let { if (it.phase == WizardPhase.SCORING) { wizardDigitalState = wizardDigital.startNextRound(it); bumpDigital() } } }
    fun qwixxHumanCrossWhite(color: de.faserf.nexscore.digital.QwixxColor) { qwixxDigitalState?.let { st -> NexScoreDigitalActions.playHumanQwixxWhite(this, st, color)?.let { qwixxDigitalState = it; bumpDigital() } } }
    fun qwixxHumanCrossColor(color: de.faserf.nexscore.digital.QwixxColor, sum: Int) { qwixxDigitalState?.let { st -> NexScoreDigitalActions.playHumanQwixxColor(this, st, color, sum)?.let { qwixxDigitalState = it; bumpDigital() } } }
    fun qwixxHumanSkip() { qwixxDigitalState?.let { qwixxDigitalState = qwixxDigital.skipPhase(it); bumpDigital() } }
    fun qwixxHumanEndTurn() { qwixxDigitalState?.let { qwixxDigitalState = qwixxDigital.endTurn(it); bumpDigital() } }
    fun qwixxHumanRoll() { qwixxDigitalState?.let { if (it.phase == QwixxPhase.ROLLING) { qwixxDigitalState = qwixxDigital.rollDice(it); bumpDigital() } } }
    fun kniffelHumanRoll() { kniffelDigitalState?.let { if (it.rollsLeft > 0) { kniffelDigitalState = kniffelDigital.rollDice(it); bumpDigital() } } }
    fun kniffelHumanToggleHold(idx: Int) { kniffelDigitalState?.let { st -> NexScoreDigitalActions.playHumanKniffelHold(this, st, idx)?.let { kniffelDigitalState = it; bumpDigital() } } }
    fun kniffelHumanScore(cat: de.faserf.nexscore.digital.KniffelCategory) { kniffelDigitalState?.let { st -> NexScoreDigitalActions.playHumanKniffelScore(this, st, cat)?.let { kniffelDigitalState = it; bumpDigital() } } }
    fun arschlochHumanPlay(cards: List<PlayingCard>) { arschlochDigitalState?.let { st -> NexScoreDigitalActions.playHumanArschloch(this, st, cards)?.let { arschlochDigitalState = it; bumpDigital() } } }
    fun arschlochHumanPass() { arschlochDigitalState?.let { if (it.currentPileRank > 0) { arschlochDigitalState = arschlochDigital.pass(it, it.currentPlayerId); bumpDigital() } } }
    fun arschlochNextRound() { arschlochDigitalState?.let { if (it.phase == ArschlochPhase.ROUND_END) { arschlochDigitalState = arschlochDigital.dealRound(it.copy(roundNumber = it.roundNumber + 1), applyExchange = true); bumpDigital() } } }
    fun phase10HumanDrawPile() { phase10DigitalState?.let { runCatching { phase10Digital.drawFromPile(it, it.currentPlayerId) }.getOrNull()?.let { next -> phase10DigitalState = next; bumpDigital() } } }
    fun phase10HumanDrawDiscard() { phase10DigitalState?.let { runCatching { phase10Digital.drawFromDiscard(it, it.currentPlayerId) }.getOrNull()?.let { next -> phase10DigitalState = next; bumpDigital() } } }
    fun phase10HumanLayPhase() { phase10DigitalState?.let { st -> val ps = st.playerStates[st.currentPlayerId] ?: return; val m = phase10Digital.findPhaseGroups(ps.hand, ps.currentPhase) ?: return; runCatching { phase10Digital.layDownPhase(st, st.currentPlayerId, m) }.getOrNull()?.let { phase10DigitalState = it; bumpDigital() } } }
    fun phase10HumanDiscard(card: Phase10Card) { phase10DigitalState?.let { st -> NexScoreDigitalActions.playHumanPhase10Discard(this, st, card)?.let { phase10DigitalState = it; bumpDigital() } } }
    fun phase10NextRound() { phase10DigitalState?.let { if (it.phase == Phase10GamePhase.ROUND_END) { phase10DigitalState = phase10Digital.startNextRound(it); bumpDigital() } } }
    fun rommeHumanDrawPile() { rommeDigitalState?.let { runCatching { rommeDigital.drawFromPile(it, it.currentPlayerId) }.getOrNull()?.let { next -> rommeDigitalState = next; bumpDigital() } } }
    fun rommeHumanDrawDiscard() { rommeDigitalState?.let { runCatching { rommeDigital.drawFromDiscard(it, it.currentPlayerId) }.getOrNull()?.let { next -> rommeDigitalState = next; bumpDigital() } } }
    fun rommeHumanMeldAuto() { rommeDigitalState?.let { st -> val ps = st.playerStates[st.currentPlayerId] ?: return; val c = rommeDigital.findCandidateMelds(ps.hand); if (c.isEmpty()) return; runCatching { rommeDigital.meldGroups(st, st.currentPlayerId, c) }.getOrNull()?.let { rommeDigitalState = it; bumpDigital() } } }
    fun rommeHumanDiscard(card: RommeCard) { rommeDigitalState?.let { st -> NexScoreDigitalActions.playHumanRommeDiscard(this, st, card)?.let { rommeDigitalState = it; bumpDigital() } } }
    fun schafkopfHumanContract(contract: SchafkopfContract, suit: BavarianSuit? = null) { schafkopfDigitalState?.let { st -> NexScoreDigitalActions.playHumanSchafkopfContract(this, st, contract, suit)?.let { schafkopfDigitalState = it; bumpDigital() } } }
    fun schafkopfHumanPlayCard(card: BavarianCard) { schafkopfDigitalState?.let { st -> NexScoreDigitalActions.playHumanSchafkopfCard(this, st, card)?.let { schafkopfDigitalState = it; bumpDigital() } } }
    fun schafkopfNextRound() { schafkopfDigitalState?.let { if (it.phase == SchafkopfPhase.SCORING) { schafkopfDigitalState = schafkopfDigital.startNextRound(it); bumpDigital() } } }
    private fun bumpDigital() = _state.update { it.copy(digitalVersion = it.digitalVersion + 1) }

    // --- Multiplayer & Persistence ---

    fun generateRoomCode(seed: Long? = null): String = roomClient.generateRoomCode(seed)
    fun isValidRoomCode(code: String): Boolean = roomClient.isValidRoomCode(code)
    fun hostRoom(wsUrlOverride: String = ""): String = roomClient.hostRoom(wsUrlOverride, _state.value.activeGameId ?: "generic", _state.value.players.firstOrNull()?.name ?: "Android Host", _state.value.players.firstOrNull()?.id ?: "android_host")
    fun joinRoom(code: String, wsUrlOverride: String = ""): Boolean = roomClient.joinRoom(code, wsUrlOverride, _state.value.players.firstOrNull()?.name ?: "Android Player", _state.value.players.firstOrNull()?.id ?: "android_player")
    fun leaveRoom() = roomClient.leaveRoom()

    fun broadcastStateSummary(gameType: String, scores: Map<String, Int>) {
        roomClient.broadcastState(JSONObject().put("gameType", gameType).put("scores", JSONObject(scores)))
    }

    fun applyRemoteState(remote: JSONObject) {
        val scoresObj = remote.optJSONObject("scores")
        val gameType = remote.optString("gameType")
        if (gameType == "volleyball" && scoresObj != null) {
            val teamA = scoresObj.optInt("teamA", _state.value.volleyball.currentSet.scoreA)
            val teamB = scoresObj.optInt("teamB", _state.value.volleyball.currentSet.scoreB)
            _state.update { cur ->
                val sets = cur.volleyball.sets.toMutableList()
                val idx = cur.volleyball.currentSetIndex
                if (idx in sets.indices) sets[idx] = sets[idx].copy(scoreA = teamA, scoreB = teamB)
                cur.copy(volleyball = cur.volleyball.copy(sets = sets), statusMessage = "Synced volleyball $teamA:$teamB")
            }
        } else if (gameType.isNotBlank() && scoresObj != null) {
            _state.update { it.copy(statusMessage = "Remote $gameType update received") }
        }
    }

    fun saveToDisk() = NexScorePersistence.save(storageFile, _state.value)
}
