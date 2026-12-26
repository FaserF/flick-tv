// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.nexscore.digital.*
import de.faserf.nexscore.digital.KniffelCategory as DigKniffelCategory
import de.faserf.nexscore.digital.QwixxColor as DigQwixxColor
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import kotlin.random.Random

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
)

/** Encapsulates all 11 NexScore scoreboard engines and 7 digital AI-bot engines. */
internal class DesktopNexScoreEngines(seed: Long = 42L) {
    val volleyball = VolleyballScoreEngine()
    val wizardBoard = WizardScoreEngine()
    val qwixxBoard = QwixxScoreEngine()
    val schafkopfBoard = SchafkopfScoreEngine()
    val kniffelBoard = KniffelScoreEngine()
    val arschlochBoard = ArschlochScoreEngine()
    val dartsBoard = DartsScoreEngine()
    val phase10Board = Phase10ScoreEngine()
    val rommeBoard = RommeScoreEngine()
    val genericBoard = GenericScoreEngine()

    private val wizardDig = WizardDigitalEngine(Random(seed + 1))
    private val schafkopfDig = SchafkopfDigitalEngine(Random(seed + 2))
    private val arschlochDig = ArschlochDigitalEngine(Random(seed + 3))
    private val kniffelDig = KniffelDigitalEngine(Random(seed + 4))
    private val qwixxDig = QwixxDigitalEngine(Random(seed + 5))
    private val rommeDig = RommeDigitalEngine(Random(seed + 6))
    private val phase10Dig = Phase10DigitalEngine(Random(seed + 7))

