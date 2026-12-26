// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.core.*
import de.faserf.nexscore.decks.*
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import de.faserf.nexscore.sudoku.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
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
    val scoreboardVersion: Int = 0,
    val volleyballState: VolleyballGameState = VolleyballGameState(),
    val volleyballTeamAOverride: String? = null,
    val volleyballTeamBOverride: String? = null,
    val volleyballSignatures: List<SignaturePath> = emptyList(),
    val volleyballReportSummary: String = "",
    val volleyballPdfPath: String = "",
    val activeScoreboardScores: Map<String, Int> = emptyMap(),
    val activeScoreboardSummary: String = "",
    val sudokuState: SudokuBoardState = SudokuGeneratorAndCampaign.generateCampaignLevel(1),
    val sudokuCanUndo: Boolean = false,
    val sudokuCanRedo: Boolean = false,
    val sudokuHintText: String = "",
    val sudokuShareCode: String = "",
    val selectedCampaignLevel: Int = 1,
    val activeDeckType: DeckType = DeckType.SIPDECK,
    val deckLanguage: DeckLanguage = DeckLanguage.EN,
    val adultModeEnabled: Boolean = false,
    val sipDeckFilter: SipDeckFilter = SipDeckFilter(adultModeEnabled = false),
    val buzzTapCategories: Set<BuzzTapCategory> = BuzzTapCategory.entries.toSet(),
    val buzzTapIntensity: DrinkIntensity = DrinkIntensity.NORMAL,
    val buzzTapTwoPlayerOnly: Boolean = false,
    val wayQuestCategories: Set<WayQuestCategory> = WayQuestCategory.entries.toSet(),
    val factQuestCategories: Set<FactQuestCategory> = FactQuestCategory.entries.toSet(),
    val deckCardTitle: String = "",
    val deckCardSubtitle: String = "",
    val deckCardEmoji: String = "",
    val deckCardSips: Int = 0,
    val deckCardIsHydration: Boolean = false,
    val deckCardIsVirus: Boolean = false,
    val deckCardExplanation: String = "",
    val deckCardSourceUrl: String = "",
    val deckCardCount: Int = 0,
    val deckSips: Map<String, Int> = emptyMap(),
    val deckCanUndo: Boolean = false,
    val selectedDigitalId: String = "wizard_digital",
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
    val digitalRound: Int = 0,
    val digitalPhase: String = "READY",
    val digitalScores: Map<String, Int> = emptyMap(),
    val digitalSnapshot: DigitalSnapshot = DigitalSnapshot(),
    val hubRoomCode: String = "",
    val hubIsHost: Boolean = false,
    val hubConnected: Boolean = false,
    val hubStatus: String = "Disconnected",
    val hubPeers: List<String> = emptyList(),
    val hubLastEvent: String = "",
    val hubRemoteStateJson: String = "{}",
    val statusMessage: String = "",
)

