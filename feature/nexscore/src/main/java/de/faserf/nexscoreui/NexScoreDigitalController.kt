// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.ArschlochState
import de.faserf.nexscore.digital.BavarianCard
import de.faserf.nexscore.digital.BavarianSuit
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelCategory
import de.faserf.nexscore.digital.KniffelPhase
import de.faserf.nexscore.digital.KniffelState
import de.faserf.nexscore.digital.Phase10Card
import de.faserf.nexscore.digital.Phase10GamePhase
import de.faserf.nexscore.digital.Phase10State
import de.faserf.nexscore.digital.PlayingCard
import de.faserf.nexscore.digital.QwixxColor
import de.faserf.nexscore.digital.QwixxPhase
import de.faserf.nexscore.digital.QwixxState
import de.faserf.nexscore.digital.RommeCard
import de.faserf.nexscore.digital.RommePhase
import de.faserf.nexscore.digital.RommeState
import de.faserf.nexscore.digital.SchafkopfContract
import de.faserf.nexscore.digital.SchafkopfPhase
import de.faserf.nexscore.digital.SchafkopfState
import de.faserf.nexscore.digital.WizardCard
import de.faserf.nexscore.digital.WizardPhase
import de.faserf.nexscore.digital.WizardState

/**
 * Safe phase-aware bot turn runners and human move helpers for all 7 digital engines.
 * Never crashes when a game is in `SCORING`, `ROUND_END`, or `FINISHED` phases.
 */
internal object NexScoreDigitalActions {

    fun stepWizardBot(c: NexScoreController, st: WizardState, diff: BotDifficulty): WizardState = when (st.phase) {
        WizardPhase.BIDDING -> c.wizardDigital.placeBid(st, st.currentPlayerId, c.wizardDigital.computeBotBid(st, st.currentPlayerId, diff))
        WizardPhase.PLAYING -> c.wizardDigital.playCard(st, st.currentPlayerId, c.wizardDigital.chooseBotCard(st, st.currentPlayerId, diff))
        WizardPhase.SCORING -> c.wizardDigital.startNextRound(st)
        WizardPhase.FINISHED -> st
    }

    fun stepQwixxBot(c: NexScoreController, st: QwixxState, diff: BotDifficulty): QwixxState {
        if (st.phase == QwixxPhase.FINISHED) return st
        var next = if (st.phase == QwixxPhase.ROLLING) c.qwixxDigital.rollDice(st) else st
        if (next.phase == QwixxPhase.WHITE_CHOICE) {
            val white = c.qwixxDigital.chooseBotWhiteMove(next, next.activePlayerId, diff)
            next = if (white != null) c.qwixxDigital.crossWhiteSum(next, next.activePlayerId, white) else c.qwixxDigital.skipPhase(next)
        }
        if (next.phase == QwixxPhase.COLOR_CHOICE) {
            val cm = c.qwixxDigital.chooseBotColorMove(next, next.activePlayerId, diff)
            next = if (cm != null) c.qwixxDigital.crossColorSum(next, next.activePlayerId, cm.first, cm.second) else c.qwixxDigital.skipPhase(next)
        }
        return if (next.phase == QwixxPhase.OTHER_PLAYERS) c.qwixxDigital.endTurn(next) else next
    }

    fun stepKniffelBot(c: NexScoreController, st: KniffelState, diff: BotDifficulty): KniffelState {
        if (st.phase == KniffelPhase.FINISHED) return st
        var next = if (st.phase == KniffelPhase.ROLLING) c.kniffelDigital.rollDice(st) else st
        if (next.rollsLeft in 1..2) {
            val holds = c.kniffelDigital.chooseBotHolds(next, diff)
            if (holds != null) {
                next = c.kniffelDigital.rollDice(c.kniffelDigital.setHolds(next, holds))
            }
        }
        val cat = c.kniffelDigital.chooseBotCategory(next, diff)
        return c.kniffelDigital.scoreCategory(next, cat)
    }

    fun stepArschlochBot(c: NexScoreController, st: ArschlochState, diff: BotDifficulty): ArschlochState = when (st.phase) {
        ArschlochPhase.CARD_SWAP -> c.arschlochDigital.autoCompletePendingSwaps(st)
        ArschlochPhase.PLAYING -> {
            val move = c.arschlochDigital.chooseBotMove(st, st.currentPlayerId, diff)
            if (move != null) c.arschlochDigital.playCards(st, st.currentPlayerId, move)
            else if (st.currentPileRank > 0) c.arschlochDigital.pass(st, st.currentPlayerId)
            else {
                val firstLegal = c.arschlochDigital.legalPlays(st, st.currentPlayerId).firstOrNull()
                if (firstLegal != null) c.arschlochDigital.playCards(st, st.currentPlayerId, firstLegal) else st
            }
        }
        ArschlochPhase.ROUND_END -> c.arschlochDigital.startNextRoundWithSwapPhase(st)
    }

