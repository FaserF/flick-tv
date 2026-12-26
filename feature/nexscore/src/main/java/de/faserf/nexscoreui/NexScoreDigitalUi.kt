// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelPhase
import de.faserf.nexscore.digital.Phase10GamePhase
import de.faserf.nexscore.digital.QwixxColor
import de.faserf.nexscore.digital.QwixxPhase
import de.faserf.nexscore.digital.RommePhase
import de.faserf.nexscore.digital.SchafkopfContract
import de.faserf.nexscore.digital.SchafkopfPhase
import de.faserf.nexscore.digital.WizardPhase

/**
 * Interactive playable UI for all 7 digital tabletop engines:
 * renders real hands, dice, cards, legal moves, safe `SCORING`/`ROUND_END` transitions,
 * and AI bot turn stepping.
 */
@Composable
internal fun NexScoreDigitalScreen(
    gameId: String,
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.replace('_', ' ').uppercase(),
            subtitle = "Interactive Digital · Bot ${state.botDifficulty.name}",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_bot_turn), { controller.playBotTurn(gameId) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                    NexScoreFocusButton(stringResource(R.string.nexscore_save_session), {
                        val sc = controller.digitalScores(gameId)
                        if (sc.isNotEmpty()) controller.recordSession(gameId, sc)
                    }, isTv = isTv, outlined = true)
                    NexScoreFocusButton("New Deal", { controller.startDigitalGame(gameId) }, isTv = isTv, outlined = true)
                }
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(BotDifficulty.entries) { diff ->
                        NexScoreFocusButton(diff.name, { controller.setBotDifficulty(diff) }, isTv = isTv, outlined = state.botDifficulty != diff)
                    }
                    items(listOf(1, 2, 3, 4, 5)) { n ->
                        NexScoreFocusButton("${n} Bots", { controller.setDigitalBotCount(n); controller.startDigitalGame(gameId) }, isTv = isTv, outlined = state.digitalBotCount != n)
                    }
                }
            }
            item {
                val standings = controller.digitalScores(gameId)
                if (standings.isNotEmpty()) {
                    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
                        Text("Live Standings", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        val line = standings.entries.sortedByDescending { it.value }.joinToString("  ·  ") { (pid, sc) -> "${controller.playerName(pid)}: $sc" }
                        Text(line, color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    }
                }
            }
            item {
                when (gameId) {
                    "wizard_digital" -> WizardDigitalBody(controller, state.digitalVersion, isTv)
                    "qwixx_digital" -> QwixxDigitalBody(controller, state.digitalVersion, isTv)
                    "kniffel_digital" -> KniffelDigitalBody(controller, state.digitalVersion, isTv)
                    "arschloch_digital" -> ArschlochDigitalBody(controller, state.digitalVersion, isTv)
                    "phase10_digital" -> Phase10DigitalBody(controller, state.digitalVersion, isTv)
                    "romme_digital" -> RommeDigitalBody(controller, state.digitalVersion, isTv)
                    "schafkopf_digital" -> SchafkopfDigitalBody(controller, state.digitalVersion, isTv)
                }
            }
        }
    }
}

