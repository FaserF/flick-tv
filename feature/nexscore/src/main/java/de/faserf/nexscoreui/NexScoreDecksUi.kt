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
import de.faserf.nexscore.decks.BuzzTapCategory
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DrinkIntensity
import de.faserf.nexscore.decks.FactQuestCategory
import de.faserf.nexscore.decks.SipDeckCategory
import de.faserf.nexscore.decks.SipDeckTaskTag
import de.faserf.nexscore.decks.WayQuestCategory
import java.util.Locale

/**
 * Full Party Decks UI supporting SipDeck, BuzzTap, WayQuest (TTS + winner tracking),
 * and FactQuest (category filter + clickable source links), with Undo, filters,
 * per-player sip counters, Done/Skip actions, and active virus list/cure for all 4 decks.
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
    val tts = remember(context, state.enableTts) {
        if (!state.enableTts) return@remember null
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) instance?.language = Locale.ENGLISH
        }
        instance
    }
    DisposableEffect(tts) { onDispose { runCatching { tts?.shutdown() } } }

    val canUndo = when (gameId) {
        "sipdeck" -> state.sipDeck.canUndo
        "buzztap" -> state.buzzTap.canUndo
        "wayquest" -> state.wayQuest.canUndo
        "factquest" -> state.factQuest.canUndo
        else -> false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.uppercase(),
            subtitle = "Party Deck · ${state.deckLanguage.name}",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_undo), { controller.undoDeck(gameId) }, isTv = isTv, outlined = true, enabled = canUndo)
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
                "sipdeck" -> item { SipDeckBody(controller, state, isTv, tts) }
                "buzztap" -> item { BuzzTapBody(controller, state, isTv, tts) }
                "wayquest" -> item { WayQuestBody(controller, state, isTv, tts) }
                "factquest" -> item { FactQuestBody(controller, state, isTv, context, tts) }
            }
        }
    }
}

@Composable
private fun SipDeckBody(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean, tts: TextToSpeech?) {
    val f = state.sipDeck.filter
    val card = state.sipDeck.currentCard
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DrinkIntensity.entries) { intensity ->
                NexScoreFocusButton(intensity.name, { controller.updateSipDeckFilter(f.copy(intensity = intensity)) }, isTv = isTv, outlined = f.intensity != intensity)
            }
            item { NexScoreFocusButton(if (f.twoPlayerSafeOnly) "2P Safe ON" else "2P Safe", { controller.updateSipDeckFilter(f.copy(twoPlayerSafeOnly = !f.twoPlayerSafeOnly)) }, isTv = isTv, outlined = !f.twoPlayerSafeOnly) }
        }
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
        NexScoreFocusCard(onClick = { if (state.adultModeEnabled) controller.drawSipCard() }, isTv = isTv, accentColor = NexScorePalette.Rose) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawSipCard() }, isTv = isTv, enabled = state.adultModeEnabled)
            if (card != null) {
                NexScoreFocusButton("Done (+sips)", { controller.completeSipCard(false); controller.drawSipCard() }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                NexScoreFocusButton("Skip", { controller.completeSipCard(true); controller.drawSipCard() }, isTv = isTv, outlined = true)
                if (state.enableTts && tts != null) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_speak_card), { speakCard(tts, card.text(state.deckLanguage), state.deckLanguage, "sipdeck_card") }, isTv = isTv, outlined = true)
                }
            }
        }
        if (state.sipDeck.activeViruses.isNotEmpty()) {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Rose) {
                Text("Active Viruses (${state.sipDeck.activeViruses.size})", color = NexScorePalette.Rose, fontWeight = FontWeight.Bold)
                state.sipDeck.activeViruses.forEach { v ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${v.emoji} ${v.text(state.deckLanguage).take(60)}", color = NexScorePalette.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        NexScoreFocusButton("Cure", { controller.cureVirus(v.id) }, outlined = true)
                    }
                }
            }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
            Text("Sip Counters", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
            state.players.filterNot { it.isDeleted }.forEach { p ->
                val count = state.sipDeck.playerSips[p.id] ?: 0
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.emoji ?: "🎮"} ${p.name}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NexScoreFocusButton("-", { controller.adjustSip(p.id, -1) }, outlined = true, enabled = count > 0)
                        Text("$count", color = NexScorePalette.Amber, fontWeight = FontWeight.ExtraBold)
                        NexScoreFocusButton("+", { controller.adjustSip(p.id, 1) })
                    }
                }
            }
        }
    }
}

@Composable
private fun BuzzTapBody(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean, tts: TextToSpeech?) {
    val bt = state.buzzTap
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DrinkIntensity.entries) { intensity ->
                NexScoreFocusButton(intensity.name, { controller.configureBuzzTap(bt.categories, intensity, bt.twoPlayerSafeOnly, state.adultModeEnabled) }, outlined = bt.intensity != intensity)
            }
            item { NexScoreFocusButton(if (bt.twoPlayerSafeOnly) "2P ON" else "2P Safe", { controller.configureBuzzTap(bt.categories, bt.intensity, !bt.twoPlayerSafeOnly, state.adultModeEnabled) }, outlined = !bt.twoPlayerSafeOnly) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(BuzzTapCategory.entries) { cat ->
                val active = cat in bt.categories
                NexScoreFocusButton(cat.name, {
                    val next = if (active && bt.categories.size > 1) bt.categories - cat else bt.categories + cat
                    controller.configureBuzzTap(next, bt.intensity, bt.twoPlayerSafeOnly, state.adultModeEnabled)
                }, outlined = !active)
            }
        }
        val card = bt.currentCard
        NexScoreFocusCard(onClick = { if (state.adultModeEnabled) controller.drawBuzzTapCard() }, isTv = isTv, accentColor = NexScorePalette.Amber) {
            Text(
                if (card == null) (if (state.adultModeEnabled) "Tap to draw BuzzTap!" else "Enable 18+ mode to play BuzzTap.")
                else "${card.emoji}  ${card.text(state.deckLanguage)}",
                color = NexScorePalette.TextPrimary,
                fontSize = if (isTv) 22.sp else 18.sp,
                fontWeight = FontWeight.Bold,
            )
            if (card != null) NexScoreBadge("${card.sips} SIPS · ${card.category.name}", NexScorePalette.Amber)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawBuzzTapCard() }, isTv = isTv, enabled = state.adultModeEnabled)
            if (card != null) {
                NexScoreFocusButton("Done", { controller.completeBuzzTapCard(false); controller.drawBuzzTapCard() }, containerColor = NexScorePalette.Emerald)
                NexScoreFocusButton("Skip", { controller.completeBuzzTapCard(true); controller.drawBuzzTapCard() }, outlined = true)
                if (state.enableTts && tts != null) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_speak_card), { speakCard(tts, card.text(state.deckLanguage), state.deckLanguage, "buzztap_card") }, isTv = isTv, outlined = true)
                }
            }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
            Text("BuzzTap Sip Counters", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
            state.players.filterNot { it.isDeleted }.forEach { p ->
                val count = bt.playerSips[p.id] ?: 0
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.emoji ?: "🎮"} ${p.name}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NexScoreFocusButton("-", { controller.adjustBuzzTapSip(p.id, -1) }, outlined = true, enabled = count > 0)
                        Text("$count", color = NexScorePalette.Amber, fontWeight = FontWeight.ExtraBold)
                        NexScoreFocusButton("+", { controller.adjustBuzzTapSip(p.id, 1) })
                    }
                }
            }
        }
    }
}

@Composable
private fun WayQuestBody(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean, tts: TextToSpeech?) {
    val wq = state.wayQuest
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(WayQuestCategory.entries) { cat ->
                val active = cat in wq.categories
                NexScoreFocusButton(cat.name.replace('_', ' '), {
                    val next = if (active && wq.categories.size > 1) wq.categories - cat else wq.categories + cat
                    controller.setWayQuestCategories(next)
                }, outlined = !active)
            }
        }
        val card = wq.currentCard
        NexScoreFocusCard(onClick = { controller.drawWayQuestCard() }, isTv = isTv, accentColor = NexScorePalette.Cyan) {
            Text(if (card == null) "Tap to draw a WayQuest prompt!" else "${card.emoji}  ${card.text(state.deckLanguage)}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawWayQuestCard() }, isTv = isTv)
            if (state.enableTts && tts != null) {
                NexScoreFocusButton(stringResource(R.string.nexscore_speak_card), {
                    speakCard(tts, card?.text(state.deckLanguage).orEmpty(), state.deckLanguage, "wayquest_card")
                }, isTv = isTv, outlined = true)
            }
        }
        if (card != null) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.players.filterNot { it.isDeleted }) { p ->
                    NexScoreFocusButton("+1 ${p.name} (${wq.scores[p.id] ?: 0})", { controller.recordWayQuestWinner(p.id) }, outlined = true)
                }
            }
        }
    }
}

@Composable
private fun FactQuestBody(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean, context: android.content.Context, tts: TextToSpeech?) {
    val fq = state.factQuest
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FactQuestCategory.entries) { cat ->
                val active = cat in fq.categories
                NexScoreFocusButton(cat.name.replace('_', ' '), {
                    val next = if (active && fq.categories.size > 1) fq.categories - cat else fq.categories + cat
                    controller.setFactQuestCategories(next)
                }, outlined = !active)
            }
        }
        val card = fq.currentCard
        NexScoreFocusCard(onClick = { controller.drawFactQuestCard() }, isTv = isTv, accentColor = NexScorePalette.Emerald) {
            if (card == null) {
                Text("Tap to reveal a surprising FactQuest card!", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
            } else {
                Text("${card.emoji}  ${card.text(state.deckLanguage)}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                Text(card.explanation(state.deckLanguage), color = NexScorePalette.TextSecondary, fontSize = 14.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NexScoreFocusButton(stringResource(R.string.nexscore_draw_card), { controller.drawFactQuestCard() }, isTv = isTv)
            if (state.enableTts && tts != null && card != null) {
                NexScoreFocusButton(stringResource(R.string.nexscore_speak_card), {
                    speakCard(tts, card.text(state.deckLanguage), state.deckLanguage, "factquest_card")
                }, isTv = isTv, outlined = true)
            }
            card?.sourceUrl?.takeIf { it.startsWith("http") }?.let { url ->
                NexScoreFocusButton(stringResource(R.string.nexscore_open_source), {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, isTv = isTv, outlined = true)
            }
        }
    }
}

private fun speakCard(tts: TextToSpeech, text: String, lang: DeckLanguage, utteranceId: String) {
    if (text.isBlank()) return
    tts.language = if (lang == DeckLanguage.DE) Locale.GERMAN else Locale.ENGLISH
    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
}
