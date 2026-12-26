// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.decks.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Manages all 4 NexScore party deck engines (SipDeck viruses/sips, BuzzTap, WayQuest winner/TTS, FactQuest). */
internal class DesktopNexScoreDeckManager(
    seed: Long,
    private val _state: MutableStateFlow<DesktopNexScoreState>,
    private val activePlayerIds: () -> List<String>,
    private val playerName: (String) -> String,
) {
    private val sipDeck by lazy { SipDeckEngine(seed = seed) }
    private val buzzTap by lazy { BuzzTapEngine(seed = seed) }
    private val wayQuest by lazy { WayQuestEngine(seed = seed) }
    private val factQuest by lazy { FactQuestEngine(seed = seed) }

    fun selectDeck(type: DeckType) {
        _state.update {
            it.copy(
                activeDeckType = type, deckCardTitle = "", deckCardSubtitle = "", deckCardEmoji = "",
                deckCardSips = 0, deckCardIsHydration = false, deckCardIsVirus = false,
                deckCardExplanation = "", deckCardSourceUrl = "",
            )
        }
        syncDeckState()
    }

    fun setDeckLanguage(lang: DeckLanguage) {
        _state.update { it.copy(deckLanguage = lang) }
        syncDeckState()
    }

    fun setAdultModeEnabled(enabled: Boolean) {
        _state.update { it.copy(adultModeEnabled = enabled, sipDeckFilter = it.sipDeckFilter.copy(adultModeEnabled = enabled)) }
        syncDeckConfigs()
    }

    fun updateSipDeckFilter(filter: SipDeckFilter) {
        sipDeck.updateFilter(filter)
        _state.update { it.copy(sipDeckFilter = filter, adultModeEnabled = filter.adultModeEnabled) }
        syncDeckState()
    }

    fun configureBuzzTap(categories: Set<BuzzTapCategory>, intensity: DrinkIntensity, twoPlayerOnly: Boolean) {
        buzzTap.configure(
            categories = categories,
            intensity = intensity,
            twoPlayerSafeOnly = twoPlayerOnly,
            adultModeEnabled = _state.value.adultModeEnabled,
        )
        _state.update { it.copy(buzzTapCategories = categories, buzzTapIntensity = intensity, buzzTapTwoPlayerOnly = twoPlayerOnly) }
    }

    fun setWayQuestCategories(cats: Set<WayQuestCategory>) {
        wayQuest.setCategories(cats)
        _state.update { it.copy(wayQuestCategories = cats) }
    }

    fun setFactQuestCategories(cats: Set<FactQuestCategory>) {
        factQuest.setCategories(cats)
        _state.update { it.copy(factQuestCategories = cats) }
    }

    fun cureVirus(cardId: String) {
        sipDeck.cureVirus(cardId)
        syncDeckState()
    }

    fun adjustDeckSips(playerId: String, delta: Int) {
        if (delta >= 0) sipDeck.incrementSips(playerId, delta) else sipDeck.decrementSips(playerId, -delta)
        syncDeckState()
    }

    fun recordWayQuestWinner(playerId: String, points: Int = 1) {
        wayQuest.recordWinner(playerId, points)
        syncDeckState()
    }

    fun speakCurrentCard(): Boolean {
        val s = _state.value
        val ok = DesktopNexScoreTts.speak(s.deckCardSubtitle, s.deckLanguage.name.lowercase(), s.ttsEnabled && s.hubOptions.enableTts)
        if (!ok) DesktopLog.d(TAG) { "TTS skipped or unavailable for current card" }
        return ok
    }

    fun drawDeckCard(): Boolean {
        val lang = _state.value.deckLanguage
        val dp = activePlayerIds().map { DeckPlayer(it, playerName(it)) }
        return when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> sipDeck.drawNext(dp)?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, c.isHydration, c.isVirus, c.explanation(lang).orEmpty(), "", sipDeck.state.playedCards.size, sipDeck.state.playerSips, sipDeck.state.canUndo, sipDeck.state.activeViruses)
                true
            } ?: false
            DeckType.BUZZTAP -> buzzTap.drawNext(dp)?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, false, false, c.explanation(lang).orEmpty(), "", buzzTap.state.playedCards.size, buzzTap.state.playerSips, buzzTap.state.canUndo)
                true
            } ?: false
            DeckType.WAYQUEST -> wayQuest.drawNext(dp)?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, "", "", wayQuest.state.playedCards.size, wayQuest.state.scores, wayQuest.state.canUndo)
                true
            } ?: false
            DeckType.FACTQUEST -> factQuest.drawNext()?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, c.explanation(lang), c.sourceUrl, factQuest.state.playedCards.size, emptyMap(), factQuest.state.canUndo)
                true
            } ?: false
        }
    }

    fun completeDeckCard(skipped: Boolean) {
        when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> { sipDeck.completeCard(skipped); syncDeckState() }
            DeckType.BUZZTAP -> { buzzTap.completeCard(skipped); syncDeckState() }
            else -> Unit
        }
    }

    fun undoDeck(): Boolean = when (_state.value.activeDeckType) {
        DeckType.SIPDECK -> sipDeck.undo()
        DeckType.BUZZTAP -> buzzTap.undo()
        DeckType.WAYQUEST -> wayQuest.undo()
        DeckType.FACTQUEST -> factQuest.undo()
    }.also { if (it) syncDeckState() }

    fun syncDeckConfigs() {
        val s = _state.value
        sipDeck.updateFilter(s.sipDeckFilter.copy(adultModeEnabled = s.adultModeEnabled))
        buzzTap.configure(
            categories = s.buzzTapCategories,
            intensity = s.buzzTapIntensity,
            twoPlayerSafeOnly = s.buzzTapTwoPlayerOnly,
            adultModeEnabled = s.adultModeEnabled,
        )
        syncDeckState()
    }

    private fun syncDeckState() {
        val lang = _state.value.deckLanguage
        when (_state.value.activeDeckType) {
            DeckType.SIPDECK -> sipDeck.state.currentCard?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, c.isHydration, c.isVirus, c.explanation(lang).orEmpty(), "", sipDeck.state.playedCards.size, sipDeck.state.playerSips, sipDeck.state.canUndo, sipDeck.state.activeViruses)
            } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = sipDeck.state.playedCards.size, deckSips = sipDeck.state.playerSips, activeViruses = sipDeck.state.activeViruses, deckCanUndo = sipDeck.state.canUndo) }
            DeckType.BUZZTAP -> buzzTap.state.currentCard?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), c.sips, false, false, c.explanation(lang).orEmpty(), "", buzzTap.state.playedCards.size, buzzTap.state.playerSips, buzzTap.state.canUndo)
            } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = buzzTap.state.playedCards.size, deckSips = buzzTap.state.playerSips, deckCanUndo = buzzTap.state.canUndo) }
            DeckType.WAYQUEST -> wayQuest.state.currentCard?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, "", "", wayQuest.state.playedCards.size, wayQuest.state.scores, wayQuest.state.canUndo)
            } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = wayQuest.state.playedCards.size, deckSips = wayQuest.state.scores, deckCanUndo = wayQuest.state.canUndo) }
            DeckType.FACTQUEST -> factQuest.state.currentCard?.let { c ->
                updateDeckCard(c.emoji, c.category.name, c.text(lang), 0, false, false, c.explanation(lang), c.sourceUrl, factQuest.state.playedCards.size, emptyMap(), factQuest.state.canUndo)
            } ?: _state.update { it.copy(deckCardTitle = "", deckCardSubtitle = "", deckCardCount = factQuest.state.playedCards.size, deckSips = emptyMap(), deckCanUndo = factQuest.state.canUndo) }
        }
    }

    private fun updateDeckCard(
        emoji: String, cat: String, subtitle: String, sips: Int, hydration: Boolean, virus: Boolean,
        explanation: String, sourceUrl: String, count: Int, sipsMap: Map<String, Int>, canUndo: Boolean,
        viruses: List<SipDeckCard> = _state.value.activeViruses,
    ) = _state.update {
        it.copy(
            deckCardEmoji = emoji, deckCardTitle = "$emoji $cat", deckCardSubtitle = subtitle,
            deckCardSips = sips, deckCardIsHydration = hydration, deckCardIsVirus = virus,
            deckCardExplanation = explanation, deckCardSourceUrl = sourceUrl, deckCardCount = count,
            deckSips = sipsMap, activeViruses = viruses, deckCanUndo = canUndo,
        )
    }

    companion object {
        private const val TAG = "DesktopNexScoreDecks"
    }
}