@Composable
private fun WizardDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.wizardDigitalState ?: return
    val hand = st.hands[st.currentPlayerId].orEmpty()
    val legalIds = c.wizardDigital.legalPlays(st, st.currentPlayerId).map { it.id }.toSet()
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
        Text("Round ${st.currentRound}/${st.totalRounds} · ${st.phase.name} · Trump: ${st.trumpSuit?.name ?: "None"}", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
        Text("Active: ${c.playerName(st.currentPlayerId)} · Trick: ${st.currentTrick.playedCards.values.joinToString { it.shortLabel }.ifBlank { "—" }}", color = NexScorePalette.TextPrimary)
        when (st.phase) {
            WizardPhase.BIDDING -> {
                Text("Place Bid:", color = NexScorePalette.Amber, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items((0..st.currentRound).toList()) { bid ->
                        NexScoreFocusButton("$bid", { c.wizardHumanBid(bid) })
                    }
                }
                Text("Hand: ${hand.joinToString(" ") { it.shortLabel }}", color = NexScorePalette.TextSecondary, fontSize = 13.sp)
            }
            WizardPhase.PLAYING -> {
                Text("Play Legal Card:", color = NexScorePalette.Emerald, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(hand, key = { it.id }) { card ->
                        NexScoreFocusButton(card.shortLabel, { c.wizardHumanPlayCard(card) }, outlined = card.id !in legalIds, enabled = card.id in legalIds)
                    }
                }
            }
            WizardPhase.SCORING -> {
                Text("Round complete! Scores: ${st.totalScores.entries.joinToString { "${c.playerName(it.key)} ${it.value}" }}", color = NexScorePalette.Amber)
                NexScoreFocusButton("Next Round", c::wizardNextRound, containerColor = NexScorePalette.Emerald)
            }
            WizardPhase.FINISHED -> {
                Text("Game Over! Final: ${st.totalScores.entries.joinToString { "${c.playerName(it.key)} ${it.value}" }}", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun QwixxDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.qwixxDigitalState ?: return
    val ps = st.playerStates[st.activePlayerId]
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
        Text("Round ${st.roundNumber} · ${st.phase.name} · Active: ${c.playerName(st.activePlayerId)}", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
        Text("White: ${st.whiteDice.joinToString("+")} = ${st.whiteSum} · Color Dice: ${st.colorDice.entries.joinToString { "${it.key.name.take(1)}:${it.value}" }}", color = NexScorePalette.TextPrimary)
        when (st.phase) {
            QwixxPhase.ROLLING -> NexScoreFocusButton("Roll Dice", c::qwixxHumanRoll, containerColor = NexScorePalette.Emerald)
            QwixxPhase.WHITE_CHOICE -> LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(QwixxColor.entries) { col ->
                    val ok = col !in st.globalLockedRows && ps?.rows?.get(col)?.canCross(st.whiteSum) == true
                    NexScoreFocusButton("${col.name} ${st.whiteSum}", { c.qwixxHumanCrossWhite(col) }, enabled = ok)
                }
                item { NexScoreFocusButton("Skip", c::qwixxHumanSkip, outlined = true) }
            }
            QwixxPhase.COLOR_CHOICE -> LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QwixxColor.entries.forEach { col ->
                    st.colorSums(col).forEach { sum ->
                        val ok = col !in st.globalLockedRows && ps?.rows?.get(col)?.canCross(sum) == true
                        item { NexScoreFocusButton("${col.name.take(1)} $sum", { c.qwixxHumanCrossColor(col, sum) }, enabled = ok) }
                    }
                }
                item { NexScoreFocusButton("Skip", c::qwixxHumanSkip, outlined = true) }
            }
            QwixxPhase.OTHER_PLAYERS -> NexScoreFocusButton("End Turn", c::qwixxHumanEndTurn, containerColor = NexScorePalette.Emerald)
            QwixxPhase.FINISHED -> Text("Game Finished!", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold)
        }
        Text("Score: ${ps?.totalScore ?: 0} · Penalties: ${ps?.penalties ?: 0}/4", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun KniffelDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.kniffelDigitalState ?: return
    val available = c.kniffelDigital.availableCategories(st, st.currentPlayerId)
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
        Text("Round ${st.roundNumber}/13 · ${c.playerName(st.currentPlayerId)} · Rolls Left: ${st.rollsLeft}", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold)
        if (st.phase == KniffelPhase.FINISHED) {
            Text("Game Over!", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                st.dice.forEachIndexed { idx, value ->
                    val held = st.held[idx]
                    NexScoreFocusButton(
                        "${if (held) "🔒" else "🎲"} $value",
                        { c.kniffelHumanToggleHold(idx) },
                        outlined = !held,
                        enabled = st.rollsLeft in 1..2,
                    )
                }
                NexScoreFocusButton("Roll", c::kniffelHumanRoll, enabled = st.rollsLeft > 0, containerColor = NexScorePalette.Amber)
            }
            Text("Score Category:", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(available) { cat ->
                    val pts = c.kniffelDigital.calculateScore(st.dice, cat)
                    NexScoreFocusButton("${cat.name.take(6)} ($pts)", { c.kniffelHumanScore(cat) }, enabled = st.phase == KniffelPhase.SCORING, outlined = pts == 0)
                }
            }
        }
    }
}

@Composable
private fun ArschlochDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.arschlochDigitalState ?: return
    val legal = c.arschlochDigital.legalPlays(st, st.currentPlayerId)
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
        Text("Round ${st.roundNumber} · ${st.phase.name} · Active: ${c.playerName(st.currentPlayerId)}", color = NexScorePalette.Accent, fontWeight = FontWeight.Bold)
        Text("Pile: ${if (st.currentPileRank > 0) "${st.currentPileCount}× rank ${st.currentPileRank}" else "Empty (Lead)"}", color = NexScorePalette.TextPrimary)
        if (st.phase == ArschlochPhase.ROUND_END) {
            NexScoreFocusButton("Next Round (Card Swap)", c::arschlochNextRound, containerColor = NexScorePalette.Emerald)
        } else if (st.phase == ArschlochPhase.CARD_SWAP) {
            Text("CARD SWAP Phase (${st.pendingSwaps.size - st.submittedSwaps.size} pending)", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
            st.pendingSwaps.forEach { sw ->
                val done = sw.fromPlayerId in st.submittedSwaps
                val hand = st.playerStates[sw.fromPlayerId]?.hand.orEmpty()
                val tag = if (sw.mustGiveBest) "best ${sw.count}" else "any ${sw.count}"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${if (done) "✓ " else ""}${c.playerName(sw.fromPlayerId)} → ${c.playerName(sw.toPlayerId)} ($tag)", color = NexScorePalette.TextPrimary, fontSize = 12.sp)
                    if (!done && hand.size >= sw.count) {
                        val pick = if (sw.mustGiveBest) hand.takeLast(sw.count) else hand.take(sw.count)
                        NexScoreFocusButton("Send", { c.arschlochSubmitSwap(sw.fromPlayerId, pick) }, isTv = false)
                    }
                }
            }
            NexScoreFocusButton("Auto-Complete All Swaps", c::arschlochAutoSwap, containerColor = NexScorePalette.Emerald)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(legal.take(12)) { combo ->
                    NexScoreFocusButton(combo.joinToString("") { it.shortLabel }, { c.arschlochHumanPlay(combo) })
                }
                if (st.currentPileRank > 0) {
                    item { NexScoreFocusButton("Pass", c::arschlochHumanPass, outlined = true) }
                }
            }
        }
    }
}

