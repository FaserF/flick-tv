// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DrinkIntensity
import de.faserf.nexscore.decks.SipDeckCategory
import de.faserf.nexscore.decks.SipDeckTaskTag
import de.faserf.nexscore.digital.BotDifficulty
import java.util.Locale

/**
 * Party Decks UI supporting SipDeck (18+/category/tag/intensity/2P filters + Hydration/Virus badges),
 * BuzzTap, WayQuest (Android TextToSpeech), and FactQuest (clickable source links).
 */
@Composable
internal fun NexScoreDeckScreen(
    gameId: String,
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val tts = remember(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) instance?.language = Locale.ENGLISH
        }
        instance
    }
    DisposableEffect(tts) {
        onDispose { runCatching { tts.shutdown() } }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.uppercase(),
            subtitle = "Party Deck · ${state.deckLanguage.name}",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(
                        if (state.deckLanguage == DeckLanguage.EN) "EN" else "DE",
                        { controller.setDeckLanguage(if (state.deckLanguage == DeckLanguage.EN) DeckLanguage.DE else DeckLanguage.EN) },
                        isTv = isTv,
                        outlined = true,
                    )
                    if (gameId == "sipdeck" || gameId == "buzztap") {
                        NexScoreFocusButton(
                            if (state.adultModeEnabled) "18+ ON" else "18+ OFF",
                            { controller.setAdultMode(!state.adultModeEnabled) },
                            isTv = isTv,
                            outlined = !state.adultModeEnabled,
                            containerColor = NexScorePalette.Rose,
                        )
                    }
                }
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (gameId) {
                "sipdeck" -> {
                    val f = state.sipDeck.filter
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(DrinkIntensity.entries) { intensity ->
                                NexScoreFocusButton(intensity.name, { controller.updateSipDeckFilter(f.copy(intensity = intensity)) }, isTv = isTv, outlined = f.intensity != intensity)
                            }
                            item {
                                NexScoreFocusButton(if (f.twoPlayerSafeOnly) "2P Safe ON" else "2P Safe", { controller.updateSipDeckFilter(f.copy(twoPlayerSafeOnly = !f.twoPlayerSafeOnly)) }, isTv = isTv, outlined = !f.twoPlayerSafeOnly)
                            }
                        }
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SipDeckCategory.entries) { cat ->
                                val active = cat in f.categories
                                NexScoreFocusButton(cat.name.replace('_', ' '), {
                                    val next = if (active && f.categories.size > 1) f.categories - cat else f.categories + cat
                                    controller.updateSipDeckFilter(f.copy(categories = next))
                                }, isTv = isTv, outlined = !active)
                            }
                            items(SipDeckTaskTag.entries) { tag ->
                                val disabled = tag in f.disabledTags
                                NexScoreFocusButton(if (disabled) "No ${tag.name}" else tag.name, {
                                    val next = if (disabled) f.disabledTags - tag else f.disabledTags + tag
                                    controller.updateSipDeckFilter(f.copy(disabledTags = next))
                                }, isTv = isTv, outlined = disabled)
                            }
                        }
                    }
                    item {
                        val card = state.sipDeck.currentCard
                        NexScoreFocusCard(onClick = { controller.drawSipCard() }, isTv = isTv, accentColor = NexScorePalette.Rose) {
                            if (card == null) {
                                Text(if (state.adultModeEnabled) "Tap to draw your first SipDeck card!" else "Enable 18+ mode above to unlock SipDeck cards.", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 16.sp)
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(card.emoji, fontSize = 28.sp)
                                    NexScoreBadge("${card.sips} SIPS", NexScorePalette.Amber)
                                    if (card.isHydration) NexScoreBadge("HYDRATION", NexScorePalette.Cyan)
                                    if (card.isVirus) NexScoreBadge("VIRUS", NexScorePalette.Rose)
                                }
                                Text(card.text(state.deckLanguage), color = NexScorePalette.TextPrimary, fontSize = if (isTv) 24.sp else 18.sp, fontWeight = FontWeight.Bold)
                                card.explanation(state.deckLanguage)?.let { Text(it, color = NexScorePalette.TextSecondary, fontSize = 13.sp) }
                            }
                        }
                    }
                    item { NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawSipCard() }, isTv = isTv, enabled = state.adultModeEnabled) }
                }
                "buzztap" -> {
                    item {
                        val card = state.buzzTap.currentCard
                        NexScoreFocusCard(onClick = { controller.drawBuzzTapCard() }, isTv = isTv, accentColor = NexScorePalette.Amber) {
                            Text(if (card == null) (if (state.adultModeEnabled) "Tap to draw BuzzTap!" else "Enable 18+ mode to play BuzzTap.") else "${card.emoji}  ${card.text(state.deckLanguage)}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    item { NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawBuzzTapCard() }, isTv = isTv, enabled = state.adultModeEnabled) }
                }
                "wayquest" -> {
                    item {
                        val card = state.wayQuest.currentCard
                        NexScoreFocusCard(onClick = { controller.drawWayQuestCard() }, isTv = isTv, accentColor = NexScorePalette.Cyan) {
                            Text(if (card == null) "Tap to draw a WayQuest prompt!" else "${card.emoji}  ${card.text(state.deckLanguage)}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawWayQuestCard() }, isTv = isTv)
                            NexScoreFocusButton(stringResource(R.string.nexscore_speak_card), {
                                val text = state.wayQuest.currentCard?.text(state.deckLanguage).orEmpty()
                                if (text.isNotBlank()) {
                                    tts.language = if (state.deckLanguage == DeckLanguage.DE) Locale.GERMAN else Locale.ENGLISH
                                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wayquest_card")
                                }
                            }, isTv = isTv, outlined = true)
                        }
                    }
                }
                "factquest" -> {
                    item {
                        val card = state.factQuest.currentCard
                        NexScoreFocusCard(onClick = { controller.drawFactQuestCard() }, isTv = isTv, accentColor = NexScorePalette.Emerald) {
                            if (card == null) {
                                Text("Tap to reveal a surprising FactQuest card!", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Text("${card.emoji}  ${card.text(state.deckLanguage)}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                                Text(card.explanation(state.deckLanguage), color = NexScorePalette.TextSecondary, fontSize = 14.sp)
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawFactQuestCard() }, isTv = isTv)
                            state.factQuest.currentCard?.sourceUrl?.takeIf { it.startsWith("http") }?.let { url ->
                                NexScoreFocusButton(stringResource(R.string.nexscore_open_source), {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                }, isTv = isTv, outlined = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Interactive launcher and AI-bot turn controller for all 7 digital tabletop simulators:
 * Wizard, Qwixx, Kniffel, Arschloch, Phase 10, Romme, and Schafkopf.
 */
@Composable
internal fun NexScoreDigitalScreen(
    gameId: String,
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    val summary = remember(gameId, state.digitalVersion) {
        when (gameId) {
            "wizard_digital" -> controller.wizardDigitalState?.let { "Round ${it.currentRound}/${it.totalRounds} · Phase ${it.phase.name} · Active: ${controller.playerName(it.currentPlayerId)} · Trump: ${it.trumpSuit?.name ?: "None"}" }
            "qwixx_digital" -> controller.qwixxDigitalState?.let { "Round ${it.roundNumber} · Phase ${it.phase.name} · White Sum: ${it.whiteSum} · Active: ${controller.playerName(it.activePlayerId)}" }
            "kniffel_digital" -> controller.kniffelDigitalState?.let { "Round ${it.roundNumber} · Rolls Left: ${it.rollsLeft} · Dice: ${it.dice.joinToString(", ")} · Active: ${controller.playerName(it.currentPlayerId)}" }
            "arschloch_digital" -> controller.arschlochDigitalState?.let { "Round ${it.roundNumber} · Phase ${it.phase.name} · Pile: ${it.currentPileCount}x${it.currentPileRank} · Active: ${controller.playerName(it.currentPlayerId)}" }
            "phase10_digital" -> controller.phase10DigitalState?.let { "Round ${it.roundNumber} · Phase ${it.phase.name} · Active: ${controller.playerName(it.currentPlayerId)} · Draw Pile: ${it.drawPile.size}" }
            "romme_digital" -> controller.rommeDigitalState?.let { "Round ${it.roundNumber} · Phase ${it.phase.name} · Active: ${controller.playerName(it.currentPlayerId)} · Draw Pile: ${it.drawPile.size}" }
            "schafkopf_digital" -> controller.schafkopfDigitalState?.let { "Round ${it.roundNumber} · Phase ${it.phase.name} · Contract: ${it.contract.name} · Active: ${controller.playerName(it.currentPlayerId)}" }
            else -> null
        } ?: "Ready to deal"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.replace('_', ' ').uppercase(),
            subtitle = "AI Bot Simulator · Difficulty ${state.botDifficulty.name}",
            isTv = isTv,
            onBack = onBack,
        )
        Column(
            modifier = Modifier.fillMaxSize().padding(if (isTv) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(BotDifficulty.entries) { diff ->
                    NexScoreFocusButton(diff.name, { controller.setBotDifficulty(diff) }, isTv = isTv, outlined = state.botDifficulty != diff)
                }
            }
            NexScoreFocusCard(onClick = { controller.playBotTurn(gameId) }, isTv = isTv, accentColor = NexScorePalette.Cyan) {
                Text("Live Table State", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
                Text(summary, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NexScoreFocusButton(stringResource(R.string.nexscore_bot_turn), { controller.playBotTurn(gameId) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                NexScoreFocusButton("New Deal / Reset", { controller.startDigitalGame(gameId) }, isTv = isTv, outlined = true)
            }
        }
    }
}