    fun stepPhase10Bot(c: NexScoreController, st: Phase10State, diff: BotDifficulty): Phase10State = when (st.phase) {
        Phase10GamePhase.PLAYING -> c.phase10Digital.playBotTurn(st, st.currentPlayerId, diff)
        Phase10GamePhase.ROUND_END -> c.phase10Digital.startNextRound(st)
        Phase10GamePhase.FINISHED -> st
    }

    fun stepRommeBot(c: NexScoreController, st: RommeState, diff: BotDifficulty): RommeState = when (st.phase) {
        RommePhase.PLAYING -> c.rommeDigital.playBotTurn(st, st.currentPlayerId, diff)
        RommePhase.FINISHED -> st
    }

    fun stepSchafkopfBot(c: NexScoreController, st: SchafkopfState, diff: BotDifficulty): SchafkopfState = when (st.phase) {
        SchafkopfPhase.GAME_SELECT -> {
            val (contract, suit) = c.schafkopfDigital.chooseBotContract(st, st.currentPlayerId, diff)
            c.schafkopfDigital.selectContract(st, st.currentPlayerId, contract, suit)
        }
        SchafkopfPhase.PLAYING -> c.schafkopfDigital.playCard(st, st.currentPlayerId, c.schafkopfDigital.chooseBotCard(st, st.currentPlayerId, diff))
        SchafkopfPhase.SCORING -> c.schafkopfDigital.startNextRound(st)
    }

    fun playHumanWizardBid(c: NexScoreController, st: WizardState, bid: Int): WizardState? =
        runCatching { c.wizardDigital.placeBid(st, st.currentPlayerId, bid) }.getOrNull()

    fun playHumanWizardCard(c: NexScoreController, st: WizardState, card: WizardCard): WizardState? =
        runCatching { c.wizardDigital.playCard(st, st.currentPlayerId, card) }.getOrNull()

    fun playHumanQwixxWhite(c: NexScoreController, st: QwixxState, color: QwixxColor): QwixxState? =
        runCatching { c.qwixxDigital.crossWhiteSum(st, st.activePlayerId, color) }.getOrNull()

    fun playHumanQwixxColor(c: NexScoreController, st: QwixxState, color: QwixxColor, sum: Int): QwixxState? =
        runCatching { c.qwixxDigital.crossColorSum(st, st.activePlayerId, color, sum) }.getOrNull()

    fun playHumanKniffelHold(c: NexScoreController, st: KniffelState, dieIndex: Int): KniffelState? =
        runCatching { c.kniffelDigital.toggleHold(st, dieIndex) }.getOrNull()

    fun playHumanKniffelScore(c: NexScoreController, st: KniffelState, cat: KniffelCategory): KniffelState? =
        runCatching { c.kniffelDigital.scoreCategory(st, cat) }.getOrNull()

    fun playHumanArschloch(c: NexScoreController, st: ArschlochState, cards: List<PlayingCard>): ArschlochState? =
        runCatching { c.arschlochDigital.playCards(st, st.currentPlayerId, cards) }.getOrNull()

    fun submitArschlochSwap(c: NexScoreController, st: ArschlochState, fromPlayerId: String, cards: List<PlayingCard>): ArschlochState? =
        runCatching { c.arschlochDigital.submitCardSwap(st, fromPlayerId, cards) }.getOrNull()

    fun playHumanPhase10Discard(c: NexScoreController, st: Phase10State, card: Phase10Card): Phase10State? =
        runCatching { c.phase10Digital.discardCard(st, st.currentPlayerId, card) }.getOrNull()

    fun playHumanRommeDiscard(c: NexScoreController, st: RommeState, card: RommeCard): RommeState? =
        runCatching { c.rommeDigital.discardCard(st, st.currentPlayerId, card) }.getOrNull()

    fun playHumanSchafkopfContract(c: NexScoreController, st: SchafkopfState, contract: SchafkopfContract, suit: BavarianSuit?): SchafkopfState? =
        runCatching { c.schafkopfDigital.selectContract(st, st.currentPlayerId, contract, suit) }.getOrNull()

    fun playHumanSchafkopfCard(c: NexScoreController, st: SchafkopfState, card: BavarianCard): SchafkopfState? =
        runCatching { c.schafkopfDigital.playCard(st, st.currentPlayerId, card) }.getOrNull()
}
