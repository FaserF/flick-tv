// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.PendingCardSwap
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import org.json.JSONObject

/** Clickable control descriptor for digital tabletop games. */
data class DigitalAction(val id: String, val label: String, val enabled: Boolean = true)

/** Live UI projection of the currently selected digital AI tabletop game. */
data class DigitalSnapshot(
    val round: Int = 0,
    val phase: String = "READY",
    val activePlayerId: String = "",
    val detailText: String = "",
    val scores: Map<String, Int> = emptyMap(),
    val diceValues: List<Int> = emptyList(),
    val diceHolds: List<Boolean> = emptyList(),
    val handLabels: List<String> = emptyList(),
    val actions: List<DigitalAction> = emptyList(),
    val canAdvanceRound: Boolean = false,
    val pendingSwaps: List<PendingCardSwap> = emptyList(),
)

/** Encapsulates all 11 NexScore scoreboard engines and delegates 7 digital AI-bot engines. */
internal class DesktopNexScoreEngines(seed: Long = 42L) {
    val volleyball = VolleyballScoreEngine()
    val wizardBoard = WizardScoreEngine()
    val qwixxBoard = QwixxScoreEngine()
    val schafkopfBoard = SchafkopfScoreEngine()
    val kniffelBoard = KniffelScoreEngine()
    val arschlochBoard = ArschlochScoreEngine()
    val dartsBoard = DartsScoreEngine()
    val phase10Board: Phase10ScoreEngine get() = _phase10Board
    private var _phase10Board = Phase10ScoreEngine()
    val rommeBoard = RommeScoreEngine()
    val genericBoard = GenericScoreEngine()

    private val digital = DesktopNexScoreDigitalEngines(seed = seed)

