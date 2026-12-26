// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.nexscore.digital.ArschlochDigitalEngine
import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelDigitalEngine
import de.faserf.nexscore.digital.KniffelPhase
import de.faserf.nexscore.digital.Phase10DigitalEngine
import de.faserf.nexscore.digital.Phase10GamePhase
import de.faserf.nexscore.digital.QwixxDigitalEngine
import de.faserf.nexscore.digital.QwixxPhase
import de.faserf.nexscore.digital.RommeDigitalEngine
import de.faserf.nexscore.digital.RommePhase
import de.faserf.nexscore.digital.SchafkopfContract
import de.faserf.nexscore.digital.SchafkopfDigitalEngine
import de.faserf.nexscore.digital.SchafkopfPhase
import de.faserf.nexscore.digital.WizardDigitalEngine
import de.faserf.nexscore.digital.WizardPhase
import de.faserf.nexscore.scoreboards.ArschlochScoreEngine
import de.faserf.nexscore.scoreboards.DartRound
import de.faserf.nexscore.scoreboards.DartThrow
import de.faserf.nexscore.scoreboards.DartsScoreEngine
import de.faserf.nexscore.scoreboards.GenericScoreEngine
import de.faserf.nexscore.scoreboards.KniffelCategory as ScoreKniffelCategory
import de.faserf.nexscore.scoreboards.KniffelScoreEngine
import de.faserf.nexscore.scoreboards.Phase10ScoreEngine
import de.faserf.nexscore.scoreboards.QwixxColor as ScoreQwixxColor
import de.faserf.nexscore.scoreboards.QwixxScoreEngine
import de.faserf.nexscore.scoreboards.RommeScoreEngine
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.SchafkopfRound
import de.faserf.nexscore.scoreboards.SchafkopfScoreEngine
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.scoreboards.WizardRound
import de.faserf.nexscore.scoreboards.WizardScoreEngine
import kotlin.random.Random

