package app.flick.tv.home

internal sealed interface SmartFeedClickResult {
    data class Expand(val cardId: String) : SmartFeedClickResult
    data class Open(val cardId: String) : SmartFeedClickResult
}

internal fun resolveSmartFeedClick(activeCardId: String?, clickedCardId: String): SmartFeedClickResult =
    if (activeCardId == clickedCardId) SmartFeedClickResult.Open(clickedCardId)
    else SmartFeedClickResult.Expand(clickedCardId)

/** Auto-expand helper: focusing any Smart Feed card immediately makes it the active expanded card. */
internal fun resolveSmartFeedFocus(currentActiveId: String?, focusedCardId: String): String =
    focusedCardId.ifBlank { currentActiveId.orEmpty() }

/** Start boundary blocks Left only on the very first card when no inline left gutter exists. */
internal fun resolveSmartFeedStartBoundary(index: Int, hasInlineGutter: Boolean): Boolean =
    index == 0 && !hasInlineGutter

/** End boundary blocks Right only on the very last card when it has no trailing quick-action chips. */
internal fun resolveSmartFeedEndBoundary(index: Int, lastIndex: Int, hasQuickActions: Boolean): Boolean =
    index == lastIndex && !hasQuickActions

internal fun resolveActiveSmartFeedIndex(cardIds: List<String>, activeCardId: String?): Int {
    if (cardIds.isEmpty()) return 0
    return cardIds.indexOfFirst { it == activeCardId }.takeIf { it >= 0 } ?: 0
}