@Composable
private fun Phase10DigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.phase10DigitalState ?: return
    val ps = st.playerStates[st.currentPlayerId] ?: return
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Rose) {
        Text("Round ${st.roundNumber} · ${st.phase.name} · ${c.playerName(st.currentPlayerId)} (Phase ${ps.currentPhase})", color = NexScorePalette.Rose, fontWeight = FontWeight.Bold)
        if (st.phase == Phase10GamePhase.ROUND_END) {
            NexScoreFocusButton("Next Round", c::phase10NextRound, containerColor = NexScorePalette.Emerald)
        } else if (st.phase == Phase10GamePhase.PLAYING) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("Draw Deck (${st.drawPile.size})", c::phase10HumanDrawPile, enabled = !ps.hasDrawn)
                NexScoreFocusButton("Draw Discard", c::phase10HumanDrawDiscard, outlined = true, enabled = !ps.hasDrawn && st.discardPile.isNotEmpty())
                NexScoreFocusButton("Lay Phase", c::phase10HumanLayPhase, containerColor = NexScorePalette.Emerald, enabled = ps.hasDrawn && !ps.hasLaidPhase)
            }
            Text("Tap card to discard (${ps.hand.size}):", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ps.hand, key = { it.id }) { card ->
                    val lbl = when { card.isWild -> "W"; card.isSkip -> "S"; else -> "C${card.colorIndex}:${card.value}" }
                    NexScoreFocusButton(lbl, { c.phase10HumanDiscard(card) }, outlined = !ps.hasDrawn, enabled = ps.hasDrawn)
                }
            }
        }
    }
}