    private var activeDigitalRoster: List<String> = DesktopNexScoreController.DEFAULT_BOTS
    private var wizardDigState = wizardDig.initializeGame(activeDigitalRoster, totalRounds = 5)
    private var schafkopfDigState = schafkopfDig.initializeGame(activeDigitalRoster)
    private var arschlochDigState = arschlochDig.initializeGame(activeDigitalRoster)
    private var kniffelDigState = kniffelDig.initializeGame(activeDigitalRoster)
    private var qwixxDigState = qwixxDig.initializeGame(activeDigitalRoster)
    private var rommeDigState = rommeDig.initializeGame(activeDigitalRoster)
    private var phase10DigState = phase10Dig.initializeGame(activeDigitalRoster)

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
        phase10Board.initPlayers(safeIds)
        rommeBoard.initPlayers(minTwo)
        genericBoard.initPlayers(safeIds)
    }

    fun syncRosterToScoreboards(ids: List<String>) {
        val safeIds = ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }
        val four = (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(4)
        val minTwo = if (safeIds.size >= 2) safeIds else (safeIds + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(2)
        if (wizardBoard.state.rounds.isEmpty()) wizardBoard.initGame(minTwo, wizardBoard.state.scoringVariant)
        if (qwixxBoard.state.sheets.values.all { it.crosses.isEmpty() && it.misthrows == 0 }) qwixxBoard.initPlayers(safeIds, qwixxBoard.state.variant)
        if (schafkopfBoard.state.rounds.isEmpty()) schafkopfBoard.initPlayers(four)
        if (kniffelBoard.state.playerSheets.values.all { it.scores.isEmpty() && it.bonusKniffels == 0 }) kniffelBoard.initPlayers(safeIds)
        if (arschlochBoard.state.rounds.isEmpty()) arschlochBoard.initPlayers(minTwo.take(8))
        if (dartsBoard.state.playerStates.values.all { it.rounds.isEmpty() }) dartsBoard.initPlayers(safeIds, dartsBoard.state.targetScore, dartsBoard.state.finishType)
        if (phase10Board.state.playerStates.values.all { it.totalScore == 0 && it.completedPhases.isEmpty() }) phase10Board.initPlayers(safeIds, phase10Board.state.variant)
        if (rommeBoard.state.rounds.isEmpty()) rommeBoard.initPlayers(minTwo)
        if (genericBoard.state.rounds.size <= 1 && genericBoard.state.playerTotals.values.all { it == 0 }) genericBoard.initPlayers(safeIds)
    }

    fun undoScoreboard(id: String): Boolean = when (id) {
        "wizard" -> wizardBoard.undo(); "qwixx" -> qwixxBoard.undo(); "schafkopf" -> schafkopfBoard.undo()
        "kniffel" -> kniffelBoard.undo(); "arschloch" -> arschlochBoard.undo(); "darts" -> dartsBoard.undo()
        "phase10" -> phase10Board.undo(); "romme" -> rommeBoard.undo(); "generic" -> genericBoard.undo()
        else -> volleyball.undo()
    }

    fun redoScoreboard(id: String): Boolean = when (id) {
        "wizard" -> wizardBoard.redo(); "qwixx" -> qwixxBoard.redo(); "schafkopf" -> schafkopfBoard.redo()
        "kniffel" -> kniffelBoard.redo(); "arschloch" -> arschlochBoard.redo(); "darts" -> dartsBoard.redo()
        "phase10" -> phase10Board.redo(); "romme" -> rommeBoard.redo(); "generic" -> genericBoard.redo()
        else -> volleyball.redo()
    }

    fun setWizardVariant(ids: List<String>, variant: WizardScoringVariant, cannotEqual: Boolean, anniversary: Boolean) {
        val list = if (ids.size >= 2) ids else (ids + DesktopNexScoreController.DEFAULT_BOTS).distinct().take(2)
        wizardBoard.initGame(list, scoringVariant = variant, cannotEqualRoundIndex = cannotEqual, anniversaryCards = anniversary)
    }

    fun addWizardRound(bids: Map<String, Int>, tricks: Map<String, Int>, blownTricks: Int = 0) =
        wizardBoard.addRound(WizardRound(wizardBoard.state.rounds.size + 1, bids, tricks, blownTricks))

    fun crossQwixx(playerId: String, color: ScoreQwixxColor, number: Int): Boolean = qwixxBoard.crossNumber(playerId, color, number)
    fun addQwixxMisthrow(playerId: String): Boolean = qwixxBoard.addMisthrow(playerId)
    fun lockQwixxRow(color: ScoreQwixxColor) = qwixxBoard.lockRow(color)
    fun setQwixxVariant(variant: QwixxVariant) = qwixxBoard.setVariant(variant)

    fun addSchafkopfRound(
        gameType: SchafkopfGameType, activePlayerId: String, partnerPlayerId: String?,
        activeTeamPoints: Int, schneider: Boolean, schwarz: Boolean, runners: Int, baseTariffCents: Int, isBockRound: Boolean,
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
        schafkopfBoard.addRound(
            SchafkopfRound(
                schafkopfBoard.state.rounds.size + 1, gameType, activePlayerId,
                if (gameType == SchafkopfGameType.SAUSPIEL) partnerPlayerId else null, pts,
                schneider, schwarz, runners.coerceAtLeast(0), baseTariffCents.coerceAtLeast(1), isBockRound,
            ),
        )
    }

    fun recordKniffel(playerId: String, category: ScoreKniffelCategory, score: Int): Boolean =
        kniffelBoard.recordScore(playerId, category, score.coerceAtLeast(0))

    fun addKniffelBonus(playerId: String): Boolean = kniffelBoard.addBonusKniffel(playerId)
    fun recordArschlochRound(finishOrder: Map<String, Int>) { if (finishOrder.size >= 2) arschlochBoard.recordRound(finishOrder) }
    fun initDarts(ids: List<String>, targetScore: Int, finishType: DartsFinishType) =
        dartsBoard.initPlayers(ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }, targetScore, finishType)

    /** Returns `false` if the direct round score busted. */
    fun addDartsDirect(playerId: String, score: Int): Boolean {
        val before = dartsBoard.remainingScores()[playerId] ?: return false
        if (!dartsBoard.addRound(playerId, DartRound(isDirect = true, directScore = score.coerceIn(0, 180)))) return false
        return (dartsBoard.remainingScores()[playerId] ?: before) < before || score == 0
    }

    /** Returns `false` if the throw round busted. */
    fun addDartsThrows(playerId: String, throws: List<DartThrow>): Boolean {
        val before = dartsBoard.remainingScores()[playerId] ?: return false
        if (!dartsBoard.addRound(playerId, DartRound(throws = throws))) return false
        return (dartsBoard.remainingScores()[playerId] ?: before) < before
    }

    fun initPhase10(ids: List<String>, variant: Phase10Variant) =
        phase10Board.initPlayers(ids.ifEmpty { DesktopNexScoreController.DEFAULT_BOTS }, variant)

    fun recordPhase10Round(playerId: String, penaltyPoints: Int, completedPhase: Boolean): Boolean =
        phase10Board.recordPlayerRound(playerId, penaltyPoints.coerceAtLeast(0), completedPhase)

    fun addRommeRound(winnerId: String, rawPenalties: Map<String, Int>, isHandRomme: Boolean) =
        rommeBoard.addRound(winnerId, rawPenalties.mapValues { it.value.coerceAtLeast(0) }, isHandRomme)

    fun quickAddGeneric(playerId: String, delta: Int): Boolean = genericBoard.quickAdd(playerId, delta)

    fun scoreboardSnapshot(scoreboardId: String): Pair<Map<String, Int>, String> = when (scoreboardId) {
        "wizard" -> wizardBoard.scores() to "Rounds: ${wizardBoard.state.rounds.size} · ${wizardBoard.state.scoringVariant.name}"
        "qwixx" -> qwixxBoard.scores() to "Locked: ${qwixxBoard.state.globallyLockedRows.size}/2 · ${qwixxBoard.state.variant.name}"
        "schafkopf" -> schafkopfBoard.balancesCents() to "Rounds: ${schafkopfBoard.state.rounds.size} · Bock: ${schafkopfBoard.state.bockRoundsRemaining}"
        "kniffel" -> kniffelBoard.scores() to "13-category scorecard (bonus +35 at 63)"
        "arschloch" -> arschlochBoard.state.playerStates.mapValues { it.value.points } to "Rounds: ${arschlochBoard.state.rounds.size}"
        "darts" -> dartsBoard.remainingScores() to "${dartsBoard.state.targetScore} ${dartsBoard.state.finishType.name} · Winner: ${dartsBoard.winner() ?: "-"}"
        "phase10" -> phase10Board.state.playerStates.mapValues { it.value.currentPhase } to "${phase10Board.state.variant.name} · Phase progress"
        "romme" -> rommeBoard.scores() to "Rounds: ${rommeBoard.state.rounds.size} (Hand-Rommé ×2)"
        "generic" -> genericBoard.state.playerTotals to "Rounds: ${genericBoard.state.rounds.size}"
        else -> {
            val st = volleyball.state
            mapOf(st.teamAName to st.currentSet.scoreA, st.teamBName to st.currentSet.scoreB) to
                "${st.ruleSet.name} · Sets ${st.setsWonA}:${st.setsWonB} · Set ${st.currentSetIndex + 1}"
        }
    }

    private fun digitalRosterFor(id: String, players: List<String>): List<String> {
        val base = (players + DesktopNexScoreController.DEFAULT_BOTS).distinct()
        return when (id) {
            "schafkopf_digital" -> base.take(4)
            "wizard_digital", "arschloch_digital" -> base.take(players.size.coerceIn(3, 6).takeIf { players.size >= 3 } ?: 4)
            "romme_digital", "phase10_digital" -> base.take(players.size.coerceIn(2, 6).takeIf { players.size >= 2 } ?: 3)
            else -> players.ifEmpty { base.take(2) }.take(6)
        }
    }

    fun resetDigital(id: String, playerIds: List<String>) {
        activeDigitalRoster = digitalRosterFor(id, playerIds)
        when (id) {
            "wizard_digital" -> wizardDigState = wizardDig.initializeGame(activeDigitalRoster, totalRounds = 5)
            "schafkopf_digital" -> schafkopfDigState = schafkopfDig.initializeGame(activeDigitalRoster)
            "arschloch_digital" -> arschlochDigState = arschlochDig.initializeGame(activeDigitalRoster)
            "kniffel_digital" -> kniffelDigState = kniffelDig.initializeGame(activeDigitalRoster)
            "qwixx_digital" -> qwixxDigState = qwixxDig.initializeGame(activeDigitalRoster)
            "romme_digital" -> rommeDigState = rommeDig.initializeGame(activeDigitalRoster)
            "phase10_digital" -> phase10DigState = phase10Dig.initializeGame(activeDigitalRoster)
        }
    }

    fun nextDigitalRound(id: String, playerIds: List<String>) {
        val r = digitalRosterFor(id, playerIds)
        when (id) {
            "wizard_digital" -> wizardDigState = when (wizardDigState.phase) {
                WizardPhase.SCORING -> wizardDig.startNextRound(wizardDigState)
                WizardPhase.FINISHED -> wizardDig.initializeGame(r, totalRounds = 5)
                else -> wizardDigState
            }
            "schafkopf_digital" -> if (schafkopfDigState.phase == SchafkopfPhase.SCORING) schafkopfDigState = schafkopfDig.startNextRound(schafkopfDigState)
            "arschloch_digital" -> if (arschlochDigState.phase == ArschlochPhase.ROUND_END) arschlochDigState = arschlochDig.startNextRound(arschlochDigState)
            "phase10_digital" -> phase10DigState = when (phase10DigState.phase) {
                Phase10GamePhase.ROUND_END -> phase10Dig.startNextRound(phase10DigState)
                Phase10GamePhase.FINISHED -> phase10Dig.initializeGame(r)
                else -> phase10DigState
            }
            "romme_digital" -> if (rommeDigState.phase == RommePhase.FINISHED) rommeDigState = rommeDig.initializeGame(r)
            "kniffel_digital" -> if (kniffelDigState.phase == KniffelPhase.FINISHED) kniffelDigState = kniffelDig.initializeGame(r)
            "qwixx_digital" -> if (qwixxDigState.phase == QwixxPhase.FINISHED) qwixxDigState = qwixxDig.initializeGame(r)
        }
    }

    fun performDigitalAction(id: String, actionId: String, playerIds: List<String>) {
        if (actionId == "next_round") { nextDigitalRound(id, playerIds); return }
        when (id) {
            "wizard_digital" -> when {
                actionId.startsWith("bid:") -> wizardDigState = wizardDig.placeBid(wizardDigState, wizardDigState.currentPlayerId, actionId.removePrefix("bid:").toInt())
                actionId.startsWith("card:") -> wizardDig.legalPlays(wizardDigState, wizardDigState.currentPlayerId).firstOrNull { it.id == actionId.removePrefix("card:") }?.let { wizardDigState = wizardDig.playCard(wizardDigState, wizardDigState.currentPlayerId, it) }
            }
            "schafkopf_digital" -> when {
                actionId.startsWith("contract:") -> {
                    val p = actionId.removePrefix("contract:").split(":")
                    schafkopfDigState = schafkopfDig.selectContract(schafkopfDigState, schafkopfDigState.currentPlayerId, SchafkopfContract.valueOf(p[0]), p.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(BavarianSuit::valueOf))
                }
                actionId.startsWith("card:") -> schafkopfDig.legalPlays(schafkopfDigState, schafkopfDigState.currentPlayerId).firstOrNull { it.id == actionId.removePrefix("card:") }?.let { schafkopfDigState = schafkopfDig.playCard(schafkopfDigState, schafkopfDigState.currentPlayerId, it) }
            }
            "arschloch_digital" -> when {
                actionId == "pass" -> arschlochDigState = arschlochDig.pass(arschlochDigState, arschlochDigState.currentPlayerId)
                actionId.startsWith("play:") -> {
                    val ids = actionId.removePrefix("play:").split(",").toSet()
                    arschlochDig.legalPlays(arschlochDigState, arschlochDigState.currentPlayerId).firstOrNull { combo -> combo.map { it.id }.toSet() == ids }?.let { arschlochDigState = arschlochDig.playCards(arschlochDigState, arschlochDigState.currentPlayerId, it) }
                }
            }
            "kniffel_digital" -> when {
                actionId == "roll" && kniffelDigState.rollsLeft > 0 -> kniffelDigState = kniffelDig.rollDice(kniffelDigState)
                actionId.startsWith("hold:") -> kniffelDigState = kniffelDig.toggleHold(kniffelDigState, actionId.removePrefix("hold:").toInt())
                actionId.startsWith("cat:") -> kniffelDigState = kniffelDig.scoreCategory(kniffelDigState, DigKniffelCategory.valueOf(actionId.removePrefix("cat:")))
            }
            "qwixx_digital" -> when {
                actionId == "roll" && qwixxDigState.phase == QwixxPhase.ROLLING -> qwixxDigState = qwixxDig.rollDice(qwixxDigState)
                actionId.startsWith("white:") -> qwixxDigState = qwixxDig.crossWhiteSum(qwixxDigState, qwixxDigState.activePlayerId, DigQwixxColor.valueOf(actionId.removePrefix("white:")))
                actionId.startsWith("color:") -> { val (c, s) = actionId.removePrefix("color:").split(":"); qwixxDigState = qwixxDig.crossColorSum(qwixxDigState, qwixxDigState.activePlayerId, DigQwixxColor.valueOf(c), s.toInt()) }
                actionId == "skip" -> qwixxDigState = qwixxDig.skipPhase(qwixxDigState)
                actionId == "penalty" -> qwixxDigState = qwixxDig.addPenalty(qwixxDigState, qwixxDigState.activePlayerId)
                actionId == "end_turn" -> qwixxDigState = qwixxDig.endTurn(qwixxDigState)
            }
            "romme_digital" -> {
                val hand = rommeDigState.playerStates[rommeDigState.currentPlayerId]?.hand.orEmpty()
                when {
                    actionId == "draw_pile" -> rommeDigState = rommeDig.drawFromPile(rommeDigState, rommeDigState.currentPlayerId)
                    actionId == "draw_discard" -> rommeDigState = rommeDig.drawFromDiscard(rommeDigState, rommeDigState.currentPlayerId)
                    actionId == "meld" -> rommeDig.findCandidateMelds(hand).takeIf { it.isNotEmpty() }?.let { rommeDigState = rommeDig.meldGroups(rommeDigState, rommeDigState.currentPlayerId, it) }
                    actionId.startsWith("discard:") -> hand.firstOrNull { it.id == actionId.removePrefix("discard:") }?.let { rommeDigState = rommeDig.discardCard(rommeDigState, rommeDigState.currentPlayerId, it) }
                }
            }
            "phase10_digital" -> {
                val ps = phase10DigState.playerStates[phase10DigState.currentPlayerId]
                when {
                    actionId == "draw_pile" -> phase10DigState = phase10Dig.drawFromPile(phase10DigState, phase10DigState.currentPlayerId)
                    actionId == "draw_discard" -> phase10DigState = phase10Dig.drawFromDiscard(phase10DigState, phase10DigState.currentPlayerId)
                    actionId == "lay_phase" -> ps?.let { phase10Dig.findPhaseGroups(it.hand, it.currentPhase) }?.let { phase10DigState = phase10Dig.layDownPhase(phase10DigState, phase10DigState.currentPlayerId, it) }
                    actionId.startsWith("discard:") -> ps?.hand?.firstOrNull { it.id == actionId.removePrefix("discard:") }?.let { phase10DigState = phase10Dig.discardCard(phase10DigState, phase10DigState.currentPlayerId, it) }
                }
            }
        }
    }

    fun stepDigital(id: String, diff: BotDifficulty, playerIds: List<String>) {
        when (id) {
            "wizard_digital" -> wizardDigState = when (wizardDigState.phase) {
                WizardPhase.BIDDING -> wizardDig.placeBid(wizardDigState, wizardDigState.currentPlayerId, wizardDig.computeBotBid(wizardDigState, wizardDigState.currentPlayerId, diff))
                WizardPhase.PLAYING -> wizardDig.playCard(wizardDigState, wizardDigState.currentPlayerId, wizardDig.chooseBotCard(wizardDigState, wizardDigState.currentPlayerId, diff))
                WizardPhase.SCORING -> wizardDig.startNextRound(wizardDigState)
                WizardPhase.FINISHED -> wizardDig.initializeGame(digitalRosterFor(id, playerIds), totalRounds = 5)
            }
            "schafkopf_digital" -> schafkopfDigState = when (schafkopfDigState.phase) {
                SchafkopfPhase.GAME_SELECT -> {
                    val (c, s) = schafkopfDig.chooseBotContract(schafkopfDigState, schafkopfDigState.currentPlayerId, diff)
                    val resolved = if (schafkopfDigState.redealCount >= 6 && c == SchafkopfContract.PASS) {
                        val callable = schafkopfDig.callableSauspielSuits(schafkopfDigState.hands[schafkopfDigState.currentPlayerId].orEmpty())
                        if (callable.isNotEmpty()) SchafkopfContract.SAUSPIEL to callable.first() else SchafkopfContract.WENZ to null
                    } else c to s
                    schafkopfDig.selectContract(schafkopfDigState, schafkopfDigState.currentPlayerId, resolved.first, resolved.second)
                }
                SchafkopfPhase.PLAYING -> schafkopfDig.playCard(schafkopfDigState, schafkopfDigState.currentPlayerId, schafkopfDig.chooseBotCard(schafkopfDigState, schafkopfDigState.currentPlayerId, diff))
                SchafkopfPhase.SCORING -> schafkopfDig.startNextRound(schafkopfDigState)
            }
            "arschloch_digital" -> arschlochDigState = if (arschlochDigState.phase == ArschlochPhase.ROUND_END) arschlochDig.startNextRound(arschlochDigState) else {
                val pid = arschlochDigState.currentPlayerId
                arschlochDig.chooseBotMove(arschlochDigState, pid, diff)?.let { arschlochDig.playCards(arschlochDigState, pid, it) } ?: arschlochDig.pass(arschlochDigState, pid)
            }
            "kniffel_digital" -> kniffelDigState = if (kniffelDigState.phase == KniffelPhase.FINISHED) kniffelDig.initializeGame(digitalRosterFor(id, playerIds)) else {
                var st = if (kniffelDigState.rollsLeft > 0) kniffelDig.rollDice(kniffelDigState) else kniffelDigState
                if (st.rollsLeft > 0) kniffelDig.chooseBotHolds(st, diff)?.let { st = kniffelDig.rollDice(kniffelDig.setHolds(st, it)) }
                kniffelDig.scoreCategory(st, kniffelDig.chooseBotCategory(st, diff))
            }
            "qwixx_digital" -> qwixxDigState = if (qwixxDigState.phase == QwixxPhase.FINISHED) qwixxDig.initializeGame(digitalRosterFor(id, playerIds)) else {
                var st = if (qwixxDigState.phase == QwixxPhase.ROLLING) qwixxDig.rollDice(qwixxDigState) else qwixxDigState
                if (st.phase == QwixxPhase.WHITE_CHOICE) st = qwixxDig.chooseBotWhiteMove(st, st.activePlayerId, diff)?.let { qwixxDig.crossWhiteSum(st, st.activePlayerId, it) } ?: qwixxDig.skipPhase(st)
                if (st.phase == QwixxPhase.COLOR_CHOICE) st = qwixxDig.chooseBotColorMove(st, st.activePlayerId, diff)?.let { qwixxDig.crossColorSum(st, st.activePlayerId, it.first, it.second) } ?: qwixxDig.skipPhase(st)
                if (st.phase == QwixxPhase.OTHER_PLAYERS) qwixxDig.endTurn(st) else st
            }
            "romme_digital" -> rommeDigState = if (rommeDigState.phase == RommePhase.PLAYING) rommeDig.playBotTurn(rommeDigState, rommeDigState.currentPlayerId, diff) else rommeDig.initializeGame(digitalRosterFor(id, playerIds))
            "phase10_digital" -> phase10DigState = when (phase10DigState.phase) {
                Phase10GamePhase.PLAYING -> phase10Dig.playBotTurn(phase10DigState, phase10DigState.currentPlayerId, diff)
                Phase10GamePhase.ROUND_END -> phase10Dig.startNextRound(phase10DigState)
                Phase10GamePhase.FINISHED -> phase10Dig.initializeGame(digitalRosterFor(id, playerIds))
            }
        }
    }

    fun digitalSnapshot(id: String): DigitalSnapshot = when (id) {
        "wizard_digital" -> wizardSnapshot()
        "schafkopf_digital" -> schafkopfSnapshot()
        "arschloch_digital" -> arschlochSnapshot()
        "kniffel_digital" -> kniffelSnapshot()
        "qwixx_digital" -> qwixxSnapshot()
        "romme_digital" -> rommeSnapshot()
        else -> phase10Snapshot()
    }

    private fun wizardSnapshot(): DigitalSnapshot {
        val st = wizardDigState
        val hand = st.hands[st.currentPlayerId].orEmpty()
        val actions = when (st.phase) {
            WizardPhase.BIDDING -> (0..st.currentRound).map { DigitalAction("bid:$it", "Bid $it") }
            WizardPhase.PLAYING -> wizardDig.legalPlays(st, st.currentPlayerId).map { c ->
                DigitalAction("card:${c.id}", when (c.type) { WizardCardType.WIZARD -> "Wizard"; WizardCardType.JESTER -> "Jester"; WizardCardType.NORMAL -> "${c.suit?.code ?: ""}${c.value ?: ""}" })
            }
            WizardPhase.SCORING, WizardPhase.FINISHED -> listOf(DigitalAction("next_round", if (st.phase == WizardPhase.SCORING) "Next Round" else "New Game"))
        }
        return DigitalSnapshot(st.currentRound, st.phase.name, st.currentPlayerId, "Trump: ${st.trumpSuit?.name ?: "None"} · Trick: ${st.currentTrick.playOrder.size}/${st.playerOrder.size}", st.totalScores, handLabels = hand.map { "${it.type.name.take(1)}:${it.suit?.code ?: ""}${it.value ?: ""}" }, actions = actions, canAdvanceRound = st.phase == WizardPhase.SCORING || st.phase == WizardPhase.FINISHED)
    }

    private fun schafkopfSnapshot(): DigitalSnapshot {
        val st = schafkopfDigState
        val hand = st.hands[st.currentPlayerId].orEmpty()
        val actions = when (st.phase) {
            SchafkopfPhase.GAME_SELECT -> listOf(DigitalAction("contract:PASS:", "Pass")) + schafkopfDig.callableSauspielSuits(hand).map { DigitalAction("contract:SAUSPIEL:${it.name}", "Sauspiel ${it.displayName}") } + listOf(DigitalAction("contract:WENZ:", "Wenz"), DigitalAction("contract:SOLO:HERZ", "Solo Herz"))
            SchafkopfPhase.PLAYING -> schafkopfDig.legalPlays(st, st.currentPlayerId).map { DigitalAction("card:${it.id}", it.shortLabel) }
            SchafkopfPhase.SCORING -> listOf(DigitalAction("next_round", "Next Round"))
        }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.currentPlayerId, "Contract: ${st.contract.name} · Trick: ${st.currentTrick.playOrder.size}/4", st.totalScores, handLabels = hand.map { it.shortLabel }, actions = actions, canAdvanceRound = st.phase == SchafkopfPhase.SCORING)
    }

    private fun arschlochSnapshot(): DigitalSnapshot {
        val st = arschlochDigState
        val hand = st.playerStates[st.currentPlayerId]?.hand.orEmpty()
        val actions = if (st.phase == ArschlochPhase.ROUND_END) listOf(DigitalAction("next_round", "Next Round")) else listOf(DigitalAction("pass", "Pass")) + arschlochDig.legalPlays(st, st.currentPlayerId).take(12).map { combo -> DigitalAction("play:${combo.joinToString(",") { it.id }}", combo.joinToString("+") { it.shortLabel }) }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.currentPlayerId, "Pile: ${st.currentPileCount}×${st.currentPileRank} · Passes: ${st.consecutivePasses}", st.playerStates.mapValues { it.value.totalPoints }, handLabels = hand.map { it.shortLabel }, actions = actions, canAdvanceRound = st.phase == ArschlochPhase.ROUND_END)
    }

    private fun kniffelSnapshot(): DigitalSnapshot {
        val st = kniffelDigState
        val actions = if (st.phase == KniffelPhase.FINISHED) listOf(DigitalAction("next_round", "New Game")) else buildList {
            if (st.rollsLeft > 0) add(DigitalAction("roll", "Roll (${st.rollsLeft} left)"))
            st.held.forEachIndexed { idx, h -> add(DigitalAction("hold:$idx", "D${idx + 1}: ${st.dice[idx]}${if (h) " ✓" else ""}")) }
            kniffelDig.availableCategories(st, st.currentPlayerId).forEach { cat -> add(DigitalAction("cat:${cat.name}", "${cat.name.replace('_', ' ')} (${kniffelDig.calculateScore(st.dice, cat)})")) }
        }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.currentPlayerId, "Rolls left: ${st.rollsLeft}", st.playerStates.mapValues { it.value.totalScore }, diceValues = st.dice, diceHolds = st.held, actions = actions, canAdvanceRound = st.phase == KniffelPhase.FINISHED)
    }

    private fun qwixxSnapshot(): DigitalSnapshot {
        val st = qwixxDigState
        val row = st.playerStates[st.activePlayerId]?.rows.orEmpty()
        val actions = when (st.phase) {
            QwixxPhase.ROLLING -> listOf(DigitalAction("roll", "Roll Dice"))
            QwixxPhase.WHITE_CHOICE -> DigQwixxColor.entries.filter { it !in st.globalLockedRows && row[it]?.canCross(st.whiteSum) == true }.map { DigitalAction("white:${it.name}", "White ${st.whiteSum} → ${it.name}") } + DigitalAction("skip", "Skip White")
            QwixxPhase.COLOR_CHOICE -> DigQwixxColor.entries.filter { it !in st.globalLockedRows }.flatMap { c -> st.colorSums(c).filter { row[c]?.canCross(it) == true }.map { DigitalAction("color:${c.name}:$it", "${c.name} $it") } } + DigitalAction("skip", "Skip Color")
            QwixxPhase.OTHER_PLAYERS -> listOf(DigitalAction("penalty", "Misthrow -5"), DigitalAction("end_turn", "End Turn"))
            QwixxPhase.FINISHED -> listOf(DigitalAction("next_round", "New Game"))
        }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.activePlayerId, "White: ${st.whiteDice.joinToString("+")}=${st.whiteSum} · Locked: ${st.globalLockedRows.size}/2", st.playerStates.mapValues { it.value.totalScore }, diceValues = st.whiteDice + st.colorDice.values, actions = actions, canAdvanceRound = st.phase == QwixxPhase.FINISHED)
    }

    private fun rommeSnapshot(): DigitalSnapshot {
        val st = rommeDigState
        val ps = st.playerStates[st.currentPlayerId]
        val hand = ps?.hand.orEmpty()
        val actions = if (st.phase == RommePhase.FINISHED) listOf(DigitalAction("next_round", "New Game"))
        else if (ps?.hasDrawn != true) listOfNotNull(DigitalAction("draw_pile", "Draw Pile (${st.drawPile.size})"), st.discardPile.lastOrNull()?.let { DigitalAction("draw_discard", "Take Discard") })
        else buildList {
            if (rommeDig.findCandidateMelds(hand).isNotEmpty()) add(DigitalAction("meld", "Meld Candidate"))
            hand.take(10).forEach { c -> add(DigitalAction("discard:${c.id}", "Discard ${if (c.rank == 0) "JKR" else "S${c.suit}:${c.rank}"}")) }
        }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.currentPlayerId, "Draw: ${st.drawPile.size} · Melds: ${ps?.melds?.size ?: 0}", st.totalScores, handLabels = hand.map { if (it.rank == 0) "JKR" else "S${it.suit}:${it.rank}" }, actions = actions, canAdvanceRound = st.phase == RommePhase.FINISHED)
    }

    private fun phase10Snapshot(): DigitalSnapshot {
        val st = phase10DigState
        val ps = st.playerStates[st.currentPlayerId]
        val hand = ps?.hand.orEmpty()
        val actions = when (st.phase) {
            Phase10GamePhase.ROUND_END -> listOf(DigitalAction("next_round", "Next Round"))
            Phase10GamePhase.FINISHED -> listOf(DigitalAction("next_round", "New Game"))
            Phase10GamePhase.PLAYING -> if (ps?.hasDrawn != true) listOfNotNull(DigitalAction("draw_pile", "Draw Pile (${st.drawPile.size})"), st.discardPile.lastOrNull()?.let { DigitalAction("draw_discard", "Take Discard") })
            else buildList {
                if (!ps.hasLaidPhase && phase10Dig.findPhaseGroups(hand, ps.currentPhase) != null) add(DigitalAction("lay_phase", "Lay Phase ${ps.currentPhase}"))
                hand.take(10).forEach { c -> add(DigitalAction("discard:${c.id}", "Drop ${when { c.isWild -> "WILD"; c.isSkip -> "SKIP"; else -> "C${c.colorIndex}:${c.value}" }}")) }
            }
        }
        return DigitalSnapshot(st.roundNumber, st.phase.name, st.currentPlayerId, "Phase ${ps?.currentPhase ?: 1} · Draw: ${st.drawPile.size}", st.playerStates.mapValues { it.value.totalPoints }, handLabels = hand.map { when { it.isWild -> "W"; it.isSkip -> "S"; else -> "C${it.colorIndex}:${it.value}" } }, actions = actions, canAdvanceRound = st.phase != Phase10GamePhase.PLAYING)
    }
}
