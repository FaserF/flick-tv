// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.core.*
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.decks.*
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.gamification.*
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import de.faserf.nexscore.sudoku.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** Compose Desktop coordinator wrapping all `de.faserf:nexscore-core` engines, persistence, gamification, and Hub sync. */
class DesktopNexScoreController(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val http: OkHttpClient = OkHttpClient(),
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    seed: Long = 42L,
) : Closeable {
    private val storageFile: Path = dataDir.resolve("nexscore.json")
    internal val engines = DesktopNexScoreEngines(seed = seed)
    internal val gamificationEngine = NexScoreGamificationEngine()
    private val sudokuMpEngine = SudokuMultiplayerEngine()
    private var sudokuHistory = UndoRedoStack.of(SudokuGeneratorAndCampaign.generateCampaignLevel(1))

    private val _state = MutableStateFlow(DesktopNexScoreState())
    val state: StateFlow<DesktopNexScoreState> = _state.asStateFlow()

    private val decks = DesktopNexScoreDeckManager(seed, _state, ::activePlayerIds, ::playerName)
    private val hub = DesktopNexScoreHubClient(
        http = http, hubBaseUrlProvider = hubBaseUrlProvider, hubTokenProvider = hubTokenProvider,
        _state = _state, engines = engines, sudokuMpEngine = sudokuMpEngine,
        activePlayerIds = ::activePlayerIds, playerName = ::playerName, onScoreboardChanged = ::syncScoreboardSnapshot,
    )

    init {
        loadFromDisk()
        engines.initScoreboards(activePlayerIds())
        engines.resetDigital(_state.value.selectedDigitalId, activePlayerIds())
        val initialBoard = _state.value.sudokuState
        sudokuHistory = UndoRedoStack.of(initialBoard)
        _state.update { it.copy(volleyballState = engines.volleyball.state, sudokuShareCode = SudokuShareCodec.encode(initialBoard), gamificationSelectedPlayerId = it.gamificationSelectedPlayerId.ifBlank { activePlayerIds().first() }) }
        decks.syncDeckConfigs()
        syncScoreboardSnapshot()
        syncDigitalSnapshot()
        refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode)
    }

    fun selectSection(section: NexScoreSection) = _state.update { it.copy(activeSection = section) }
    fun selectCategory(category: GameCategory?) = _state.update { it.copy(selectedCategory = category) }
    fun setCatalogSearch(query: String) = _state.update { it.copy(catalogSearch = query) }
    fun toggleFavorite(gameId: String) {
        _state.update { s -> s.copy(favoriteGameIds = if (gameId in s.favoriteGameIds) s.favoriteGameIds - gameId else s.favoriteGameIds + gameId) }
        saveToDisk()
    }
    fun setSfxEnabled(enabled: Boolean) { _state.update { it.copy(sfxEnabled = enabled) }; saveToDisk() }
    fun setTtsEnabled(enabled: Boolean) { _state.update { it.copy(ttsEnabled = enabled) }; saveToDisk() }
    fun dismissWinnerConfetti() = _state.update { it.copy(winnerConfettiName = null) }
    fun dismissAwardPopup() = _state.update { it.copy(activeAwardPopup = null) }
    fun activePlayerIds(): List<String> = _state.value.players.filterNot { it.isDeleted }.map { it.id }.ifEmpty { DEFAULT_BOTS }
    fun playerName(id: String): String = _state.value.players.firstOrNull { it.id == id }?.name ?: id

    // --- Players & Groups ---
    fun addPlayer(name: String, emoji: String? = null, avatarColor: String = "#4F46E5"): Player? {
        val trimmed = name.trim().ifEmpty { return null }
        val player = Player("p-${UUID.randomUUID().toString().take(8)}", trimmed, avatarColor, emoji)
        _state.update { s ->
            val profiles = s.gamificationProfiles + (player.id to (s.gamificationProfiles[player.id] ?: PlayerGamificationProfile(player.id, trimmed)))
            s.copy(players = s.players + player, gamificationProfiles = profiles, gamificationSelectedPlayerId = s.gamificationSelectedPlayerId.ifBlank { player.id }, statusMessage = "Added $trimmed")
        }
        engines.syncRosterToScoreboards(activePlayerIds()); syncScoreboardSnapshot(); saveToDisk(); return player
    }

    fun editPlayer(playerId: String, name: String, emoji: String? = null, avatarColor: String? = null): Boolean {
        val trimmed = name.trim().ifEmpty { return false }
        if (_state.value.players.none { it.id == playerId }) return false
        _state.update { s ->
            val updated = s.players.map { if (it.id == playerId) it.copy(name = trimmed, emoji = emoji ?: it.emoji, avatarColor = avatarColor ?: it.avatarColor) else it }
            val profiles = s.gamificationProfiles.mapValues { (k, v) -> if (k == playerId) v.copy(displayName = trimmed) else v }
            s.copy(players = updated, gamificationProfiles = profiles, leaderboards = rebuildLeaderboards(updated, s.sessions), statusMessage = "Updated $trimmed")
        }
        saveToDisk(); return true
    }

    fun removePlayer(playerId: String) {
        val nowMs = System.currentTimeMillis()
        _state.update { s ->
            s.copy(
                players = s.players.filterNot { it.id == playerId },
                groups = s.groups.map { g -> g.copy(playerIds = g.playerIds.filterNot { it == playerId }) },
                tombstones = s.tombstones + NexScoreTombstone("players", playerId, nowMs),
                statusMessage = "Removed player",
            )
        }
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
        _state.update { s -> s.copy(groups = s.groups.filterNot { it.id == groupId }, tombstones = s.tombstones + NexScoreTombstone("groups", groupId, System.currentTimeMillis()), statusMessage = "Removed group") }
        saveToDisk()
    }

    fun loadGroupIntoRoster(groupId: String): Boolean {
        val group = _state.value.groups.firstOrNull { it.id == groupId } ?: return false
        val valid = group.playerIds.filter { id -> _state.value.players.any { it.id == id && !it.isDeleted } }
        if (valid.isEmpty()) return false
        engines.initScoreboards(valid, resetVolleyball = false)
        engines.resetDigital(_state.value.selectedDigitalId, valid)
        syncScoreboardSnapshot(); syncDigitalSnapshot()
        _state.update { it.copy(statusMessage = "Loaded group ${group.name} (${valid.size} players)") }
        return true
    }

    // --- Sessions, Lowest-Wins Leaderboards, Confetti & Gamification ---
    fun recordCompletedSession(gameType: String, scores: Map<String, Int>, gameDataJson: String = "{}"): GameSession {
        val now = Instant.now().toString()
        val session = GameSession("s-${UUID.randomUUID().toString().take(8)}", gameType, now, now, 0L, scores.keys.toList(), scores, gameDataJson, null, true)
        val sorted = if (NexScoreDesktopSupport.isLowestWins(gameType)) scores.entries.sortedBy { it.value } else scores.entries.sortedByDescending { it.value }
        var awardPopup: NexScoreAwardPopup? = null
        _state.update { s ->
            val updatedSessions = s.sessions + session
            val profiles = s.gamificationProfiles.toMutableMap()
            if (s.hubOptions.gamificationEnabled && sorted.isNotEmpty()) {
                val today = LocalDate.now().toString()
                val odt = runCatching { OffsetDateTime.now() }.getOrNull()
                val topScore = sorted.first().value
                for ((idx, entry) in sorted.withIndex()) {
                    if (entry.key.startsWith("bot-")) continue
                    val prev = profiles[entry.key] ?: PlayerGamificationProfile(entry.key, s.players.firstOrNull { it.id == entry.key }?.name ?: entry.key)
                    val summary = MatchSummary(session.id, gameType, now, today, entry.value == topScore, idx + 1, scores.size, entry.value, odt?.hour, odt?.dayOfWeek?.value)
                    val res = gamificationEngine.recordMatch(prev, summary)
                    profiles[entry.key] = res.profile
                    if (awardPopup == null && prev.gamificationOptedIn) {
                        awardPopup = NexScoreAwardPopup(session.id, res.profile.displayName, res.xpBreakdown.totalXp, res.leveledUp, res.profile.level, res.cappedByDailyLimit, res.newlyUnlockedAchievements.map { it.title }, res.completedQuests.map { it.title })
                    }
                }
            }
            s.copy(sessions = updatedSessions, leaderboards = rebuildLeaderboards(s.players, updatedSessions), gamificationProfiles = profiles, activeAwardPopup = awardPopup, winnerConfettiName = sorted.firstOrNull()?.key?.let(::playerName), statusMessage = "Saved $gameType session")
        }
        DesktopNexScoreSfx.playWinFanfare(_state.value.sfxEnabled)
        refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode)
        saveToDisk(); return session
    }

    fun deleteSession(sessionId: String, syncHub: Boolean = false): Boolean {
        if (_state.value.sessions.none { it.id == sessionId }) return false
        val nowMs = System.currentTimeMillis()
        _state.update { s ->
            val updated = s.sessions.filterNot { it.id == sessionId }
            s.copy(sessions = updated, leaderboards = rebuildLeaderboards(s.players, updated), tombstones = s.tombstones + NexScoreTombstone("sessions", sessionId, nowMs), statusMessage = "Deleted session")
        }
        if (syncHub) DesktopNexScoreSync.pushDeleteTombstone(http, hubBaseUrlProvider(), hubTokenProvider(), "sessions", sessionId, nowMs)
        saveToDisk(); return true
    }

    fun saveCurrentScoreboardSession(): GameSession {
        val s = _state.value
        val scores = if (s.selectedScoreboardId.startsWith("volleyball")) mapOf(effectiveTeamA() to s.volleyballState.currentSet.scoreA, effectiveTeamB() to s.volleyballState.currentSet.scoreB) else s.activeScoreboardScores
        return recordCompletedSession(s.selectedScoreboardId, scores)
    }

    fun saveCurrentDigitalSession(): GameSession = recordCompletedSession(_state.value.selectedDigitalId, _state.value.digitalScores)

    // --- Auto-Save, Backup Export/Import & Scorecard PNG ---
    fun autoSaveActiveGame(label: String = ""): NexScoreActiveSave {
        val s = _state.value; val id = "save-${s.selectedScoreboardId}"
        val save = NexScoreActiveSave(id, s.selectedScoreboardId, label.ifBlank { "${s.selectedScoreboardId} (${s.activeScoreboardSummary})" }, Instant.now().toString(), engines.serializeScoreboardState(s.selectedScoreboardId).toString(), System.currentTimeMillis())
        _state.update { st -> st.copy(activeSaves = (st.activeSaves.filterNot { it.id == id } + save).sortedByDescending { it.updatedAtMs }, statusMessage = "Auto-saved ${save.gameType}") }
        saveToDisk(); return save
    }
    fun resumeActiveSave(saveId: String): Boolean {
        val save = _state.value.activeSaves.firstOrNull { it.id == saveId } ?: return false
        return try {
            selectScoreboard(save.gameType)
            engines.applyRemoteState(save.gameType, JSONObject(save.payloadJson)).also { ok ->
                if (ok) { syncScoreboardSnapshot(); _state.update { it.copy(activeSection = NexScoreSection.SCOREBOARDS, statusMessage = "Resumed ${save.gameType}") } }
            }
        } catch (ex: RuntimeException) { DesktopLog.w(TAG, ex) { "Failed to resume save $saveId" }; false }
    }
    fun deleteActiveSave(saveId: String) { _state.update { s -> s.copy(activeSaves = s.activeSaves.filterNot { it.id == saveId }, statusMessage = "Dismissed saved game") }; saveToDisk() }
    fun exportBackupJson(targetPath: Path? = null): Result<Path> = try {
        val out = targetPath ?: dataDir.resolve("exports").also { Files.createDirectories(it) }.resolve("nexscore-backup-${System.currentTimeMillis()}.json")
        out.parent?.let { Files.createDirectories(it) }
        Files.writeString(out, DesktopNexScoreSync.encodeLocal(_state.value, Instant.now().toString()), StandardCharsets.UTF_8)
        _state.update { it.copy(statusMessage = "Exported backup: ${out.fileName}") }; Result.success(out)
    } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Backup export failed" }; Result.failure(ex) }
    fun importBackupJson(rawJson: String): Boolean = try {
        val e = DesktopNexScoreSync.decodeLocal(rawJson)
        _state.update { it.copy(players = e.backup.players, groups = e.backup.groups, sessions = e.backup.sessions, leaderboards = rebuildLeaderboards(e.backup.players, e.backup.sessions), tombstones = e.tombstones, activeSaves = e.activeSaves, favoriteGameIds = e.favoriteGameIds, sudokuStats = e.sudokuStats, sudokuCompletedCampaignLevels = e.completedCampaignLevels, gamificationProfiles = e.gamificationProfiles, statusMessage = "Imported backup (${e.backup.players.size}P/${e.backup.sessions.size}S)") }
        saveToDisk(); true
    } catch (ex: RuntimeException) { DesktopLog.w(TAG, ex) { "Backup import failed" }; _state.update { it.copy(statusMessage = "Import error: ${ex.message}") }; false }
    fun exportScorecardPng(): Result<Path> {
        val s = _state.value
        val scores = if (s.selectedScoreboardId.startsWith("volleyball")) mapOf(effectiveTeamA() to s.volleyballState.currentSet.scoreA, effectiveTeamB() to s.volleyballState.currentSet.scoreB) else s.activeScoreboardScores
        val sorted = (if (NexScoreDesktopSupport.isLowestWins(s.selectedScoreboardId)) scores.entries.sortedBy { it.value } else scores.entries.sortedByDescending { it.value }).map { playerName(it.key) to it.value }
        return DesktopNexScoreScorecardExporter.exportPng(dataDir.resolve("exports"), s.selectedScoreboardId.uppercase(), s.activeScoreboardSummary, sorted)
            .onSuccess { p -> _state.update { it.copy(exportedScorecardPngPath = p.toString(), statusMessage = "Saved scorecard PNG: ${p.fileName}") } }
    }

    // --- Scoreboards (all 11) ---
    fun selectScoreboard(id: String) {
        if (id !in SCOREBOARD_IDS) return
        val rs = if (id == "volleyball_beach") VolleyballRuleSet.BEACH else if (id == "volleyball" && engines.volleyball.state.ruleSet == VolleyballRuleSet.BEACH) VolleyballRuleSet.DVV else null
        if (rs != null && engines.volleyball.state.ruleSet != rs) setupVolleyball(rs, effectiveTeamA(), effectiveTeamB())
        _state.update { it.copy(selectedScoreboardId = id) }; syncScoreboardSnapshot()
    }
    fun undoScoreboard(id: String = _state.value.selectedScoreboardId): Boolean = engines.undoScoreboard(id).also { if (it) syncScoreboardSnapshot() }
    fun redoScoreboard(id: String = _state.value.selectedScoreboardId): Boolean = engines.redoScoreboard(id).also { if (it) syncScoreboardSnapshot() }
    fun setWizardVariant(v: WizardScoringVariant, cannotEqual: Boolean, anniversary: Boolean, ruleSticheDuertenNichtAufgehen: Boolean = cannotEqual, jesterTrumpRules: JesterTrumpRule = _state.value.wizardJesterTrumpRule) {
        engines.setWizardVariant(activePlayerIds(), v, cannotEqual, anniversary, ruleSticheDuertenNichtAufgehen, jesterTrumpRules)
        _state.update { it.copy(wizardRuleSticheNichtAufgehen = ruleSticheDuertenNichtAufgehen || cannotEqual, wizardJesterTrumpRule = jesterTrumpRules) }; syncScoreboardSnapshot()
    }
    fun wizardForbiddenBid(bidsSoFar: Map<String, Int>): Int? = engines.wizardForbiddenBid(bidsSoFar)
    fun addWizardRound(bids: Map<String, Int>, tricks: Map<String, Int>, blownTricks: Int = 0) { engines.addWizardRound(bids, tricks, blownTricks); DesktopNexScoreSfx.playClick(_state.value.sfxEnabled); syncScoreboardSnapshot() }
    fun crossQwixxNumber(pid: String, color: ScoreQwixxColor, number: Int): Boolean = engines.crossQwixx(pid, color, number).also { syncScoreboardSnapshot() }
    fun addQwixxMisthrow(pid: String): Boolean = engines.addQwixxMisthrow(pid).also { syncScoreboardSnapshot() }
    fun lockQwixxRow(color: ScoreQwixxColor) { engines.lockQwixxRow(color); syncScoreboardSnapshot() }
    fun setQwixxVariant(variant: QwixxVariant) { engines.setQwixxVariant(variant); syncScoreboardSnapshot() }
    fun addSchafkopfRound(type: SchafkopfGameType, activeId: String, partnerId: String?, points: Int, schneider: Boolean, schwarz: Boolean, runners: Int, tariffCents: Int, bock: Boolean, isMussSpiel: Boolean = _state.value.schafkopfIsMussSpiel) { engines.addSchafkopfRound(type, activeId, partnerId, points, schneider, schwarz, runners, tariffCents, bock, isMussSpiel); syncScoreboardSnapshot() }
    fun updateSchafkopfStock(deltaEuro: Double) { engines.updateSchafkopfStock(deltaEuro); _state.update { it.copy(schafkopfStockCents = engines.schafkopfBoard.state.stockCents) }; syncScoreboardSnapshot() }
    fun setSchafkopfBockRounds(count: Int) { engines.setSchafkopfBockRounds(count); syncScoreboardSnapshot() }
    fun setSchafkopfMussSpiel(enabled: Boolean) = _state.update { it.copy(schafkopfIsMussSpiel = enabled) }
    fun recordKniffelScore(pid: String, cat: ScoreKniffelCategory, score: Int): Boolean = engines.recordKniffel(pid, cat, score).also { syncScoreboardSnapshot() }
    fun addKniffelBonus(pid: String): Boolean = engines.addKniffelBonus(pid).also { syncScoreboardSnapshot() }
    fun recordArschlochRound(finishOrder: Map<String, Int>) { engines.recordArschlochRound(finishOrder); syncScoreboardSnapshot() }
    fun arschlochExchangePrompts(): List<CardExchangePrompt> = engines.arschlochBoard.cardExchangePrompts(activePlayerIds().associateWith(::playerName))
    fun initDarts(target: Int, finish: DartsFinishType, startType: DartsStartType = _state.value.dartsStartType) { engines.initDarts(activePlayerIds(), target, finish, startType); _state.update { it.copy(dartsStartType = startType) }; syncScoreboardSnapshot() }
    fun addDartsDirect(pid: String, score: Int): Boolean = engines.addDartsDirect(pid, score).also { ok -> if (!ok) DesktopNexScoreSfx.playErrorBuzz(_state.value.sfxEnabled); _state.update { it.copy(statusMessage = if (ok) "Darts: $score logged" else "BUST!") }; syncScoreboardSnapshot() }
    fun addDartsThrows(pid: String, throws: List<DartThrow>): Boolean = engines.addDartsThrows(pid, throws).also { ok -> if (!ok) DesktopNexScoreSfx.playErrorBuzz(_state.value.sfxEnabled); _state.update { it.copy(statusMessage = if (ok) "Throws logged" else "BUST!") }; syncScoreboardSnapshot() }
    fun dartsCheckout(pid: String): List<String>? = engines.dartsBoard.checkoutSuggestionFor(pid)
    fun initPhase10(variant: Phase10Variant, customPhases: List<Phase10Phase> = _state.value.phase10CustomPhases) { engines.initPhase10(activePlayerIds(), variant, customPhases); _state.update { it.copy(phase10CustomPhases = customPhases) }; syncScoreboardSnapshot() }
    fun recordPhase10Round(pid: String, penalty: Int, completed: Boolean): Boolean = engines.recordPhase10Round(pid, penalty, completed).also { syncScoreboardSnapshot() }
    fun addRommeRound(winnerId: String, penalties: Map<String, Int>, isHandRomme: Boolean) { engines.addRommeRound(winnerId, penalties, isHandRomme); syncScoreboardSnapshot() }
    fun quickAddGeneric(pid: String, delta: Int): Boolean = engines.quickAddGeneric(pid, delta).also { syncScoreboardSnapshot() }

    // --- Volleyball + Offline PDF Fallback ---
    fun setupVolleyball(ruleSet: VolleyballRuleSet, teamA: String, teamB: String) {
        engines.volleyball.setupMatch(ruleSet, teamA.ifBlank { "Team A" }, teamB.ifBlank { "Team B" }, startedAtIso = Instant.now().toString())
        _state.update { it.copy(selectedScoreboardId = if (ruleSet == VolleyballRuleSet.BEACH) "volleyball_beach" else "volleyball", volleyballState = engines.volleyball.state, volleyballTeamAOverride = null, volleyballTeamBOverride = null, volleyballSignatures = emptyList(), volleyballReportSummary = "", volleyballPdfPath = "") }; syncScoreboardSnapshot()
    }
    fun renameVolleyballTeams(teamA: String, teamB: String) { _state.update { it.copy(volleyballTeamAOverride = teamA.trim().ifBlank { "Team A" }, volleyballTeamBOverride = teamB.trim().ifBlank { "Team B" }, statusMessage = "Renamed teams: ${teamA.trim()} vs ${teamB.trim()}") }; syncScoreboardSnapshot() }
    fun effectiveTeamA(): String = _state.value.volleyballTeamAOverride ?: engines.volleyball.state.teamAName
    fun effectiveTeamB(): String = _state.value.volleyballTeamBOverride ?: engines.volleyball.state.teamBName
    fun addVolleyballPoint(team: String): Boolean = engines.volleyball.addPoint(team, Instant.now().toString()).also { if (it) { DesktopNexScoreSfx.playClick(_state.value.sfxEnabled); syncScoreboardSnapshot(); hub.broadcastCurrentScoreboard() } }
    fun removeVolleyballPoint(team: String): Boolean = engines.volleyball.removePoint(team).also { if (it) syncScoreboardSnapshot() }
    fun undoVolleyball(): Boolean = engines.volleyball.undo().also { if (it) syncScoreboardSnapshot() }
    fun redoVolleyball(): Boolean = engines.volleyball.redo().also { if (it) syncScoreboardSnapshot() }
    fun confirmVolleyballSideSwitch() { engines.volleyball.confirmSideSwitch(); syncScoreboardSnapshot() }
    fun takeVolleyballTimeout(team: String): Boolean = engines.volleyball.takeTimeout(team, Instant.now().toString()).also { ok -> _state.update { it.copy(volleyballState = engines.volleyball.state, statusMessage = if (ok) "Timeout $team" else "No timeouts left") } }
    fun saveVolleyballSignature(sig: SignaturePath) = _state.update { s -> s.copy(volleyballSignatures = s.volleyballSignatures.filterNot { it.signerRole == sig.signerRole } + sig, statusMessage = "Saved ${sig.signerRole} signature") }
    fun buildVolleyballReport(): String = VolleyballScoreEngine.buildMatchReportSummary(engines.volleyball.state.copy(teamAName = effectiveTeamA(), teamBName = effectiveTeamB()), _state.value.volleyballSignatures).summaryText.also { txt -> _state.update { it.copy(volleyballReportSummary = txt) } }
    fun exportVolleyballPdfToHub(): Result<Path> {
        hub.buildAuthorizedPost("/api/v1/nexscore/volleyball/pdf", buildVolleyballPdfPayload())?.let { req ->
            try {
                http.newCall(req).execute().use { resp ->
                    val bytes = if (resp.isSuccessful) resp.body?.bytes() else null
                    if (bytes != null && bytes.isNotEmpty()) return writePdfFile(bytes, "volleyball", "PDF saved from Hub")
                    if (!resp.isSuccessful) DesktopLog.w(TAG) { "Hub PDF HTTP ${resp.code}; using offline fallback" }
                }
            } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Hub PDF unreachable; using offline fallback" } }
        }
        return writePdfFile(NexScoreDesktopSupport.buildLocalVolleyballPdfBytes(engines.volleyball.state, effectiveTeamA(), effectiveTeamB(), _state.value.volleyballSignatures), "volleyball-offline", "Offline PDF saved")
    }
    private fun writePdfFile(bytes: ByteArray, prefix: String, label: String): Result<Path> = try {
        val out = dataDir.resolve("exports").also { Files.createDirectories(it) }.resolve("$prefix-${System.currentTimeMillis()}.pdf")
        Files.write(out, bytes); _state.update { it.copy(volleyballPdfPath = out.toString(), statusMessage = "$label: ${out.fileName}") }; Result.success(out)
    } catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Failed to write PDF file" }; Result.failure(ex) }
    private fun buildVolleyballPdfPayload(): JSONObject {
        val vb = engines.volleyball.state; val sigObj = JSONObject()
        _state.value.volleyballSignatures.forEach { sig ->
            val key = when { sig.signerRole.contains("A", true) -> "captain_a"; sig.signerRole.contains("B", true) -> "captain_b"; else -> "referee" }
            val strokes = JSONArray(); var cur = JSONArray()
            sig.points.forEach { pt -> if (pt.isStrokeStart && cur.length() > 0) { strokes.put(cur); cur = JSONArray() }; cur.put(JSONArray().put(pt.x.toDouble()).put(pt.y.toDouble())) }
            if (cur.length() > 0) strokes.put(cur); sigObj.put(key, strokes)
        }
        return JSONObject().put("ruleset", if (vb.ruleSet == VolleyballRuleSet.BEACH) "Beach" else vb.ruleSet.name).put("team_a", effectiveTeamA()).put("team_b", effectiveTeamB())
            .put("sets", JSONArray(vb.sets.mapIndexed { i, s -> JSONObject().put("set_number", i + 1).put("score_a", s.scoreA).put("score_b", s.scoreB).put("timeouts_a", s.timeoutsTakenA).put("timeouts_b", s.timeoutsTakenB) })).put("signatures", sigObj)
    }

    // --- Sudoku (timer, stats, campaign, custom creator, multiplayer/vs-bots) ---
    fun newSudoku(variant: SudokuVariant, difficulty: SudokuDifficulty, mode: SudokuMode = _state.value.sudokuState.mode, theme: SudokuTheme = _state.value.sudokuState.theme, seed: String = UUID.randomUUID().toString()) = resetSudoku(SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, seed, mode, theme))
    fun startDailySudoku(dateStr: String = LocalDate.now().toString()) = resetSudoku(SudokuGeneratorAndCampaign.generateDaily(dateStr, _state.value.sudokuState.variant, _state.value.sudokuState.difficulty).copy(mode = _state.value.sudokuState.mode, theme = _state.value.sudokuState.theme))
    fun setSudokuMode(mode: SudokuMode) = newSudoku(_state.value.sudokuState.variant, _state.value.sudokuState.difficulty, mode = mode)
    fun setSudokuTheme(theme: SudokuTheme) = pushSudoku(_state.value.sudokuState.copy(theme = theme))
    fun loadCampaignLevel(levelId: Int) { val c = levelId.coerceIn(1, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size); _state.update { it.copy(selectedCampaignLevel = c) }; resetSudoku(SudokuGeneratorAndCampaign.generateCampaignLevel(c).copy(theme = _state.value.sudokuState.theme)) }
    fun selectSudokuCell(row: Int, col: Int) { val b = _state.value.sudokuState; if (row in 0 until b.variant.size && col in 0 until b.variant.size) _state.update { it.copy(sudokuState = b.copy(selectedRow = row, selectedCol = col)) } }
    fun tickSudokuTimer() {
        val s = _state.value; if (s.sudokuState.isFinished) return; val next = s.sudokuElapsedSeconds + 1
        _state.update { it.copy(sudokuElapsedSeconds = next, sudokuState = it.sudokuState.copy(timeSeconds = next)) }
        if (s.sudokuState.mode == SudokuMode.TIME_ATTACK && next >= s.sudokuTimeAttackLimitSeconds) { _state.update { it.copy(sudokuStats = it.sudokuStats.recordGame(false, next), statusMessage = "Time Attack expired!") }; saveToDisk() }
    }
    fun placeSudokuValue(row: Int, col: Int, value: Int) {
        val prev = _state.value.sudokuState; val next = prev.placeValue(row, col, value); pushSudoku(next, if (next.isFinished) "Solved!" else "")
        if (!prev.isFinished && next.isFinished) {
            val won = next.mistakes < next.maxMistakes
            _state.update { st -> st.copy(sudokuStats = st.sudokuStats.recordGame(won, st.sudokuElapsedSeconds.coerceAtLeast(1)), sudokuCompletedCampaignLevels = next.campaignLevelId?.let { st.sudokuCompletedCampaignLevels + it } ?: st.sudokuCompletedCampaignLevels) }
            recordCompletedSession("sudoku", mapOf(activePlayerIds().first() to (1000 - _state.value.sudokuElapsedSeconds).coerceAtLeast(100)))
        }
    }
    fun createCustomSudoku(variant: SudokuVariant, givensDigits: String): Boolean {
        val cleaned = givensDigits.filter { it.isDigit() || it == '.' }.map { if (it == '.') 0 else it.digitToInt() }
        if (cleaned.size != variant.totalCells) return false
        val arr = cleaned.toIntArray(); val solved = SudokuSolverAndAnalyzer.solve(arr, variant) ?: return false
        resetSudoku(SudokuBoardState(List(variant.totalCells) { i -> SudokuCell(i / variant.size, i % variant.size, solved[i], arr[i], arr[i] != 0) }, variant, SudokuDifficulty.MEDIUM, _state.value.sudokuState.mode, _state.value.sudokuState.theme), "Custom puzzle loaded"); return true
    }
    fun startSudokuMultiplayer(mode: SudokuMultiplayerMode = _state.value.sudokuMpMode, vsBots: Boolean = _state.value.sudokuMpVsBots, botDifficulty: SudokuBotDifficulty = _state.value.sudokuMpBotDifficulty) {
        val p1 = activePlayerIds().first(); val p2 = if (vsBots) "sudoku-bot" else activePlayerIds().getOrElse(1) { "p2-local" }
        val slots = listOf(SudokuPlayerSlot(p1, playerName(p1), "#38BDF8", false), SudokuPlayerSlot(p2, if (vsBots) "AI Bot (${botDifficulty.name})" else playerName(p2), "#F43F5E", vsBots))
        _state.update { it.copy(sudokuMultiplayerState = sudokuMpEngine.createGame(it.sudokuState.variant, it.sudokuState.difficulty, UUID.randomUUID().toString(), slots, mode, vsBots, botDifficulty), sudokuMpMode = mode, sudokuMpVsBots = vsBots, sudokuMpBotDifficulty = botDifficulty, statusMessage = "Started ${mode.name} Sudoku") }
    }
    fun placeSudokuMultiplayerMove(row: Int, col: Int, value: Int) {
        val mp = _state.value.sudokuMultiplayerState ?: return; val pid = mp.activePlayerId ?: return
        _state.update { it.copy(sudokuMultiplayerState = sudokuMpEngine.placeMove(mp, pid, row, col, value)) }
        if (_state.value.hubConnected) hub.sendSudokuCellClaim(row, col, value)
    }
    fun stepSudokuBotMove() { val mp = _state.value.sudokuMultiplayerState ?: return; val bot = mp.players.firstOrNull { it.isBot } ?: return; _state.update { it.copy(sudokuMultiplayerState = sudokuMpEngine.stepBotMove(mp, bot.playerId)) } }
    fun undoSudoku(): Boolean { if (!sudokuHistory.canUndo) return false; sudokuHistory = sudokuHistory.undo(); _state.update { it.copy(sudokuState = sudokuHistory.current, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo) }; return true }
    fun redoSudoku(): Boolean { if (!sudokuHistory.canRedo) return false; sudokuHistory = sudokuHistory.redo(); _state.update { it.copy(sudokuState = sudokuHistory.current, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo) }; return true }
    fun toggleSudokuNotes() = _state.update { it.copy(sudokuState = it.sudokuState.copy(notesMode = !it.sudokuState.notesMode)) }
    fun requestSudokuHint(): String {
        val b = _state.value.sudokuState; val sr = b.selectedRow; val sc = b.selectedCol
        val sel = if (sr != null && sc != null) sr * b.variant.size + sc else null
        val h = SudokuSolverAndAnalyzer.findHint(b.grid, b.variant, sel) ?: return ""
        val txt = "${h.hint.name}: r${h.row + 1}c${h.col + 1} = ${h.value}"
        pushSudoku(b.copy(hasUsedHint = true, highlightedHintCell = h.cellIndex, lastHint = h.hint), txt); return txt
    }
    fun importSudokuShareCode(code: String): Boolean { val d = SudokuShareCodec.decode(code) ?: return false; resetSudoku(d, "Imported puzzle"); _state.update { it.copy(sudokuShareCode = code.trim()) }; return true }
    private fun resetSudoku(board: SudokuBoardState, hint: String = "") { sudokuHistory = UndoRedoStack.of(board); _state.update { it.copy(sudokuState = board, sudokuElapsedSeconds = 0, sudokuCanUndo = false, sudokuCanRedo = false, sudokuHintText = hint, sudokuShareCode = SudokuShareCodec.encode(board)) } }
    private fun pushSudoku(board: SudokuBoardState, hint: String = _state.value.sudokuHintText) { sudokuHistory = sudokuHistory.push(board); _state.update { it.copy(sudokuState = board, sudokuCanUndo = sudokuHistory.canUndo, sudokuCanRedo = sudokuHistory.canRedo, sudokuHintText = hint) } }

    // --- Party Decks (forwarded) ---
    fun selectDeck(type: DeckType) = decks.selectDeck(type)
    fun setDeckLanguage(lang: DeckLanguage) = decks.setDeckLanguage(lang)
    fun setAdultModeEnabled(enabled: Boolean) = decks.setAdultModeEnabled(enabled)
    fun updateSipDeckFilter(filter: SipDeckFilter) = decks.updateSipDeckFilter(filter)
    fun configureBuzzTap(categories: Set<BuzzTapCategory> = _state.value.buzzTapCategories, intensity: DrinkIntensity = _state.value.buzzTapIntensity, twoPlayerOnly: Boolean = _state.value.buzzTapTwoPlayerOnly) = decks.configureBuzzTap(categories, intensity, twoPlayerOnly)
    fun setWayQuestCategories(cats: Set<WayQuestCategory>) = decks.setWayQuestCategories(cats)
    fun setFactQuestCategories(cats: Set<FactQuestCategory>) = decks.setFactQuestCategories(cats)
    fun cureVirus(cardId: String) = decks.cureVirus(cardId)
    fun adjustDeckSips(playerId: String, delta: Int) = decks.adjustDeckSips(playerId, delta)
    fun recordWayQuestWinner(playerId: String, points: Int = 1) = decks.recordWayQuestWinner(playerId, points)
    fun speakCurrentCard(): Boolean = decks.speakCurrentCard()
    fun drawDeckCard(): Boolean = decks.drawDeckCard()
    fun completeDeckCard(skipped: Boolean) = decks.completeDeckCard(skipped)
    fun undoDeck(): Boolean = decks.undoDeck()

    // --- Digital AI Tables (+ Arschloch CARD_SWAP) ---
    fun selectDigitalGame(id: String) { if (id !in DIGITAL_IDS) return; _state.update { it.copy(selectedDigitalId = id) }; syncDigitalSnapshot() }
    fun setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }
    fun resetDigitalGame(id: String = _state.value.selectedDigitalId) { engines.resetDigital(id, activePlayerIds()); syncDigitalSnapshot() }
    fun stepDigitalBotTurn() { engines.stepDigital(_state.value.selectedDigitalId, _state.value.botDifficulty, activePlayerIds()); syncDigitalSnapshot() }
    fun nextDigitalRound() { engines.nextDigitalRound(_state.value.selectedDigitalId, activePlayerIds()); syncDigitalSnapshot() }
    fun startArschlochSwapPhase(): Boolean = engines.startArschlochSwapPhase().also { if (it) syncDigitalSnapshot() }
    fun autoCompleteArschlochSwaps(): Boolean = engines.autoCompleteArschlochSwaps().also { if (it) syncDigitalSnapshot() }
    fun submitArschlochSwap(fromPlayerId: String, cardIds: List<String>): Boolean = engines.submitArschlochSwap(fromPlayerId, cardIds).also { if (it) syncDigitalSnapshot() }
    fun performDigitalAction(actionId: String) { engines.performDigitalAction(_state.value.selectedDigitalId, actionId, activePlayerIds()); syncDigitalSnapshot() }

    // --- Gamification Preferences, Cosmetics, Leaderboard & Backfill ---
    fun ensureGamificationProfile(playerId: String): PlayerGamificationProfile = _state.value.gamificationProfiles[playerId] ?: PlayerGamificationProfile(playerId, playerName(playerId)).also { p -> _state.update { it.copy(gamificationProfiles = it.gamificationProfiles + (playerId to p)) } }
    fun selectGamificationPlayer(playerId: String) { ensureGamificationProfile(playerId); _state.update { it.copy(gamificationSelectedPlayerId = playerId) }; refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode) }
    fun setPlayerGamificationPreferences(playerId: String, gamificationOptIn: Boolean, leaderboardOptIn: Boolean) {
        val p = ensureGamificationProfile(playerId).copy(gamificationOptedIn = gamificationOptIn, leaderboardOptedIn = leaderboardOptIn)
        _state.update {
            val active = activePlayerIds()
            val nextSelected = if (it.gamificationSelectedPlayerId.isBlank() || it.gamificationSelectedPlayerId !in active) playerId else it.gamificationSelectedPlayerId
            it.copy(gamificationSelectedPlayerId = nextSelected, gamificationProfiles = it.gamificationProfiles + (playerId to p))
        }
        refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode); saveToDisk()
    }
    fun selectPlayerTitle(playerId: String, titleId: String) { val p = ensureGamificationProfile(playerId); if (titleId in p.unlockedTitles) { _state.update { it.copy(gamificationProfiles = it.gamificationProfiles + (playerId to p.copy(selectedTitleId = titleId))) }; saveToDisk() } }
    fun selectPlayerFrame(playerId: String, frameId: String) { val p = ensureGamificationProfile(playerId); if (frameId in p.unlockedFrames) { _state.update { it.copy(gamificationProfiles = it.gamificationProfiles + (playerId to p.copy(selectedFrameId = frameId))) }; saveToDisk() } }
    fun refreshGamificationLeaderboard(mode: String = _state.value.gamificationLeaderboardMode) {
        val cur = _state.value
        val active = activePlayerIds()
        val reqId = cur.gamificationSelectedPlayerId.takeIf { it.isNotBlank() && (it in cur.gamificationProfiles || it in active) } ?: active.first()
        val req = cur.gamificationProfiles[reqId] ?: PlayerGamificationProfile(reqId, playerName(reqId))
        _state.update { it.copy(gamificationLeaderboardMode = mode, gamificationLeaderboard = runCatching { gamificationEngine.buildLeaderboard(mode, req, it.gamificationProfiles.values.toList()) }.getOrNull()) }
    }
    fun retroactiveBackfillGamification() {
        val s = _state.value; val today = LocalDate.now().toString(); val profiles = s.gamificationProfiles.toMutableMap()
        for (p in s.players) {
            val base = profiles[p.id] ?: PlayerGamificationProfile(p.id, p.name)
            val summaries = s.sessions.filter { p.id in it.scores }.map { sess ->
                val ord = if (NexScoreDesktopSupport.isLowestWins(sess.gameType)) sess.scores.entries.sortedBy { it.value } else sess.scores.entries.sortedByDescending { it.value }
                val rank = (ord.indexOfFirst { it.key == p.id } + 1).coerceAtLeast(1)
                MatchSummary(sess.id, sess.gameType, sess.startTimeIso, sess.startTimeIso.take(10).ifBlank { today }, rank == 1, rank, sess.scores.size, sess.scores[p.id] ?: 0)
            }
            profiles[p.id] = gamificationEngine.backfillSessions(base, summaries)
        }
        _state.update { it.copy(gamificationProfiles = profiles, statusMessage = "Backfilled gamification for ${profiles.size} profiles") }
        refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode); saveToDisk()
    }

    // --- Hub Options, LWW Sync & Rooms (forwarded) ---
    fun refreshHubOptions(): NexScoreHubOptions? = DesktopNexScoreSync.fetchHubOptions(http, hubBaseUrlProvider(), hubTokenProvider())?.also { opts ->
        _state.update { it.copy(hubOptions = opts, adultModeEnabled = opts.adultModeEnabled, deckLanguage = opts.defaultLanguage, ttsEnabled = opts.enableTts, statusMessage = "Loaded Hub options") }
        decks.syncDeckConfigs(); saveToDisk()
    }
    fun syncWithHub(): Boolean = DesktopNexScoreSync.syncWithHub(http, hubBaseUrlProvider(), hubTokenProvider(), _state.value, gamificationEngine).let { out ->
        _state.update { s -> s.copy(players = out.players, groups = out.groups, sessions = out.sessions, leaderboards = rebuildLeaderboards(out.players, out.sessions), tombstones = out.tombstones, activeSaves = out.activeSaves, sudokuStats = out.sudokuStats, gamificationProfiles = out.gamificationProfiles, hubLastSyncMs = out.serverTimeMs, hubSyncStatus = out.message, statusMessage = out.message) }
        refreshGamificationLeaderboard(_state.value.gamificationLeaderboardMode); saveToDisk(); out.ok
    }
    fun refreshHubRooms(): List<String> = DesktopNexScoreSync.listHubRooms(http, hubBaseUrlProvider(), hubTokenProvider()).also { l -> _state.update { it.copy(hubAvailableRooms = l) } }
    fun closeHubRoom(code: String): Boolean = DesktopNexScoreSync.deleteHubRoom(http, hubBaseUrlProvider(), hubTokenProvider(), code).also { ok -> if (ok) _state.update { it.copy(hubAvailableRooms = it.hubAvailableRooms - code, statusMessage = "Closed room $code") } }
    fun hostHubRoom(gameType: String = _state.value.selectedScoreboardId, hostName: String = playerName(activePlayerIds().first())): Boolean = hub.hostHubRoom(gameType, hostName)
    fun joinHubRoom(rawCode: String, playerName: String = playerName(activePlayerIds().first())): Boolean = hub.joinHubRoom(rawCode, playerName)
    fun connectHubRoom(rawCode: String, peerName: String = "Desktop", isHost: Boolean = false): Boolean = hub.connectHubRoom(rawCode, peerName, isHost)
    fun sendHubStateUpdate(patch: JSONObject, replace: Boolean = false): Boolean = hub.sendHubStateUpdate(patch, replace)
    internal fun handleHubMessage(raw: String) = hub.handleHubMessage(raw)
    fun disconnectHubRoom() = hub.disconnectHubRoom()
    override fun close() = hub.disconnectHubRoom()

    private fun syncScoreboardSnapshot() { val (scores, summary) = engines.scoreboardSnapshot(_state.value.selectedScoreboardId); _state.update { it.copy(scoreboardVersion = it.scoreboardVersion + 1, volleyballState = engines.volleyball.state, schafkopfStockCents = engines.schafkopfBoard.state.stockCents, activeScoreboardScores = scores, activeScoreboardSummary = summary) } }
    private fun syncDigitalSnapshot() { val snap = engines.digitalSnapshot(_state.value.selectedDigitalId); _state.update { it.copy(digitalRound = snap.round, digitalPhase = snap.phase, digitalScores = snap.scores, digitalSnapshot = snap, pendingCardSwaps = snap.pendingSwaps) } }
    private fun rebuildLeaderboards(players: List<Player>, sessions: List<GameSession>): Map<String, List<LeaderboardEntry>> {
        val names = players.associate { it.id to it.name }
        return sessions.filter { it.completed }.groupBy { it.gameType }.mapValues { (gameType, list) ->
            val lowestWins = NexScoreDesktopSupport.isLowestWins(gameType)
            val stats = linkedMapOf<String, LeaderboardEntry>()
            for (sess in list) {
                val target = (if (lowestWins) sess.scores.values.minOrNull() else sess.scores.values.maxOrNull()) ?: continue
                for ((pid, sc) in sess.scores) {
                    val prev = stats[pid] ?: LeaderboardEntry(pid, names[pid] ?: pid)
                    val best = if (prev.gamesPlayed == 0) sc else if (lowestWins) minOf(prev.bestScore, sc) else maxOf(prev.bestScore, sc)
                    stats[pid] = prev.copy(gamesPlayed = prev.gamesPlayed + 1, wins = prev.wins + if (sc == target) 1 else 0, totalScore = prev.totalScore + sc, bestScore = best)
                }
            }
            if (lowestWins) stats.values.sortedWith(compareByDescending<LeaderboardEntry> { it.wins }.thenBy { it.totalScore })
            else stats.values.sortedWith(compareByDescending<LeaderboardEntry> { it.wins }.thenByDescending { it.totalScore })
        }
    }
    private fun loadFromDisk() {
        if (!Files.isRegularFile(storageFile)) return
        try {
            val e = DesktopNexScoreSync.decodeLocal(Files.readString(storageFile, StandardCharsets.UTF_8))
            _state.update { it.copy(players = e.backup.players, groups = e.backup.groups, sessions = e.backup.sessions, leaderboards = rebuildLeaderboards(e.backup.players, e.backup.sessions), tombstones = e.tombstones, activeSaves = e.activeSaves, favoriteGameIds = e.favoriteGameIds, sudokuStats = e.sudokuStats, sudokuCompletedCampaignLevels = e.completedCampaignLevels, gamificationProfiles = e.gamificationProfiles, sfxEnabled = e.sfxEnabled, ttsEnabled = e.ttsEnabled, hubLastSyncMs = e.hubLastSyncMs, hubOptions = e.hubOptions) }
        } catch (ex: RuntimeException) { DesktopLog.w(TAG, ex) { "Could not decode nexscore.json" } }
        catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Could not read nexscore.json" } }
    }
    private fun saveToDisk() {
        try { DesktopCache.createPrivateDirectories(dataDir); Files.writeString(storageFile, DesktopNexScoreSync.encodeLocal(_state.value, Instant.now().toString()), StandardCharsets.UTF_8) }
        catch (ex: IOException) { DesktopLog.w(TAG, ex) { "Could not persist nexscore.json" } }
    }

    companion object {
        private const val TAG = "DesktopNexScore"
        val DEFAULT_BOTS = listOf("bot-1", "bot-2", "bot-3", "bot-4")
        val SCOREBOARD_IDS = listOf("wizard", "qwixx", "schafkopf", "kniffel", "arschloch", "darts", "phase10", "romme", "generic", "volleyball", "volleyball_beach")
        val DIGITAL_IDS = listOf("wizard_digital", "schafkopf_digital", "arschloch_digital", "kniffel_digital", "qwixx_digital", "romme_digital", "phase10_digital")
    }
}