/** Encapsulates the 11 NexScore scoreboard engines and 7 digital AI-bot simulator engines. */
internal class DesktopNexScoreEngines(
    seed: Long = 42L,
    private val defaultBots: List<String> = DesktopNexScoreController.DEFAULT_BOTS,
) {
    val volleyball = VolleyballScoreEngine()
    private val wizardBoard = WizardScoreEngine()
    private val qwixxBoard = QwixxScoreEngine()
    private val schafkopfBoard = SchafkopfScoreEngine()
    private val kniffelBoard = KniffelScoreEngine()
    private val arschlochBoard = ArschlochScoreEngine()
    private val dartsBoard = DartsScoreEngine()
    private val phase10Board = Phase10ScoreEngine()
    private val rommeBoard = RommeScoreEngine()
    private val genericBoard = GenericScoreEngine()

    private val wizardDig = WizardDigitalEngine(Random(seed + 1))
    private val schafkopfDig = SchafkopfDigitalEngine(Random(seed + 2))
    private val arschlochDig = ArschlochDigitalEngine(Random(seed + 3))
    private val kniffelDig = KniffelDigitalEngine(Random(seed + 4))
    private val qwixxDig = QwixxDigitalEngine(Random(seed + 5))
    private val rommeDig = RommeDigitalEngine(Random(seed + 6))
    private val phase10Dig = Phase10DigitalEngine(Random(seed + 7))

    private var wizardDigState = wizardDig.initializeGame(defaultBots, totalRounds = 5)
    private var schafkopfDigState = schafkopfDig.initializeGame(defaultBots)
    private var arschlochDigState = arschlochDig.initializeGame(defaultBots)
    private var kniffelDigState = kniffelDig.initializeGame(defaultBots.take(2))
    private var qwixxDigState = qwixxDig.initializeGame(defaultBots.take(3))
    private var rommeDigState = rommeDig.initializeGame(defaultBots.take(2))
    private var phase10DigState = phase10Dig.initializeGame(defaultBots.take(3))

    fun initScoreboards(ids: List<String>) {
        volleyball.setupMatch(VolleyballRuleSet.DVV, "Team A", "Team B")
        wizardBoard.initGame(ids)
        qwixxBoard.initPlayers(ids)
        schafkopfBoard.initPlayers(ids.take(4))
        kniffelBoard.initPlayers(ids)
        arschlochBoard.initPlayers(ids)
        dartsBoard.initPlayers(ids)
        phase10Board.initPlayers(ids)
        rommeBoard.initPlayers(ids)
        genericBoard.initPlayers(ids)
    }

    fun recordScoreboardSamplePoint(scoreboardId: String, ids: List<String>) {
        when (scoreboardId) {
            "wizard" -> wizardBoard.addRound(WizardRound(wizardBoard.state.rounds.size + 1, ids.associateWith { 1 }, ids.associateWith { 1 }))
            "qwixx" -> qwixxBoard.crossNumber(ids.first(), ScoreQwixxColor.RED, qwixxBoard.state.sheets[ids.first()]?.crossesInRow(ScoreQwixxColor.RED)?.lastOrNull()?.plus(1) ?: 2)
            "schafkopf" -> if (ids.size >= 4) schafkopfBoard.addRound(SchafkopfRound(schafkopfBoard.state.rounds.size + 1, SchafkopfGameType.SAUSPIEL, ids[0], ids[1], ids.associateWith { 30 }))
            "kniffel" -> kniffelBoard.recordScore(ids.first(), ScoreKniffelCategory.CHANCE, 20)
            "arschloch" -> arschlochBoard.recordRound(ids.mapIndexed { i, id -> id to (i + 1) }.toMap())
            "darts" -> dartsBoard.addRound(ids.first(), DartRound(listOf(DartThrow(20, 3))))
            "phase10" -> phase10Board.recordPlayerRound(ids.first(), penaltyPoints = 15, completedPhase = true)
            "romme" -> rommeBoard.addRound(ids.first(), ids.associateWith { if (it == ids.first()) 0 else 25 })
            "generic" -> genericBoard.quickAdd(ids.first(), 10)
            else -> volleyball.addPoint(VolleyballScoreEngine.TEAM_A)
        }
    }

    fun scoreboardSnapshot(scoreboardId: String): Pair<Map<String, Int>, String> = when (scoreboardId) {
        "wizard" -> wizardBoard.scores() to "Rounds: ${wizardBoard.state.rounds.size}"
        "qwixx" -> qwixxBoard.scores() to "Locked: ${qwixxBoard.state.globallyLockedRows.size}"
        "schafkopf" -> schafkopfBoard.balancesCents() to "Rounds: ${schafkopfBoard.state.rounds.size}"
        "kniffel" -> kniffelBoard.scores() to "Kniffel scorecard"
        "arschloch" -> arschlochBoard.state.playerStates.mapValues { it.value.points } to "Rounds: ${arschlochBoard.state.rounds.size}"
        "darts" -> dartsBoard.remainingScores() to "Winner: ${dartsBoard.winner() ?: "-"}"
        "phase10" -> phase10Board.state.playerStates.mapValues { it.value.currentPhase } to "Phase progress"
        "romme" -> rommeBoard.scores() to "Rounds: ${rommeBoard.state.rounds.size}"
        "generic" -> genericBoard.state.playerTotals to "Rounds: ${genericBoard.state.rounds.size}"
        else -> {
            val st = volleyball.state
            mapOf(st.teamAName to st.currentSet.scoreA, st.teamBName to st.currentSet.scoreB) to
                "${st.ruleSet.name} · Sets ${st.setsWonA}:${st.setsWonB} · Set ${st.currentSetIndex + 1}"
        }
    }

    fun resetDigital(id: String) {
        when (id) {
            "wizard_digital" -> wizardDigState = wizardDig.initializeGame(defaultBots, totalRounds = 5)
            "schafkopf_digital" -> schafkopfDigState = schafkopfDig.initializeGame(defaultBots)
            "arschloch_digital" -> arschlochDigState = arschlochDig.initializeGame(defaultBots)
            "kniffel_digital" -> kniffelDigState = kniffelDig.initializeGame(defaultBots.take(2))
            "qwixx_digital" -> qwixxDigState = qwixxDig.initializeGame(defaultBots.take(3))
            "romme_digital" -> rommeDigState = rommeDig.initializeGame(defaultBots.take(2))
            "phase10_digital" -> phase10DigState = phase10Dig.initializeGame(defaultBots.take(3))
        }
    }

    fun stepDigital(id: String, diff: BotDifficulty) {
        when (id) {
            "wizard_digital" -> wizardDigState = when (wizardDigState.phase) {
                WizardPhase.BIDDING -> wizardDig.placeBid(wizardDigState, wizardDigState.currentPlayerId, wizardDig.computeBotBid(wizardDigState, wizardDigState.currentPlayerId, diff))
                WizardPhase.PLAYING -> wizardDig.playCard(wizardDigState, wizardDigState.currentPlayerId, wizardDig.chooseBotCard(wizardDigState, wizardDigState.currentPlayerId, diff))
                WizardPhase.SCORING -> wizardDig.startNextRound(wizardDigState)
                WizardPhase.FINISHED -> wizardDig.initializeGame(defaultBots, totalRounds = 5)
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
            "arschloch_digital" -> arschlochDigState = if (arschlochDigState.phase == ArschlochPhase.ROUND_END) {
                arschlochDig.startNextRound(arschlochDigState)
            } else {
                val pid = arschlochDigState.currentPlayerId
                val mv = arschlochDig.chooseBotMove(arschlochDigState, pid, diff)
                if (mv == null) arschlochDig.pass(arschlochDigState, pid) else arschlochDig.playCards(arschlochDigState, pid, mv)
            }
            "kniffel_digital" -> kniffelDigState = if (kniffelDigState.phase == KniffelPhase.FINISHED) {
                kniffelDig.initializeGame(defaultBots.take(2))
            } else {
                var st = kniffelDig.rollDice(kniffelDigState)
                val holds = if (st.rollsLeft > 0) kniffelDig.chooseBotHolds(st, diff) else null
                if (holds != null) st = kniffelDig.rollDice(kniffelDig.setHolds(st, holds))
                kniffelDig.scoreCategory(st, kniffelDig.chooseBotCategory(st, diff))
            }
            "qwixx_digital" -> qwixxDigState = if (qwixxDigState.phase == QwixxPhase.FINISHED) {
                qwixxDig.initializeGame(defaultBots.take(3))
            } else {
                var st = qwixxDig.rollDice(qwixxDigState)
                val w = qwixxDig.chooseBotWhiteMove(st, st.activePlayerId, diff)
                st = if (w != null) qwixxDig.crossWhiteSum(st, st.activePlayerId, w) else qwixxDig.skipPhase(st)
                val c = qwixxDig.chooseBotColorMove(st, st.activePlayerId, diff)
                st = if (c != null) qwixxDig.crossColorSum(st, st.activePlayerId, c.first, c.second) else qwixxDig.skipPhase(st)
                qwixxDig.endTurn(st)
            }
            "romme_digital" -> rommeDigState = if (rommeDigState.phase == RommePhase.PLAYING) {
                rommeDig.playBotTurn(rommeDigState, rommeDigState.currentPlayerId, diff)
            } else rommeDig.initializeGame(defaultBots.take(2))
            "phase10_digital" -> phase10DigState = when (phase10DigState.phase) {
                Phase10GamePhase.PLAYING -> phase10Dig.playBotTurn(phase10DigState, phase10DigState.currentPlayerId, diff)
                Phase10GamePhase.ROUND_END -> phase10Dig.startNextRound(phase10DigState)
                Phase10GamePhase.FINISHED -> phase10Dig.initializeGame(defaultBots.take(3))
            }
        }
    }

    fun digitalSnapshot(id: String): Triple<Int, String, Map<String, Int>> = when (id) {
        "wizard_digital" -> Triple(wizardDigState.currentRound, wizardDigState.phase.name, wizardDigState.totalScores)
        "schafkopf_digital" -> Triple(schafkopfDigState.roundNumber, schafkopfDigState.phase.name, schafkopfDigState.totalScores)
        "arschloch_digital" -> Triple(arschlochDigState.roundNumber, arschlochDigState.phase.name, arschlochDigState.playerStates.mapValues { it.value.totalPoints })
        "kniffel_digital" -> Triple(kniffelDigState.roundNumber, kniffelDigState.phase.name, kniffelDigState.playerStates.mapValues { it.value.totalScore })
        "qwixx_digital" -> Triple(qwixxDigState.roundNumber, qwixxDigState.phase.name, qwixxDigState.playerStates.mapValues { it.value.totalScore })
        "romme_digital" -> Triple(rommeDigState.roundNumber, rommeDigState.phase.name, rommeDigState.totalScores)
        else -> Triple(phase10DigState.roundNumber, phase10DigState.phase.name, phase10DigState.playerStates.mapValues { it.value.totalPoints })
    }
}
