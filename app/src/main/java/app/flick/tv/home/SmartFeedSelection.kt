package app.flick.tv.home

internal sealed interface SmartFeedClickResult {
    data class Expand(val cardId: String) : SmartFeedClickResult
    data class Open(val cardId: String) : SmartFeedClickResult
}

internal fun resolveSmartFeedClick(activeCardId: String?, clickedCardId: String): SmartFeedClickResult =
    if (activeCardId == clickedCardId) SmartFeedClickResult.Open(clickedCardId)
    else SmartFeedClickResult.Expand(clickedCardId)

internal fun resolveActiveSmartFeedIndex(cardIds: List<String>, activeCardId: String?): Int {
    if (cardIds.isEmpty()) return 0
    return cardIds.indexOfFirst { it == activeCardId }.takeIf { it >= 0 } ?: 0
}