/** Compose Desktop coordinator wrapping all `de.faserf:nexscore-core` engines, persistence, and Hub sync. */
class DesktopNexScoreController(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val http: OkHttpClient = OkHttpClient(),
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    seed: Long = 42L,
) : Closeable {
    private val storageFile: Path = dataDir.resolve("nexscore.json")
    internal val engines = DesktopNexScoreEngines(seed = seed)
    private val sipDeck by lazy { SipDeckEngine(seed = seed) }
    private val buzzTap by lazy { BuzzTapEngine(seed = seed) }
    private val wayQuest by lazy { WayQuestEngine(seed = seed) }
    private val factQuest by lazy { FactQuestEngine(seed = seed) }
    private var sudokuHistory = UndoRedoStack.of(SudokuGeneratorAndCampaign.generateCampaignLevel(1))
    private var roomSocket: WebSocket? = null
    private val localPeerId = "desk-${UUID.randomUUID().toString().take(8)}"

    private val _state = MutableStateFlow(DesktopNexScoreState())
    val state: StateFlow<DesktopNexScoreState> = _state.asStateFlow()

    init {
        loadFromDisk()
        engines.initScoreboards(activePlayerIds())
        engines.resetDigital(_state.value.selectedDigitalId, activePlayerIds())
        val initialBoard = _state.value.sudokuState
        sudokuHistory = UndoRedoStack.of(initialBoard)
        _state.update { it.copy(volleyballState = engines.volleyball.state, sudokuShareCode = SudokuShareCodec.encode(initialBoard)) }
        syncDeckConfigs()
        syncScoreboardSnapshot()
        syncDigitalSnapshot()
    }

    fun selectSection(section: NexScoreSection) = _state.update { it.copy(activeSection = section) }
    fun selectCategory(category: GameCategory?) = _state.update { it.copy(selectedCategory = category) }
    fun activePlayerIds(): List<String> = _state.value.players.filterNot { it.isDeleted }.map { it.id }.ifEmpty { DEFAULT_BOTS }
    fun playerName(id: String): String = _state.value.players.firstOrNull { it.id == id }?.name ?: id

    fun addPlayer(name: String, emoji: String? = null, avatarColor: String = "#4F46E5"): Player? {
        val trimmed = name.trim().ifEmpty { return null }
        val player = Player("p-${UUID.randomUUID().toString().take(8)}", trimmed, avatarColor, emoji)
        _state.update { it.copy(players = it.players + player, statusMessage = "Added $trimmed") }
        engines.syncRosterToScoreboards(activePlayerIds()); syncScoreboardSnapshot(); saveToDisk()
        return player
    }

    fun removePlayer(playerId: String) {
        _state.update { s -> s.copy(players = s.players.filterNot { it.id == playerId }, groups = s.groups.map { g -> g.copy(playerIds = g.playerIds.filterNot { it == playerId }) }, statusMessage = "Removed player") }
        engines.syncRosterToScoreboards(activePlayerIds()); syncScoreboardSnapshot(); saveToDisk()
    }

    fun addGroup(name: String, memberIds: List<String>): PlayerGroup? {
        val trimmed = name.trim().ifEmpty { return null }
        val group = PlayerGroup("g-${UUID.randomUUID().toString().take(8)}", trimmed, memberIds.distinct())
        _state.update { it.copy(groups = it.groups + group, statusMessage = "Created group $trimmed") }
        saveToDisk(); return group
    }

    fun updateGroup(groupId: String, name: String, memberIds: List<String>) {
        val trimmed = name.trim().ifEmpty { return }
        _state.update { s -> s.copy(groups = s.groups.map { if (it.id == groupId) it.copy(name = trimmed, playerIds = memberIds.distinct()) else it }, statusMessage = "Updated group $trimmed") }
        saveToDisk()
    }

    fun removeGroup(groupId: String) {
        _state.update { s -> s.copy(groups = s.groups.filterNot { it.id == groupId }, statusMessage = "Removed group") }
        saveToDisk()
    }

    fun recordCompletedSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}"): GameSession {
        val now = Instant.now().toString()
        val session = GameSession("s-${UUID.randomUUID().toString().take(8)}", gameType, now, now, 0L, scores.keys.toList(), scores, gameDataJson, null, true)
        _state.update { s -> val updated = s.sessions + session; s.copy(sessions = updated, leaderboards = rebuildLeaderboards(s.players, updated), statusMessage = "Saved $gameType session") }
        saveToDisk(); return session
    }

    fun saveCurrentScoreboardSession(): GameSession {
        val s = _state.value
        val scores = if (s.selectedScoreboardId.startsWith("volleyball")) mapOf(effectiveTeamA() to s.volleyballState.currentSet.scoreA, effectiveTeamB() to s.volleyballState.currentSet.scoreB) else s.activeScoreboardScores
        return recordCompletedSession(s.selectedScoreboardId, scores)
    }

    fun saveCurrentDigitalSession(): GameSession = recordCompletedSession(_state.value.selectedDigitalId, _state.value.digitalScores)

    // --- Scoreboards (all 11) ---
    fun selectScoreboard(id: String) {
        if (id !in SCOREBOARD_IDS) return
        val rs = if (id == "volleyball_beach") VolleyballRuleSet.BEACH else if (id == "volleyball" && engines.volleyball.state.ruleSet == VolleyballRuleSet.BEACH) VolleyballRuleSet.DVV else null
        if (rs != null && engines.volleyball.state.ruleSet != rs) setupVolleyball(rs, effectiveTeamA(), effectiveTeamB())
        _state.update { it.copy(selectedScoreboardId = id) }; syncScoreboardSnapshot()
    }
    fun undoScoreboard(id: String = _state.value.selectedScoreboardId): Boolean = engines.undoScoreboard(id).also { if (it) syncScoreboardSnapshot() }
    fun redoScoreboard(id: String = _state.value.selectedScoreboardId): Boolean = engines.redoScoreboard(id).also { if (it) syncScoreboardSnapshot() }
    fun setWizardVariant(v: WizardScoringVariant, cannotEqual: Boolean, anniversary: Boolean) { engines.setWizardVariant(activePlayerIds(), v, cannotEqual, anniversary); syncScoreboardSnapshot() }
    fun addWizardRound(bids: Map<String, Int>, tricks: Map<String, Int>, blownTricks: Int = 0) { engines.addWizardRound(bids, tricks, blownTricks); syncScoreboardSnapshot() }
    fun crossQwixxNumber(pid: String, color: ScoreQwixxColor, number: Int): Boolean = engines.crossQwixx(pid, color, number).also { syncScoreboardSnapshot() }
    fun addQwixxMisthrow(pid: String): Boolean = engines.addQwixxMisthrow(pid).also { syncScoreboardSnapshot() }
    fun lockQwixxRow(color: ScoreQwixxColor) { engines.lockQwixxRow(color); syncScoreboardSnapshot() }
    fun setQwixxVariant(variant: QwixxVariant) { engines.setQwixxVariant(variant); syncScoreboardSnapshot() }
    fun addSchafkopfRound(type: SchafkopfGameType, activeId: String, partnerId: String?, points: Int, schneider: Boolean, schwarz: Boolean, runners: Int, tariffCents: Int, bock: Boolean) {
        engines.addSchafkopfRound(type, activeId, partnerId, points, schneider, schwarz, runners, tariffCents, bock); syncScoreboardSnapshot()
    }
    fun recordKniffelScore(pid: String, cat: ScoreKniffelCategory, score: Int): Boolean = engines.recordKniffel(pid, cat, score).also { syncScoreboardSnapshot() }
    fun addKniffelBonus(pid: String): Boolean = engines.addKniffelBonus(pid).also { syncScoreboardSnapshot() }
    fun recordArschlochRound(finishOrder: Map<String, Int>) { engines.recordArschlochRound(finishOrder); syncScoreboardSnapshot() }
    fun arschlochExchangePrompts(): List<CardExchangePrompt> = engines.arschlochBoard.cardExchangePrompts(activePlayerIds().associateWith(::playerName))
    fun initDarts(target: Int, finish: DartsFinishType) { engines.initDarts(activePlayerIds(), target, finish); syncScoreboardSnapshot() }
    fun addDartsDirect(pid: String, score: Int): Boolean = engines.addDartsDirect(pid, score).also { ok -> _state.update { it.copy(statusMessage = if (ok) "Darts: $score logged" else "BUST!") }; syncScoreboardSnapshot() }
    fun addDartsThrows(pid: String, throws: List<DartThrow>): Boolean = engines.addDartsThrows(pid, throws).also { ok -> _state.update { it.copy(statusMessage = if (ok) "Throws logged" else "BUST!") }; syncScoreboardSnapshot() }
    fun dartsCheckout(pid: String): List<String>? = engines.dartsBoard.checkoutSuggestionFor(pid)
    fun initPhase10(variant: Phase10Variant) { engines.initPhase10(activePlayerIds(), variant); syncScoreboardSnapshot() }
    fun recordPhase10Round(pid: String, penalty: Int, completed: Boolean): Boolean = engines.recordPhase10Round(pid, penalty, completed).also { syncScoreboardSnapshot() }
    fun addRommeRound(winnerId: String, penalties: Map<String, Int>, isHandRomme: Boolean) { engines.addRommeRound(winnerId, penalties, isHandRomme); syncScoreboardSnapshot() }
    fun quickAddGeneric(pid: String, delta: Int): Boolean = engines.quickAddGeneric(pid, delta).also { syncScoreboardSnapshot() }

    // --- Volleyball ---
    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        engines.volleyball.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        val sbId = if (ruleSet == VolleyballRuleSet.BEACH) "volleyball_beach" else "volleyball"
        _state.update { it.copy(selectedScoreboardId = sbId, volleyballState = engines.volleyball.state, volleyballTeamAOverride = null, volleyballTeamBOverride = null, volleyballSignatures = emptyList(), volleyballReportSummary = "", volleyballPdfPath = "") }
        syncScoreboardSnapshot()
    }
    fun renameVolleyballTeams(teamA: String, teamB: String) {
        val a = teamA.trim().ifBlank { "Team A" }; val b = teamB.trim().ifBlank { "Team B" }
        _state.update { it.copy(volleyballTeamAOverride = a, volleyballTeamBOverride = b, statusMessage = "Renamed teams: $a vs $b") }
        syncScoreboardSnapshot()
    }
    fun effectiveTeamA(): String = _state.value.volleyballTeamAOverride ?: engines.volleyball.state.teamAName
    fun effectiveTeamB(): String = _state.value.volleyballTeamBOverride ?: engines.volleyball.state.teamBName
    fun addVolleyballPoint(team: String): Boolean = engines.volleyball.addPoint(team, Instant.now().toString()).also { if (it) { syncScoreboardSnapshot(); broadcastVolleyballState() } }
    fun removeVolleyballPoint(team: String): Boolean = engines.volleyball.removePoint(team).also { if (it) syncScoreboardSnapshot() }
    fun undoVolleyball(): Boolean = engines.volleyball.undo().also { if (it) syncScoreboardSnapshot() }
    fun redoVolleyball(): Boolean = engines.volleyball.redo().also { if (it) syncScoreboardSnapshot() }
    fun confirmVolleyballSideSwitch() { engines.volleyball.confirmSideSwitch(); syncScoreboardSnapshot() }
    fun takeVolleyballTimeout(team: String): Boolean = engines.volleyball.takeTimeout(team, Instant.now().toString()).also { ok -> _state.update { it.copy(volleyballState = engines.volleyball.state, statusMessage = if (ok) "Timeout $team" else "No timeouts left") } }
    fun saveVolleyballSignature(sig: SignaturePath) = _state.update { s -> s.copy(volleyballSignatures = s.volleyballSignatures.filterNot { it.signerRole == sig.signerRole } + sig, statusMessage = "Saved ${sig.signerRole} signature") }
    fun buildVolleyballReport(): String {
        val st = engines.volleyball.state.copy(teamAName = effectiveTeamA(), teamBName = effectiveTeamB())
        return VolleyballScoreEngine.buildMatchReportSummary(st, _state.value.volleyballSignatures).summaryText.also { txt -> _state.update { it.copy(volleyballReportSummary = txt) } }
    }
    fun exportVolleyballPdfToHub(): Result<Path> {
        val req = buildAuthorizedPost("/api/v1/nexscore/volleyball/pdf", buildVolleyballPdfPayload())
            ?: return Result.failure<Path>(IllegalStateException("Configure Hub URL in Settings")).also { _state.update { s -> s.copy(statusMessage = "Configure Hub URL in Settings") } }
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return Result.failure<Path>(IOException("PDF export failed: HTTP ${resp.code}")).also { _state.update { s -> s.copy(statusMessage = "PDF export failed: HTTP ${resp.code}") } }
                val bytes = resp.body?.bytes() ?: return Result.failure(IOException("Empty PDF response"))
                val outFile = dataDir.resolve("exports").also { Files.createDirectories(it) }.resolve("volleyball-${System.currentTimeMillis()}.pdf")
                Files.write(outFile, bytes)
                _state.update { it.copy(volleyballPdfPath = outFile.toString(), statusMessage = "PDF saved: ${outFile.fileName}") }
                Result.success(outFile)
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Volleyball PDF export failed" }
            _state.update { it.copy(statusMessage = "PDF export error: ${ex.message}") }; Result.failure(ex)
        }
    }
    private fun buildVolleyballPdfPayload(): JSONObject {
        val vb = engines.volleyball.state
        val sigObj = JSONObject()
        _state.value.volleyballSignatures.forEach { sig ->
            val key = when { sig.signerRole.contains("A", true) -> "captain_a"; sig.signerRole.contains("B", true) -> "captain_b"; else -> "referee" }
            val strokes = JSONArray(); var cur = JSONArray()
            sig.points.forEach { pt ->
                if (pt.isStrokeStart && cur.length() > 0) { strokes.put(cur); cur = JSONArray() }
                cur.put(JSONArray().put(pt.x.toDouble()).put(pt.y.toDouble()))
            }
            if (cur.length() > 0) strokes.put(cur)
            sigObj.put(key, strokes)
        }
        return JSONObject().put("ruleset", if (vb.ruleSet == VolleyballRuleSet.BEACH) "Beach" else vb.ruleSet.name)
            .put("team_a", effectiveTeamA()).put("team_b", effectiveTeamB())
            .put("sets", JSONArray(vb.sets.mapIndexed { i, s -> JSONObject().put("set_number", i + 1).put("score_a", s.scoreA).put("score_b", s.scoreB).put("timeouts_a", s.timeoutsTakenA).put("timeouts_b", s.timeoutsTakenB) }))
            .put("signatures", sigObj)
    }

    // --- Sudoku (variants, modes, themes, daily, undo/redo, selected cell sync, share codec) ---
    fun newSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, mode: SudokuMode = _state.value.sudokuState.mode, theme: SudokuTheme = _state.value.sudokuState.theme, seed: String = UUID.randomUUID().toString()) =
        resetSudoku(SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, seed, mode, theme))
    fun startDailySudoku(dateStr: String = LocalDate.now().toString()) =
        resetSudoku(SudokuGeneratorAndCampaign.generateDaily(dateStr, _state.value.sudokuState.variant, _state.value.sudokuState.difficulty).copy(mode = _state.value.sudokuState.mode, theme = _state.value.sudokuState.theme))
    fun setSudokuMode(mode: SudokuMode) = newSudoku(_state.value.sudokuState.variant, _state.value.sudokuState.difficulty, mode = mode)
    fun setSudokuTheme(theme: SudokuTheme) = pushSudoku(_state.value.sudokuState.copy(theme = theme))
    fun loadCampaignLevel(levelId: Int) {
        val clamped = levelId.coerceIn(1, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
        _state.update { it.copy(selectedCampaignLevel = clamped) }
        resetSudoku(SudokuGeneratorAndCampaign.generateCampaignLevel(clamped).copy(theme = _state.value.sudokuState.theme))
    }
    fun selectSudokuCell(row: Int, col: Int) {
        val b = _state.value.sudokuState
        if (row !in 0 until b.variant.size || col !in 0 until b.variant.size) return
        _state.update { it.copy(sudokuState = b.copy(selectedRow = row, selectedCol = col)) }
    }
    fun placeSudokuValue(row: Int, col: Int, value: Int) {
        val next = _state.value.sudokuState.placeValue(row, col, value)
        pushSudoku(next, if (next.isFinished) "Solved!" else "")
    }
    fun undoSudoku(): Boolean {
        if (!sudokuHistory.canUndo) return false
        sudokuHistory = sudokuHistory.undo()
        _state.update { it.copy(sudokuState = sudokuHistory.current, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo) }; return true
    }
    fun redoSudoku(): Boolean {
        if (!sudokuHistory.canRedo) return false
        sudokuHistory = sudokuHistory.redo()
        _state.update { it.copy(sudokuState = sudokuHistory.current, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo) }; return true
    }
    fun toggleSudokuNotes() = _state.update { it.copy(sudokuState = it.sudokuState.copy(notesMode = !it.sudokuState.notesMode)) }
    fun requestSudokuHint(): String {
        val board = _state.value.sudokuState
        val sr = board.selectedRow
        val sc = board.selectedCol
        val sel = if (sr != null && sc != null) sr * board.variant.size + sc else null
        val hint = SudokuSolverAndAnalyzer.findHint(board.grid, board.variant, sel) ?: return ""
        val text = "${hint.hint.name}: r${hint.row + 1}c${hint.col + 1} = ${hint.value}"
        pushSudoku(board.copy(hasUsedHint = true, highlightedHintCell = hint.cellIndex, lastHint = hint.hint), text)
        return text
    }
    fun importSudokuShareCode(code: String): Boolean {
        val decoded = SudokuShareCodec.decode(code) ?: return false
        resetSudoku(decoded, "Imported puzzle"); _state.update { it.copy(sudokuShareCode = code.trim()) }; return true
    }
    private fun resetSudoku(board: SudokuBoardState, hint: String = "") {
        sudokuHistory = UndoRedoStack.of(board)
        _state.update { it.copy(sudokuState = board, sudokuCanUndo = false, sudokuCanRedo = false, sudokuHintText = hint, sudokuShareCode = SudokuShareCodec.encode(board)) }
    }
    private fun pushSudoku(board: SudokuBoardState, hint: String = _state.value.sudokuHintText) {
        sudokuHistory = sudokuHistory.push(board)
        _state.update { it.copy(sudokuState = board, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo, sudokuHintText = hint) }
    }

    // --- Party Decks (18+ gate defaults false) ---
    fun selectDeck(type: DeckType) = _state.update { it.copy(activeDeckType = type, deckCardTitle = "", deckCardSubtitle = "", deckCardEmoji = "", deckCardSips = 0, deckCardIsHydration = false, deckCardIsVirus = false, deckCardExplanation = "", deckCardSourceUrl = "") }.also { syncDeckState() }
    fun setDeckLanguage(lang: DeckLanguage) { _state.update { it.copy(deckLanguage = lang) }; syncDeckState() }
    fun setAdultModeEnabled(enabled: Boolean) { _state.update { it.copy(adultModeEnabled = enabled, sipDeckFilter = it.sipDeckFilter.copy(adultModeEnabled = enabled)) }; syncDeckConfigs() }
    fun updateSipDeckFilter(filter: SipDeckFilter) { sipDeck.updateFilter(filter); _state.update { it.copy(sipDeckFilter = filter, adultModeEnabled = filter.adultModeEnabled) }; syncDeckState() }
    fun configureBuzzTap(categories: Set<BuzzTapCategory> = _state.value.buzzTapCategories, intensity: DrinkIntensity = _state.value.buzzTapIntensity, twoPlayerOnly: Boolean = _state.value.buzzTapTwoPlayerOnly) {
        buzzTap.configure(categories = categories, intensity = intensity, twoPlayerSafeOnly = twoPlayerOnly, adultModeEnabled = _state.value.adultModeEnabled)
        _state.update { it.copy(buzzTapCategories = categories, buzzTapIntensity = intensity, buzzTapTwoPlayerOnly = twoPlayerOnly) }
    }
    fun setWayQuestCategories(cats: Set<WayQuestCategory>) { wayQuest.setCategories(cats); _state.update { it.copy(wayQuestCategories = cats) } }
    fun setFactQuestCategories(cats: Set<FactQuestCategory>) { factQuest.setCategories(cats); _state.update { it.copy(factQuestCategories = cats) } }
    fun drawDeckCard(): Boolean {
        val lang = _state.value.deckLanguage
        val dp = activePlayerIds().map { DeckPlayer(it, playerName(it)) }
        return when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> sipDeck.drawNext(dp)?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, c.isHydration, c.isVirus, c.explanation(lang).orEmpty(), "", sipDeck.state.playedCards.size, sipDeck.state.playerSips, sipDeck.state.canUndo); true } ?: false
            DeckType.BUZZTAP -> buzzTap.drawNext(dp)?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, false, false, c.explanation(lang).orEmpty(), "", buzzTap.state.playedCards.size, buzzTap.state.playerSips, buzzTap.state.canUndo); true } ?: false
            DeckType.WAYQUEST -> wayQuest.drawNext(dp)?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, "", "", wayQuest.state.playedCards.size, wayQuest.state.scores, wayQuest.state.canUndo); true } ?: false
            DeckType.FACTQUEST -> factQuest.drawNext()?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, c.explanation(lang), c.sourceUrl, factQuest.state.playedCards.size, emptyMap(), factQuest.state.canUndo); true } ?: false
        }
    }
    fun completeDeckCard(skipped: Boolean) {
        when (_state.value.activeDeckType) { DeckType.SIPDECK -> { sipDeck.completeCard(skipped); syncDeckState() }; DeckType.BUZZTAP -> { buzzTap.completeCard(skipped); syncDeckState() }; else -> Unit }
    }
    fun undoDeck(): Boolean = when (_state.value.activeDeckType) { DeckType.SIPDECK -> sipDeck.undo(); DeckType.BUZZTAP -> buzzTap.undo(); DeckType.WAYQUEST -> wayQuest.undo(); DeckType.FACTQUEST -> factQuest.undo() }.also { if (it) syncDeckState() }
    private fun syncDeckConfigs() {
        sipDeck.updateFilter(_state.value.sipDeckFilter.copy(adultModeEnabled = _state.value.adultModeEnabled))
        buzzTap.configure(categories = _state.value.buzzTapCategories, intensity = _state.value.buzzTapIntensity, twoPlayerSafeOnly = _state.value.buzzTapTwoPlayerOnly, adultModeEnabled = _state.value.adultModeEnabled)
        syncDeckState()
    }
    private fun syncDeckState() {
        val lang = _state.value.deckLanguage
        when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> sipDeck.state.currentCard?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, c.isHydration, c.isVirus, c.explanation(lang).orEmpty(), "", sipDeck.state.playedCards.size, sipDeck.state.playerSips, sipDeck.state.canUndo) } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = sipDeck.state.playedCards.size, deckSips = sipDeck.state.playerSips, deckCanUndo = sipDeck.state.canUndo) }
            DeckType.BUZZTAP -> buzzTap.state.currentCard?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, false, false, c.explanation(lang).orEmpty(), "", buzzTap.state.playedCards.size, buzzTap.state.playerSips, buzzTap.state.canUndo) } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = buzzTap.state.playedCards.size, deckSips = buzzTap.state.playerSips, deckCanUndo = buzzTap.state.canUndo) }
            DeckType.WAYQUEST -> wayQuest.state.currentCard?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, "", "", wayQuest.state.playedCards.size, wayQuest.state.scores, wayQuest.state.canUndo) } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = wayQuest.state.playedCards.size, deckSips = wayQuest.state.scores, deckCanUndo = wayQuest.state.canUndo) }
            DeckType.FACTQUEST -> factQuest.state.currentCard?.let { c -> updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, c.explanation(lang), c.sourceUrl, factQuest.state.playedCards.size, emptyMap(), factQuest.state.canUndo) } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = factQuest.state.playedCards.size, deckSips = emptyMap(), deckCanUndo = factQuest.state.canUndo) }
        }
    }
    private fun updateDeckCard(emoji: String, cat: String, subtitle: String, sips: Int, hydration: Boolean, virus: Boolean, explanation: String, sourceUrl: String, count: Int, sipsMap: Map<String, Int>, canUndo: Boolean) =
        _state.update { it.copy(deckCardEmoji = emoji, deckCardTitle = "$emoji $cat", deckCardSubtitle = subtitle, deckCardSips = sips, deckCardIsHydration = hydration, deckCardIsVirus = virus, deckCardExplanation = explanation, deckCardSourceUrl = sourceUrl, deckCardCount = count, deckSips = sipsMap, deckCanUndo = canUndo) }

    // --- Digital AI Tables ---
    fun selectDigitalGame(id: String) { if (id !in DIGITAL_IDS) return; _state.update { it.copy(selectedDigitalId = id) }; syncDigitalSnapshot() }
    fun setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }
    fun resetDigitalGame(id: String = _state.value.selectedDigitalId) { engines.resetDigital(id, activePlayerIds()); syncDigitalSnapshot() }
    fun stepDigitalBotTurn() { engines.stepDigital(_state.value.selectedDigitalId, _state.value.botDifficulty, activePlayerIds()); syncDigitalSnapshot() }
    fun nextDigitalRound() { engines.nextDigitalRound(_state.value.selectedDigitalId, activePlayerIds()); syncDigitalSnapshot() }
    fun performDigitalAction(actionId: String) { engines.performDigitalAction(_state.value.selectedDigitalId, actionId, activePlayerIds()); syncDigitalSnapshot() }

    // --- Hub Multiplayer Rooms (REST + strict 5-digit WS) ---
    fun hostHubRoom(gameType: String = _state.value.selectedScoreboardId, hostName: String = playerName(activePlayerIds().first())): Boolean {
        val body = JSONObject().put("game_type", gameType).put("host_name", hostName).put("host_id", localPeerId)
        val req = buildAuthorizedPost("/api/v1/nexscore/rooms", body) ?: return false.also { _state.update { it.copy(hubStatus = "Configure Hub URL in Settings") } }
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) { _state.update { it.copy(hubStatus = "Host failed: HTTP ${resp.code}") }; return false }
                val code = JSONObject(resp.body?.string().orEmpty()).optJSONObject("room")?.optString("code").orEmpty()
                if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Invalid room code returned") }; return false }
                connectHubRoom(code, hostName, isHost = true)
            }
        } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Host room failed" }; _state.update { it.copy(hubStatus = "Error: ${ex.message}") }; false }
    }
    fun joinHubRoom(rawCode: String, playerName: String = playerName(activePlayerIds().first())): Boolean {
        val code = rawCode.trim()
        if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Room code must be 5 digits") }; return false }
        val req = buildAuthorizedPost("/api/v1/nexscore/rooms/$code/join", JSONObject().put("player_name", playerName).put("player_id", localPeerId))
            ?: return false.also { _state.update { it.copy(hubRoomCode = code, hubStatus = "Configure Hub URL in Settings") } }
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) { _state.update { it.copy(hubStatus = "Join failed: HTTP ${resp.code}") }; return false }
                connectHubRoom(code, playerName, isHost = false)
            }
        } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Join room failed" }; _state.update { it.copy(hubStatus = "Error: ${ex.message}") }; false }
    }
    fun connectHubRoom(rawCode: String, peerName: String = "Desktop", isHost: Boolean = false): Boolean {
        val code = rawCode.trim()
        if (!ROOM_CODE_REGEX.matches(code)) { _state.update { it.copy(hubStatus = "Room code must be 5 digits") }; return false }
        val base = hubBaseUrlProvider().trim().trimEnd('/').ifEmpty { _state.update { it.copy(hubRoomCode = code, hubConnected = false, hubStatus = "Configure Hub URL in Settings") }; return false }
        disconnectHubRoom()
        val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val qName = URLEncoder.encode(peerName, StandardCharsets.UTF_8)
        val req = Request.Builder().url("$wsBase/api/v1/nexscore/rooms/$code/ws?player_name=$qName&player_id=$localPeerId")
            .apply { hubTokenProvider().takeIf { it.isNotBlank() }?.let { addHeader("Authorization", "Bearer $it") } }.build()
        _state.update { it.copy(hubRoomCode = code, hubIsHost = isHost, hubStatus = "Connecting to $code...") }
        roomSocket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { _state.update { it.copy(hubConnected = true, hubStatus = "Connected to room $code") } }
            override fun onMessage(webSocket: WebSocket, text: String) = handleHubMessage(text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { _state.update { it.copy(hubConnected = false, hubStatus = "Error: ${t.message ?: "offline"}") } }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { _state.update { it.copy(hubConnected = false, hubStatus = "Disconnected") } }
        })
        return true
    }
    fun sendHubStateUpdate(patch: JSONObject, replace: Boolean = false): Boolean =
        roomSocket?.send(JSONObject().put("type", "state_update").put("state", patch).put("replace", replace).toString()) ?: false
    internal fun handleHubMessage(raw: String) {
        try {
            val msg = JSONObject(raw)
            when (msg.optString("type").lowercase()) {
                "room_snapshot" -> {
                    val room = msg.optJSONObject("room") ?: return
                    val peersArr = room.optJSONArray("players") ?: JSONArray()
                    val peers = (0 until peersArr.length()).mapNotNull { peersArr.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
                    _state.update { it.copy(hubPeers = peers, hubRemoteStateJson = room.optJSONObject("state")?.toString() ?: "{}", hubLastEvent = "Snapshot received (${peers.size} peers)") }
                }
                "state_update" -> msg.optJSONObject("state")?.let { st -> _state.update { it.copy(hubRemoteStateJson = st.toString(), hubLastEvent = "State updated by ${msg.optString("sender_id", "peer")}") } }
                "player_joined" -> { val n = msg.optJSONObject("player")?.optString("name").orEmpty().ifBlank { "Player" }; _state.update { it.copy(hubPeers = (it.hubPeers + n).distinct(), hubLastEvent = "$n joined") } }
                "player_left" -> { val n = msg.optJSONObject("player")?.optString("name").orEmpty(); _state.update { it.copy(hubPeers = it.hubPeers.filterNot { p -> p == n }, hubLastEvent = "$n left") } }
                else -> _state.update { it.copy(hubLastEvent = msg.optString("type", "event")) }
            }
        } catch (ex: RuntimeException) { DesktopLog.w(TAG, ex) { "Invalid Hub WS payload" } }
    }
    private fun broadcastVolleyballState() {
        if (!_state.value.hubConnected) return
        val vb = engines.volleyball.state
        sendHubStateUpdate(JSONObject().put("game", "volleyball").put("teamA", effectiveTeamA()).put("teamB", effectiveTeamB()).put("scoreA", vb.currentSet.scoreA).put("scoreB", vb.currentSet.scoreB).put("setsA", vb.setsWonA).put("setsB", vb.setsWonB))
    }
    private fun buildAuthorizedPost(path: String, body: JSONObject): Request? {
        val base = hubBaseUrlProvider().trim().trimEnd('/').ifEmpty { return null }
        return Request.Builder().url("$base$path").post(body.toString().toRequestBody(JSON_MEDIA))
            .apply { hubTokenProvider().takeIf { it.isNotBlank() }?.let { addHeader("Authorization", "Bearer $it") } }.build()
    }
    fun disconnectHubRoom() {
        roomSocket?.close(1000, "User disconnect"); roomSocket = null
        _state.update { it.copy(hubConnected = false, hubIsHost = false, hubPeers = emptyList(), hubStatus = "Disconnected") }
    }
    override fun close() = disconnectHubRoom()

    private fun syncScoreboardSnapshot() {
        val (scores, summary) = engines.scoreboardSnapshot(_state.value.selectedScoreboardId)
        _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, volleyballState = engines.volleyball.state, activeScoreboardScores = scores, activeScoreboardSummary = summary) }
    }
    private fun syncDigitalSnapshot() {
        val snap = engines.digitalSnapshot(_state.value.selectedDigitalId)
        _state.update { it.copy(digitalRound = snap.round, digitalPhase = snap.phase, digitalScores = snap.scores, digitalSnapshot = snap) }
    }
    private fun rebuildLeaderboards(players: List<Player>, sessions: List<GameSession>): Map<String, List<LeaderboardEntry>> {
        val names = players.associate { it.id to it.name }
        return sessions.filter { it.completed }.groupBy { it.gameType }.mapValues { (_, list) ->
            val stats = linkedMapOf<String, LeaderboardEntry>()
            for (sess in list) {
                val top = sess.scores.values.maxOrNull() ?: continue
                for ((pid, sc) in sess.scores) {
                    val prev = stats[pid] ?: LeaderboardEntry(pid, names[pid] ?: pid)
                    stats[pid] = prev.copy(gamesPlayed = prev.gamesPlayed + 1, wins = prev.wins + if (sc == top) 1 else 0, totalScore = prev.totalScore + sc, bestScore = maxOf(prev.bestScore, sc))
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
        } catch (ex: RuntimeException) { DesktopLog.w(TAG, ex) { "Could not decode nexscore.json" } }
        catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Could not read nexscore.json" } }
    }
    private fun saveToDisk() {
        try {
            DesktopCache.createPrivateDirectories(dataDir)
            val s = _state.value
            val json = NexScoreJsonCodec.encodeBackup(NexScoreBackup(exportedAtIso = Instant.now().toString(), players = s.players, groups = s.groups, sessions = s.sessions, leaderboards = s.leaderboards))
            Files.writeString(storageFile, json, StandardCharsets.UTF_8)
        } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Could not persist nexscore.json" } }
    }

    companion object {
        private const val TAG = "DesktopNexScore"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val ROOM_CODE_REGEX = Regex("^\\d{5}$")
        val DEFAULT_BOTS = listOf("bot-1", "bot-2", "bot-3", "bot-4")
        val SCOREBOARD_IDS = listOf("wizard", "qwixx", "schafkopf", "kniffel", "arschloch", "darts", "phase10", "romme", "generic", "volleyball", "volleyball_beach")
        val DIGITAL_IDS = listOf("wizard_digital", "schafkopf_digital", "arschloch_digital", "kniffel_digital", "qwixx_digital", "romme_digital", "phase10_digital")
    }
}