@Composable
private fun RommeDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.rommeDigitalState ?: return
    val ps = st.playerStates[st.currentPlayerId] ?: return
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
        Text("Round ${st.roundNumber} · ${st.phase.name} · ${c.playerName(st.currentPlayerId)}", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
        if (st.phase == RommePhase.FINISHED) {
            Text("Winner: ${st.winnerId?.let(c::playerName) ?: "—"}", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("Draw Deck (${st.drawPile.size})", c::rommeHumanDrawPile, enabled = !ps.hasDrawn)
                NexScoreFocusButton("Draw Discard", c::rommeHumanDrawDiscard, outlined = true, enabled = !ps.hasDrawn && st.discardPile.isNotEmpty())
                NexScoreFocusButton("Meld Valid", c::rommeHumanMeldAuto, containerColor = NexScorePalette.Emerald, enabled = ps.hasDrawn)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ps.hand, key = { it.id }) { card ->
                    val lbl = if (card.isJoker) "🃏" else "S${card.suit}:${card.rank}"
                    NexScoreFocusButton(lbl, { c.rommeHumanDiscard(card) }, outlined = !ps.hasDrawn, enabled = ps.hasDrawn)
                }
            }
        }
    }
}

@Composable
private fun SchafkopfDigitalBody(c: NexScoreController, @Suppress("UNUSED_PARAMETER") version: Int, isTv: Boolean) {
    val st = c.schafkopfDigitalState ?: return
    val hand = st.hands[st.currentPlayerId].orEmpty()
    val legalIds = c.schafkopfDigital.legalPlays(st, st.currentPlayerId).map { it.id }.toSet()
    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
        Text("Round ${st.roundNumber} · ${st.phase.name} · Contract: ${st.contract.name} · ${c.playerName(st.currentPlayerId)}", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
        when (st.phase) {
            SchafkopfPhase.GAME_SELECT -> {
                val callable = c.schafkopfDigital.callableSauspielSuits(hand)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { NexScoreFocusButton("PASS", { c.schafkopfHumanContract(SchafkopfContract.PASS) }, outlined = true) }
                    callable.forEach { s ->
                        item { NexScoreFocusButton("Sauspiel ${s.displayName}", { c.schafkopfHumanContract(SchafkopfContract.SAUSPIEL, s) }) }
                    }
                    item { NexScoreFocusButton("Wenz", { c.schafkopfHumanContract(SchafkopfContract.WENZ) }) }
                    item { NexScoreFocusButton("Solo Eichel", { c.schafkopfHumanContract(SchafkopfContract.SOLO_EICHEL) }) }
                    item { NexScoreFocusButton("Solo Gras", { c.schafkopfHumanContract(SchafkopfContract.SOLO_GRAS) }) }
                    item { NexScoreFocusButton("Solo Herz", { c.schafkopfHumanContract(SchafkopfContract.SOLO_HERZ) }) }
                    item { NexScoreFocusButton("Solo Schellen", { c.schafkopfHumanContract(SchafkopfContract.SOLO_SCHELLEN) }) }
                }
                Text("Hand: ${hand.joinToString(" ") { it.shortLabel }}", color = NexScorePalette.TextSecondary, fontSize = 13.sp)
            }
            SchafkopfPhase.PLAYING -> {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(hand, key = { it.id }) { card ->
                        NexScoreFocusButton(card.shortLabel, { c.schafkopfHumanPlayCard(card) }, outlined = card.id !in legalIds, enabled = card.id in legalIds)
                    }
                }
            }
            SchafkopfPhase.SCORING -> {
                Text("Round Summary: ${st.lastRoundSummary?.let { "Active ${it.activePoints} vs ${it.opponentPoints}" } ?: "Done"}", color = NexScorePalette.Emerald)
                NexScoreFocusButton("Next Round", c::schafkopfNextRound, containerColor = NexScorePalette.Emerald)
            }
        }
    }
}
