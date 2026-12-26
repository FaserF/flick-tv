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

/**
 * Keeps the Smart Feed item ordering anchored while the user is actively navigating the row.
 * Updated card payloads refresh in-place, newly arrived cards append to the end, and removed
 * cards wait until [freezeOrder] becomes false so focus never jumps mid-interaction.
 */
internal fun <T> stabilizeSmartFeedOrder(
    currentDisplayedIds: List<String>,
    incoming: List<T>,
    freezeOrder: Boolean,
    idOf: (T) -> String,
): List<T> {
    if (!freezeOrder || currentDisplayedIds.isEmpty() || incoming.isEmpty()) return incoming
    val incomingById = incoming.associateBy(idOf)
    val anchored = buildList {
        val seen = HashSet<String>(incoming.size)
        for (id in currentDisplayedIds) {
            val match = incomingById[id] ?: continue
            if (seen.add(id)) add(match)
        }
        for (item in incoming) {
            if (seen.add(idOf(item))) add(item)
        }
    }
    return anchored
}