    fun initScoreboards(ids: List<String>, resetVolleyball: Boolean = true) {
        val safeIds = ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }
        val four = (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(4)
        val minTwo = if (safeIds.size >= 2) safeIds else (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(2)
        if (resetVolleyball) volleyball.setupMatch(VolleyballRuleSet.DVV, "Team A", "Team B")
        wizardBoard.initGame(minTwo)
        qwixxBoard.initPlayers(safeIds)
        schafkopfBoard.initPlayers(four)
        kniffelBoard.initPlayers(safeIds)
        arschlochBoard.initPlayers(minTwo.take(8))
        dartsBoard.initPlayers(safeIds, targetScore = 501)
        _phase10Board.initPlayers(safeIds)
        rommeBoard.initPlayers(minTwo)
        genericBoard.initPlayers(safeIds)
    }

    fun syncRosterToScoreboards(ids: List<String>) {
        val safeIds = ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }
        val four = (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(4)
        val minTwo = if (safeIds.size >= 2) safeIds else (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(2)
        if (wizardBoard.state.rounds.isEmpty()) wizardBoard.initGame(minTwo, wizardBoard.state.scoringVariant, wizardBoard.state.cannotEqualRoundIndex, wizardBoard.state.anniversaryCards, ruleSticheDuertenNichtAufgehen = wizardBoard.state.ruleSticheDuertenNichtAufgehen, jesterTrumpRules = wizardBoard.state.jesterTrumpRules)
        if (qwixxBoard.state.sheets.values.all { it.crosses.isEmpty() && it.misthrows == 0 }) qwixxBoard.initPlayers(safeIds, qwixxBoard.state.variant)
        if (schafkopfBoard.state.rounds.isEmpty()) schafkopfBoard.initPlayers(four)
        if (kniffelBoard.state.playerSheets.values.all { it.scores.isEmpty() && it.bonusKniffels == 0 }) kniffelBoard.initPlayers(safeIds)
        if (arschlochBoard.state.rounds.isEmpty()) arschlochBoard.initPlayers(minTwo.take(8))
        if (dartsBoard.state.playerStates.values.all { it.rounds.isEmpty() }) dartsBoard.initPlayers(safeIds, dartsBoard.state.targetScore, dartsBoard.state.finishType, dartsBoard.state.startType)
        if (_phase10Board.state.playerStates.values.all { it.totalScore == 0 && it.completedPhases.isEmpty() }) _phase10Board.initPlayers(safeIds, _phase10Board.state.variant)
        if (rommeBoard.state.rounds.isEmpty()) rommeBoard.initPlayers(minTwo)
        if (genericBoard.state.rounds.size <= 1 && genericBoard.state.playerTotals.values.all { it == 0 }) genericBoard.initPlayers(safeIds)
    }

    fun undoScoreboard(id: String): Boolean = when (id) {
        "wizard" -> wizardBoard.undo(); "qwixx" -> qwixxBoard.undo(); "schafkopf" -> schafkopfBoard.undo()
        "kniffel" -> kniffelBoard.undo(); "arschloch" -> arschlochBoard.undo(); "darts" -> dartsBoard.undo()
        "phase10" -> _phase10Board.undo(); "romme" -> rommeBoard.undo(); "generic" -> genericBoard.undo()
        else -> volleyball.undo()
    }

    fun redoScoreboard(id: String): Boolean = when (id) {
        "wizard" -> wizardBoard.redo(); "qwixx" -> qwixxBoard.redo(); "schafkopf" -> schafkopfBoard.redo()
        "kniffel" -> kniffelBoard.redo(); "arschloch" -> arschlochBoard.redo(); "darts" -> dartsBoard.redo()
        "phase10" -> _phase10Board.redo(); "romme" -> rommeBoard.redo(); "generic" -> genericBoard.redo()
        else -> volleyball.redo()
    }

    fun setWizardVariant(ids: List<String>, variant: WizardScoringVariant, cannotEqual: Boolean, anniversary: Boolean, ruleSticheDuertenNichtAufgehen: Boolean = cannotEqual, jesterTrumpRules: JesterTrumpRule = JesterTrumpRule.NO_TRUMP) {
        val list = if (ids.size >= 2) ids else (ids + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(2)
        wizardBoard.initGame(list, scoringVariant = variant, cannotEqualRoundIndex = cannotEqual, anniversaryCards = anniversary, ruleSticheDuertenNichtAufgehen = ruleSticheDuertenNichtAufgehen, jesterTrumpRules = jesterTrumpRules)
    }

    fun wizardForbiddenBid(bidsSoFar: Map<String, Int>): Int? = wizardBoard.forbiddenBid(bidsSoFar, wizardBoard.state.rounds.size + 1)
    fun addWizardRound(bids: Map<String, Int>, tricks: Map<String, Int>, blownTricks: Int = 0) = wizardBoard.addRound(WizardRound(wizardBoard.state.rounds.size + 1, bids, tricks, blownTricks))
    fun crossQwixx(playerId: String, color: ScoreQwixxColor, number: Int): Boolean = qwixxBoard.crossNumber(playerId, color, number)
    fun addQwixxMisthrow(playerId: String): Boolean = qwixxBoard.addMisthrow(playerId)
    fun lockQwixxRow(color: ScoreQwixxColor) = qwixxBoard.lockRow(color)
    fun setQwixxVariant(variant: QwixxVariant) = qwixxBoard.setVariant(variant)

    fun addSchafkopfRound(
        gameType: SchafkopfGameType, activePlayerId: String, partnerPlayerId: String?,
        activeTeamPoints: Int, schneider: Boolean, schwarz: Boolean, runners: Int, baseTariffCents: Int, isBockRound: Boolean,
        isMussSpiel: Boolean = false,
    ) {
        val ids = schafkopfBoard.state.playerIds
        if (ids.size != 4) return
        val pts = when (gameType) {
            SchafkopfGameType.SAUSPIEL -> {
                val p1 = (activeTeamPoints / 2).coerceIn(0, 120)
                val p2 = (activeTeamPoints - p1).coerceIn(0, 120)
                val opp = (120 - activeTeamPoints).coerceAtLeast(0) / 2
                ids.associateWith { if (it == activePlayerId) p1 else if (it == partnerPlayerId) p2 else opp }
            }
            SchafkopfGameType.RAMSCH -> ids.associateWith { if (it == activePlayerId) activeTeamPoints.coerceIn(0, 120) else 20 }
            else -> {
                val opp = (120 - activeTeamPoints).coerceAtLeast(0) / 3
                ids.associateWith { if (it == activePlayerId) activeTeamPoints.coerceIn(0, 120) else opp }
            }
        }
        schafkopfBoard.addRound(SchafkopfRound(schafkopfBoard.state.rounds.size + 1, gameType, activePlayerId, if (gameType == SchafkopfGameType.SAUSPIEL) partnerPlayerId else null, pts, schneider, schwarz, runners.coerceAtLeast(0), baseTariffCents.coerceAtLeast(1), isBockRound, isMussSpiel))
    }

    fun updateSchafkopfStock(deltaEuro: Double) = schafkopfBoard.updateStock(deltaEuro)
    fun setSchafkopfBockRounds(count: Int) = schafkopfBoard.setBockRounds(count.coerceAtLeast(0))
    fun recordKniffel(playerId: String, category: ScoreKniffelCategory, score: Int): Boolean = kniffelBoard.recordScore(playerId, category, score.coerceAtLeast(0))
    fun addKniffelBonus(playerId: String): Boolean = kniffelBoard.addBonusKniffel(playerId)
    fun recordArschlochRound(finishOrder: Map<String, Int>) { if (finishOrder.size >= 2) arschlochBoard.recordRound(finishOrder) }
    fun initDarts(ids: List<String>, targetScore: Int, finishType: DartsFinishType, startType: DartsStartType = DartsStartType.STRAIGHT) = dartsBoard.initPlayers(ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }, targetScore, finishType, startType)

    fun addDartsDirect(playerId: String, score: Int): Boolean {
        val before = dartsBoard.remainingScores()[playerId] ?: return false
        if (!dartsBoard.addRound(playerId, DartRound(isDirect = true, directScore = score.coerceIn(0, 180)))) return false
        return (dartsBoard.remainingScores()[playerId] ?: before) < before || score == 0
    }

    fun addDartsThrows(playerId: String, throws: List<DartThrow>): Boolean {
        val before = dartsBoard.remainingScores()[playerId] ?: return false
        if (!dartsBoard.addRound(playerId, DartRound(throws = throws))) return false
        return (dartsBoard.remainingScores()[playerId] ?: before) < before
    }

    fun initPhase10(ids: List<String>, variant: Phase10Variant, customPhases: List<Phase10Phase> = emptyList()) {
        val safeIds = ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }
        if (variant == Phase10Variant.CUSTOM && customPhases.isNotEmpty()) {
            _phase10Board = Phase10ScoreEngine(Phase10GameState(playerStates = safeIds.associateWith { Phase10PlayerState() }, variant = variant, customPhases = customPhases))
        } else {
            _phase10Board.initPlayers(safeIds, variant)
        }
    }

    fun recordPhase10Round(playerId: String, penaltyPoints: Int, completedPhase: Boolean): Boolean = _phase10Board.recordPlayerRound(playerId, penaltyPoints.coerceAtLeast(0), completedPhase)
    fun addRommeRound(winnerId: String, rawPenalties: Map<String, Int>, isHandRomme: Boolean) = rommeBoard.addRound(winnerId, rawPenalties.mapValues { it.value.coerceAtLeast(0) }, isHandRomme)
    fun quickAddGeneric(playerId: String, delta: Int): Boolean = genericBoard.quickAdd(playerId, delta)

    fun scoreboardSnapshot(scoreboardId: String): Pair<Map<String, Int>, String> = when (scoreboardId) {
        "wizard" -> wizardBoard.scores() to "Rounds: ${wizardBoard.state.rounds.size}/${wizardBoard.state.effectiveTotalRounds()} · ${wizardBoard.state.scoringVariant.name}" + if (wizardBoard.state.isForbiddenBidActive) " · Stichregel" else ""
        "qwixx" -> qwixxBoard.scores() to "Locked: ${qwixxBoard.state.globallyLockedRows.size}/2 · ${qwixxBoard.state.variant.name}"
        "schafkopf" -> schafkopfBoard.balancesCents() to "Rounds: ${schafkopfBoard.state.rounds.size} · Stock: ${schafkopfBoard.state.stock}€ · Bock: ${schafkopfBoard.state.bockRoundsRemaining}"
        "kniffel" -> kniffelBoard.scores() to "13-category scorecard (bonus +35 at 63)"
        "arschloch" -> arschlochBoard.state.playerStates.mapValues { it.value.points } to "Rounds: ${arschlochBoard.state.rounds.size}"
        "darts" -> dartsBoard.remainingScores() to "${dartsBoard.state.targetScore} ${dartsBoard.state.startType.name}/${dartsBoard.state.finishType.name} · Winner: ${dartsBoard.winner() ?: "-"}"
        "phase10" -> _phase10Board.state.playerStates.mapValues { it.value.currentPhase } to "${_phase10Board.state.variant.name} · Phase progress"
        "romme" -> rommeBoard.scores() to "Rounds: ${rommeBoard.state.rounds.size} (Hand-Rommé ×2)"
        "generic" -> genericBoard.state.playerTotals to "Rounds: ${genericBoard.state.rounds.size}"
        else -> {
            val st = volleyball.state
            mapOf(st.teamAName to st.currentSet.scoreA, st.teamBName to st.currentSet.scoreB) to
                "${st.ruleSet.name} · Sets ${st.setsWonA}:${st.setsWonB} · Set ${st.currentSetIndex + 1}"
        }
    }

    /** Apply incoming Hub WS `state_updated` envelope into the corresponding scoreboard engine. */
    fun applyRemoteState(gameId: String, state: JSONObject): Boolean = when (gameId.lowercase()) {
        "volleyball", "volleyball_beach" -> {
            val cur = volleyball.state
            val scoreA = state.optInt("scoreA", state.optInt("score_a", cur.currentSet.scoreA)).coerceAtLeast(0)
            val scoreB = state.optInt("scoreB", state.optInt("score_b", cur.currentSet.scoreB)).coerceAtLeast(0)
            val teamA = state.optString("teamA", state.optString("team_a", cur.teamAName)).ifBlank { cur.teamAName }
            val teamB = state.optString("teamB", state.optString("team_b", cur.teamBName)).ifBlank { cur.teamBName }
            val rs = if (gameId.equals("volleyball_beach", true)) VolleyballRuleSet.BEACH else cur.ruleSet
            volleyball.setupMatch(rs, teamA, teamB)
            repeat(scoreA) { volleyball.addPoint(VolleyballScoreEngine.TEAM_A) }
            repeat(scoreB) { volleyball.addPoint(VolleyballScoreEngine.TEAM_B) }
            true
        }
        else -> {
            val totals = state.optJSONObject("scores") ?: state.optJSONObject("totals") ?: return false
            val updates = buildMap { val ks = totals.keys(); while (ks.hasNext()) { val k = ks.next(); put(k, totals.optInt(k, 0)) } }
            if (updates.isEmpty()) return false
            genericBoard.initPlayers(updates.keys.toList())
            updates.forEach { (pid, sc) -> if (sc != 0) genericBoard.quickAdd(pid, sc) }
            true
        }
    }

    fun serializeScoreboardState(scoreboardId: String): JSONObject {
        val (scores, summary) = scoreboardSnapshot(scoreboardId)
        val obj = JSONObject().put("game", scoreboardId).put("summary", summary).put("scores", JSONObject(scores))
        if (scoreboardId.startsWith("volleyball")) {
            val vb = volleyball.state
            obj.put("teamA", vb.teamAName).put("teamB", vb.teamBName)
                .put("scoreA", vb.currentSet.scoreA).put("scoreB", vb.currentSet.scoreB)
                .put("setsA", vb.setsWonA).put("setsB", vb.setsWonB)
        }
        return obj
    }

    fun resetDigital(id: String, playerIds: List<String>) = digital.resetDigital(id, playerIds)
    fun nextDigitalRound(id: String, playerIds: List<String>) = digital.nextDigitalRound(id, playerIds)
    fun performDigitalAction(id: String, actionId: String, playerIds: List<String>) = digital.performDigitalAction(id, actionId, playerIds)
    fun stepDigital(id: String, diff: BotDifficulty, playerIds: List<String>) = digital.stepDigital(id, diff, playerIds)
    fun startArschlochSwapPhase(): Boolean = digital.startArschlochSwapPhase()
    fun autoCompleteArschlochSwaps(): Boolean = digital.autoCompleteArschlochSwaps()
    fun submitArschlochSwap(fromPlayerId: String, cardIds: List<String>): Boolean = digital.submitArschlochSwap(fromPlayerId, cardIds)
    fun digitalSnapshot(id: String): DigitalSnapshot = digital.digitalSnapshot(id)
}
