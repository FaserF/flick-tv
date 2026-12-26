// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.util.Log
import de.faserf.nexscore.core.GameCatalog
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.NexScoreJsonCodec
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
 * Manages plugin options/gating, 11 scoreboards, Volleyball PDF/Hub sync, 4 party decks,
 * 7 digital AI games (incl. CARD_SWAP), Sudoku campaign/creator/multiplayer, LWW Hub sync,
 * 5-digit Bearer-auth WebSocket rooms, and CUSM-adapted gamification.
 */
class NexScoreController(
    private val storageFile: File? = null,
    private val isPluginEnabledProvider: () -> Boolean = { true },
    hubWsUrlProvider: () -> String = { "" },
    private val optionsProvider: (() -> NexScorePluginOptions)? = null,
    private val hubAuthTokenProvider: () -> String = { "" },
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
    val sudokuMultiplayerEngine = SudokuMultiplayerEngine()

    var wizardDigitalState: WizardState? = null; internal set
    var qwixxDigitalState: QwixxState? = null; internal set
    var kniffelDigitalState: KniffelState? = null; internal set
    var arschlochDigitalState: ArschlochState? = null; internal set
    var phase10DigitalState: Phase10State? = null; internal set
    var rommeDigitalState: RommeState? = null; internal set
    var schafkopfDigitalState: SchafkopfState? = null; internal set

    internal val sudokuOps = NexScoreSudokuOps()
    private val effectiveWsUrlProvider: () -> String = {
        optionsProvider?.invoke()?.hubWsUrl?.takeIf { it.isNotBlank() } ?: hubWsUrlProvider()
    }
    internal val _state = MutableStateFlow(NexScoreUiState(pluginEnabled = isPluginEnabledProvider()))
    val state: StateFlow<NexScoreUiState> = _state.asStateFlow()

    val syncClient = NexScoreSyncClient(okHttpClient, effectiveWsUrlProvider, hubAuthTokenProvider)
    internal val roomClient = NexScoreRoomClient(
        okHttpClient = okHttpClient,
        hubWsUrlProvider = effectiveWsUrlProvider,
        authTokenProvider = hubAuthTokenProvider,
        trustedAuthOriginProvider = hubWsUrlProvider,
        syncEnabledProvider = { _state.value.pluginOptions.enableMultiplayerSync },
        onRoomState = { room -> _state.update { it.copy(room = room) } },
        onStatusMessage = { msg -> _state.update { it.copy(statusMessage = msg) } },
        onRemoteState = { json, gid -> applyRemoteState(json, gid) },
        onSudokuCellClaim = { r, c, v, pid, rel -> applyRemoteSudokuCellClaim(r, c, v, pid, rel) },
        onGamificationAwards = { awards -> applyServerGamificationAwards(awards) },
    )

    init {
        val decoded = NexScorePersistence.load(storageFile)
        val extras = NexScorePersistence.loadExtras(storageFile)
        val loadedStats = NexScorePersistence.loadSudokuStats(storageFile)
        val initialPlayers = decoded?.players?.takeIf { it.isNotEmpty() } ?: listOf(
            Player("p1", "Alice", "#6366F1", "🎯"),
            Player("p2", "Bob", "#10B981", "🎲"),
            Player("p3", "Cara", "#F59E0B", "🃏"),
            Player("p4", "Dan", "#EC4899", "🏆"),
        )
        _state.update {
            it.copy(
                players = initialPlayers,
                groups = decoded?.groups.orEmpty(),
                sessions = decoded?.sessions.orEmpty(),
                leaderboards = decoded?.leaderboards.orEmpty(),
                sudokuStats = loadedStats,
                favorites = extras.favorites,
                campaignProgress = extras.campaignProgress,
                activeSave = extras.activeSave,
                gamificationProfiles = extras.gamificationProfiles,
                syncTombstones = extras.syncTombstones,
                updatedAtMsById = extras.updatedAtMsById,
                lastSyncMs = extras.lastSyncMs,
                sfxEnabled = extras.sfxEnabled,
                hapticsEnabled = extras.hapticsEnabled,
                pureScoreboardMode = extras.pureScoreboardMode,
            )
        }
        applyPluginOptions()
        NexScoreScoreboardSync.initAll(this, activePlayerIds())
        _state.update { it.copy(volleyball = volleyballEngine.state) }
        syncDeckConfigs()
    }

    val catalogEntries: List<GameCatalogEntry> by lazy {
        val base = GameCatalog.ALL_GAMES.toMutableList()
        val vbIdx = base.indexOfFirst { it.id == "volleyball" }
        if (vbIdx >= 0) {
            base[vbIdx] = base[vbIdx].copy(displayName = "Volleyball (DVV / BVV)")
            base.add(
                vbIdx + 1,
                GameCatalogEntry("volleyball_beach", "Beach Volleyball", GameCategory.SCOREBOARD, 4, 4, "🏖️", "Beach Bo3 (21/15) scorer with auto side-switch every 7/5 pts & PDF report."),
            )
        }
        base
    }

    fun applyPluginOptions(override: NexScorePluginOptions? = null) {
        val opts = override ?: optionsProvider?.invoke() ?: return
        _state.update {
            it.copy(
                pluginOptions = opts,
                adultModeEnabled = opts.adultModeEnabled,
                deckLanguage = opts.defaultLanguage,
                enableTts = opts.enableTts,
            )
        }
        syncDeckConfigs()
    }

    fun refreshPluginGate(): Boolean = isPluginEnabledProvider().also { en -> _state.update { it.copy(pluginEnabled = en) } }
    fun selectTab(tab: NexScoreHubTab) = _state.update { it.copy(activeTab = tab) }
    fun setSearchQuery(q: String) = _state.update { it.copy(searchQuery = q) }
    fun toggleFavorite(gameId: String) {
        _state.update { cur -> cur.copy(favorites = if (gameId in cur.favorites) cur.favorites - gameId else cur.favorites + gameId) }
        saveToDisk()
    }
    fun setSfxEnabled(enabled: Boolean) { _state.update { it.copy(sfxEnabled = enabled) }; saveToDisk() }
    fun setHapticsEnabled(enabled: Boolean) { _state.update { it.copy(hapticsEnabled = enabled) }; saveToDisk() }
    fun setPureScoreboardMode(enabled: Boolean) { _state.update { it.copy(pureScoreboardMode = enabled) }; saveToDisk() }
    fun setLeaderboardMode(mode: String) = _state.update { it.copy(leaderboardMode = mode) }
    fun dismissXpAward() = _state.update { it.copy(pendingXpAward = null) }
    fun triggerConfetti() { _state.update { it.copy(confettiTrigger = it.confettiTrigger + 1) }; NexScoreSfx.playWin(_state.value.sfxEnabled) }

    fun openGame(gameId: String?) {
        if (gameId == "career") { _state.update { it.copy(activeGameId = null, activeTab = NexScoreHubTab.CAREER) }; return }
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
        if (gameId != null) {
            val title = catalogEntries.firstOrNull { it.id == gameId }?.displayName ?: gameId
            _state.update { it.copy(activeGameId = gameId, statusMessage = "", dartsBustAlert = null, activeSave = ActiveGameSave(gameId, title, "In progress", Instant.now().toString())) }
        } else {
            _state.update { it.copy(activeGameId = null, statusMessage = "", dartsBustAlert = null) }
        }
    }

    fun resumeActiveGame() { _state.value.activeSave?.let { openGame(it.gameId) } }
    fun clearActiveSave() { _state.update { it.copy(activeSave = null) }; saveToDisk() }

    // --- Players, Groups, Sync, History, Leaderboards ---

    fun addPlayer(name: String, color: String = "#6366F1", emoji: String = "🎮") {
        val clean = name.trim(); if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        val p = Player("p_${UUID.randomUUID().toString().take(6)}", clean, color, emoji)
        _state.update { it.copy(players = it.players + p, updatedAtMsById = it.updatedAtMsById + ("players:${p.id}" to now)) }
        syncPlayersIntoScoreboards(); saveToDisk()
    }

    fun updatePlayer(playerId: String, name: String, emoji: String? = null, color: String? = null) {
        val clean = name.trim(); if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        _state.update { cur ->
            cur.copy(
                players = cur.players.map { if (it.id == playerId) it.copy(name = clean, emoji = emoji ?: it.emoji, avatarColor = color ?: it.avatarColor) else it },
                updatedAtMsById = cur.updatedAtMsById + ("players:$playerId" to now),
            )
        }
        saveToDisk()
    }

    fun removePlayer(playerId: String) {
        val now = System.currentTimeMillis()
        _state.update { cur ->
            cur.copy(
                players = cur.players.filterNot { it.id == playerId },
                groups = cur.groups.map { g -> g.copy(playerIds = g.playerIds.filterNot { it == playerId }) },
                syncTombstones = cur.syncTombstones + ("players:$playerId" to now),
                updatedAtMsById = cur.updatedAtMsById + ("players:$playerId" to now),
            )
        }
        syncClient.deleteRecord("players", playerId, now)
        syncPlayersIntoScoreboards(); saveToDisk()
    }

    fun addGroup(name: String, memberIds: List<String>) {
        val clean = name.trim(); if (clean.isEmpty() || memberIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val g = PlayerGroup("g_${UUID.randomUUID().toString().take(6)}", clean, memberIds.distinct())
        _state.update { it.copy(groups = it.groups + g, updatedAtMsById = it.updatedAtMsById + ("groups:${g.id}" to now)) }
        saveToDisk()
    }

    fun deleteGroup(groupId: String) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                groups = it.groups.filterNot { g -> g.id == groupId },
                syncTombstones = it.syncTombstones + ("groups:$groupId" to now),
                updatedAtMsById = it.updatedAtMsById + ("groups:$groupId" to now),
            )
        }
        syncClient.deleteRecord("groups", groupId, now)
        saveToDisk()
    }

    fun loadGroupIntoRoster(groupId: String) {
        val group = _state.value.groups.firstOrNull { it.id == groupId } ?: return
        val ids = group.playerIds.filter { id -> _state.value.players.any { it.id == id && !it.isDeleted } }
        if (ids.isEmpty()) return
        NexScoreScoreboardSync.syncRoster(this, ids)
        _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, statusMessage = "Loaded group '${group.name}' (${ids.size})") }
    }

    fun syncWithHub() {
        if (!_state.value.pluginOptions.enableMultiplayerSync) {
            _state.update { it.copy(hubSyncStatus = "Sync disabled in plugin config") }
            return
        }
        _state.update { it.copy(hubSyncStatus = "Syncing…") }
        syncClient.syncSnapshot(_state.value) { res ->
            res.onSuccess { json ->
                _state.update { cur -> NexScoreSyncClient.mergeRemoteSnapshot(cur, json) }
                saveToDisk()
            }.onFailure { err ->
                _state.update { it.copy(hubSyncStatus = "Sync error: ${err.message ?: "failed"}") }
            }
        }
    }

    fun recordSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}") {
        val now = Instant.now().toString()
        val sessionId = "s_${UUID.randomUUID().toString().take(8)}"
        val session = GameSession(sessionId, gameType, now, now, 0L, scores.keys.toList(), scores, gameDataJson, null, true)
        val lowestWins = NexScoreGamificationOps.isLowestWinsGame(gameType, _state.value.genericLowestWins)
        val winScore = if (lowestWins) scores.values.minOrNull() else scores.values.maxOrNull()
        _state.update { cur ->
            val board = cur.leaderboards[gameType].orEmpty().associateBy { it.playerId }.toMutableMap()
            scores.forEach { (pid, sc) ->
                val name = cur.players.firstOrNull { it.id == pid }?.name ?: pid
                val prev = board[pid] ?: LeaderboardEntry(pid, name)
                val best = if (prev.gamesPlayed == 0) sc else if (lowestWins) minOf(prev.bestScore, sc) else maxOf(prev.bestScore, sc)
                board[pid] = prev.copy(
                    playerName = name,
                    gamesPlayed = prev.gamesPlayed + 1,
                    wins = prev.wins + if (winScore != null && sc == winScore) 1 else 0,
                    totalScore = prev.totalScore + sc,
                    bestScore = best,
                )
            }
            val sorted = board.values.sortedWith(
                if (lowestWins) compareByDescending<LeaderboardEntry> { it.wins }.thenBy { it.totalScore }
                else compareByDescending<LeaderboardEntry> { it.wins }.thenByDescending { it.totalScore },
            )
            val (nextProfs, award) = if (cur.pluginOptions.gamificationEnabled) {
                NexScoreGamificationOps.recordCompletedMatch(cur.gamificationProfiles, cur.players, sessionId, gameType, scores, lowestWins, now)
            } else {
                cur.gamificationProfiles to null
            }
            cur.copy(
                sessions = listOf(session) + cur.sessions,
                leaderboards = cur.leaderboards + (gameType to sorted),
                gamificationProfiles = nextProfs,
                pendingXpAward = if (cur.pureScoreboardMode) null else award,
                confettiTrigger = cur.confettiTrigger + 1,
                statusMessage = "Saved $gameType session",
            )
        }
        NexScoreSfx.playWin(_state.value.sfxEnabled)
        saveToDisk()
        broadcastStateSummary(gameType, scores)
        if (_state.value.pluginOptions.gamificationEnabled) {
            roomClient.sendSessionEndedEvent(JSONObject().put("session_id", sessionId).put("game_id", gameType).put("scores", JSONObject(scores)))
        }
    }

    // --- Gamification Preferences ---
    fun togglePlayerGamificationOptIn(playerId: String) {
        _state.update { cur ->
            val p = NexScoreGamificationOps.ensureProfile(cur.gamificationProfiles, playerId, playerName(playerId))
            cur.copy(gamificationProfiles = cur.gamificationProfiles + (playerId to p.copy(gamificationOptedIn = !p.gamificationOptedIn)))
        }
        saveToDisk()
    }
    fun togglePlayerLeaderboardOptIn(playerId: String) {
        _state.update { cur ->
            val p = NexScoreGamificationOps.ensureProfile(cur.gamificationProfiles, playerId, playerName(playerId))
            cur.copy(gamificationProfiles = cur.gamificationProfiles + (playerId to p.copy(leaderboardOptedIn = !p.leaderboardOptedIn)))
        }
        saveToDisk()
    }
    fun selectPlayerTitle(playerId: String, titleId: String) {
        _state.update { cur ->
            val p = NexScoreGamificationOps.ensureProfile(cur.gamificationProfiles, playerId, playerName(playerId))
            if (titleId !in p.unlockedTitles) cur else cur.copy(gamificationProfiles = cur.gamificationProfiles + (playerId to p.copy(selectedTitleId = titleId)))
        }
        saveToDisk()
    }
    fun selectPlayerFrame(playerId: String, frameId: String) {
        _state.update { cur ->
            val p = NexScoreGamificationOps.ensureProfile(cur.gamificationProfiles, playerId, playerName(playerId))
            if (frameId !in p.unlockedFrames) cur else cur.copy(gamificationProfiles = cur.gamificationProfiles + (playerId to p.copy(selectedFrameId = frameId)))
        }
        saveToDisk()
    }
    internal fun applyServerGamificationAwards(awards: JSONObject) {
        _state.update { cur ->
            val (next, banner) = NexScoreGamificationOps.applyServerAwards(cur.gamificationProfiles, awards, cur.activeGameId ?: "multiplayer")
            cur.copy(gamificationProfiles = next, pendingXpAward = if (cur.pureScoreboardMode) cur.pendingXpAward else (banner ?: cur.pendingXpAward))
        }
        saveToDisk()
    }

    // --- Scoreboards & Volleyball ---
    fun syncPlayersIntoScoreboards() { NexScoreScoreboardSync.syncRoster(this, activePlayerIds()); bumpScoreboard() }
    fun activePlayerIds(): List<String> = _state.value.players.filterNot { it.isDeleted }.map { it.id }
    fun playerName(id: String): String = _state.value.players.firstOrNull { it.id == id }?.name ?: id
    fun bumpScoreboard() = _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, volleyball = volleyballEngine.state.copy(teamAName = it.volleyball.teamAName, teamBName = it.volleyball.teamBName)) }
    fun undoScoreboard(gameId: String) { NexScoreScoreboardSync.undo(this, gameId); bumpScoreboard() }
    fun redoScoreboard(gameId: String) { NexScoreScoreboardSync.redo(this, gameId); bumpScoreboard() }
    fun setArschlochRankLabel(role: ArschlochRole, label: String) = _state.update { it.copy(arschlochRankLabels = it.arschlochRankLabels + (role to label.trim().ifBlank { role.label })) }
    fun setPhase10CustomPhases(phases: List<Phase10Phase>) {
        _state.update { it.copy(phase10CustomPhases = phases) }
        phase10Engine.initPlayers(activePlayerIds().ifEmpty { listOf("p1", "p2") }, Phase10Variant.CUSTOM)
        bumpScoreboard()
    }

    fun recordDartsRound(playerId: String, round: DartRound) {
        val before = dartsEngine.remainingScores()[playerId] ?: return
        dartsEngine.addRound(playerId, round)
        val after = dartsEngine.remainingScores()[playerId] ?: before
        val bustMsg = if (round.roundTotal > 0 && after == before) "BUST! ${playerName(playerId)} stays at $before" else null
        if (bustMsg != null) NexScoreSfx.playAlert(_state.value.sfxEnabled)
        _state.update { it.copy(dartsBustAlert = bustMsg, scoreboardVersion = it.scoreboardVersion + 1) }
    }
    fun setupDarts(targetScore: Int, finishType: DartsFinishType = DartsFinishType.DOUBLE, startType: DartsStartType = DartsStartType.STRAIGHT) {
        dartsEngine.initPlayers(activePlayerIds().ifEmpty { listOf("p1", "p2") }, targetScore.coerceAtLeast(2), finishType, startType)
        _state.update { it.copy(dartsBustAlert = null, scoreboardVersion = it.scoreboardVersion + 1) }
    }
    fun setGenericConfig(targetScore: Int, lowestWins: Boolean) = _state.update { it.copy(genericTargetScore = targetScore.coerceAtLeast(1), genericLowestWins = lowestWins) }

    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        volleyballEngine.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        _state.update { it.copy(volleyball = volleyballEngine.state, volleyballSignatures = emptyList()) }
    }
    fun updateVolleyballMetadata(meta: VolleyballMatchMetadata) = _state.update { it.copy(volleyballMetadata = meta) }
    fun renameVolleyballTeams(teamA: String, teamB: String) { _state.update { it.copy(volleyball = it.volleyball.copy(teamAName = teamA.trim().ifBlank { "Team A" }, teamBName = teamB.trim().ifBlank { "Team B" })) } }
    fun volleyballAddPoint(team: String) {
        volleyballEngine.addPoint(team, Instant.now().toString())
        bumpScoreboard()
        if (volleyballEngine.state.matchFinished) triggerConfetti()
        broadcastStateSummary("volleyball", mapOf("teamA" to volleyballEngine.state.currentSet.scoreA, "teamB" to volleyballEngine.state.currentSet.scoreB))
    }
    fun volleyballRemovePoint(team: String) { volleyballEngine.removePoint(team); bumpScoreboard() }
    fun volleyballUndo() { volleyballEngine.undo(); bumpScoreboard() }
    fun volleyballRedo() { volleyballEngine.redo(); bumpScoreboard() }
    fun volleyballTimeout(team: String) { volleyballEngine.takeTimeout(team, Instant.now().toString()); bumpScoreboard() }
    fun volleyballConfirmSwitch() { volleyballEngine.confirmSideSwitch(); bumpScoreboard() }
    fun saveVolleyballSignature(signature: SignaturePath) = _state.update { cur -> cur.copy(volleyballSignatures = cur.volleyballSignatures.filterNot { it.signerRole == signature.signerRole } + signature) }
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
    fun adjustBuzzTapSip(playerId: String, delta: Int) {
        val cur = buzzTapEngine.state
        val nextSips = (cur.playerSips[playerId] ?: 0) + delta
        val updated = cur.playerSips + (playerId to nextSips.coerceAtLeast(0))
        _state.update { it.copy(buzzTap = cur.copy(playerSips = updated)) }
    }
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

    // --- Sudoku (Classic, Campaign Progress, Custom Manual Grid, Multiplayer/Vs-Bots) ---
    fun startSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, mode: SudokuMode = SudokuMode.CLASSIC, theme: SudokuTheme = SudokuTheme.AETHER, seed: String = "nexscore:${System.currentTimeMillis()}") {
        val board = sudokuOps.newBoard(variant, difficulty, mode, theme, seed)
        _state.update { it.copy(sudoku = board, sudokuMultiplayer = null, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(difficulty), sudokuVersion = it.sudokuVersion + 1) }
    }
    fun startManualCustomSudoku(variant: SudokuVariant, cells: List<Int>) {
        val size = variant.size
        val grid = List(size * size) { idx ->
            val v = cells.getOrNull(idx)?.coerceIn(0, size) ?: 0
            SudokuCell(idx / size, idx % size, v, v, isOriginal = v != 0)
        }
        val board = SudokuBoardState(grid = grid, variant = variant, difficulty = SudokuDifficulty.MEDIUM)
        sudokuOps.clearHistory()
        _state.update { it.copy(sudoku = board, sudokuMultiplayer = null, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, statusMessage = "Custom puzzle loaded", sudokuVersion = it.sudokuVersion + 1) }
    }
    fun startDailySudoku(variant: SudokuVariant = SudokuVariant.STANDARD_9X9, difficulty: SudokuDifficulty = SudokuDifficulty.MEDIUM) {
        val board = sudokuOps.newDaily(variant, difficulty)
        _state.update { it.copy(sudoku = board, sudokuMultiplayer = null, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(difficulty), statusMessage = "Daily Sudoku loaded", sudokuVersion = it.sudokuVersion + 1) }
    }
    fun startSudokuCampaignLevel(levelId: Int) {
        val board = sudokuOps.newCampaign(levelId)
        _state.update { it.copy(sudoku = board, sudokuMultiplayer = null, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, sudokuTimeRemainingSec = sudokuOps.timeAttackSeconds(board.difficulty), sudokuVersion = it.sudokuVersion + 1) }
    }

    // --- Multiplayer & Backup ---
    fun generateRoomCode(seed: Long? = null): String = roomClient.generateRoomCode(seed)
    fun isValidRoomCode(code: String): Boolean = roomClient.isValidRoomCode(code)
    fun hostRoom(wsUrlOverride: String = ""): String = roomClient.hostRoom(wsUrlOverride, _state.value.activeGameId ?: "generic", _state.value.players.firstOrNull()?.name ?: "Android Host", _state.value.players.firstOrNull()?.id ?: "android_host")
    fun joinRoom(code: String, wsUrlOverride: String = ""): Boolean = roomClient.joinRoom(code, wsUrlOverride, _state.value.players.firstOrNull()?.name ?: "Android Player", _state.value.players.firstOrNull()?.id ?: "android_player")
    fun leaveRoom() = roomClient.deleteActiveRoom()
    fun broadcastStateSummary(gameType: String, scores: Map<String, Int>) {
        roomClient.broadcastState(JSONObject().put("gameType", gameType).put("scores", JSONObject(scores)), gameId = gameType)
    }
    fun applyRemoteState(remote: JSONObject, gameId: String = "") {
        _state.update { cur -> NexScoreControllerOps.mergeRemoteScoreUpdate(cur, remote, gameId) }
    }
    fun exportFullBackupJson(): String = NexScorePersistence.encodeFullBackupJson(_state.value)
    fun importFullBackupJson(rawJson: String): Boolean = runCatching {
        val obj = JSONObject(rawJson)
        val decoded = NexScoreJsonCodec.decodeBackup(rawJson)
        _state.update { cur -> cur.copy(players = decoded.players, groups = decoded.groups, sessions = decoded.sessions, leaderboards = decoded.leaderboards, statusMessage = "Backup restored") }
        obj.optJSONObject("sudokuStats")?.let { s -> _state.update { it.copy(sudokuStats = SudokuStats.fromJson(s)) } }
        syncPlayersIntoScoreboards(); saveToDisk(); true
    }.onFailure { err -> Log.w("NexScoreController", "Backup import failed: ${err.message}") }.getOrDefault(false)
    fun saveToDisk() = NexScorePersistence.save(storageFile, _state.value)
}
