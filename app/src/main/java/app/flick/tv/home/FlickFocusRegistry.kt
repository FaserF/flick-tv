// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.FocusRequester
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.apps.PreviewChannel
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SmartFeedCard
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem

/**
 * Computes the complete set of active Home focus requester keys so recomposition
 * never purges `"jfrec:*"`, `"seerr:*"`, `"video:*"`, or `"tv_input:*"` requesters.
 */
internal fun computeValidHomeFocusKeys(
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    tvInputIds: List<String> = emptyList(),
): Set<String> = buildSet {
    displayedApps.forEach { add("app:${it.packageName}") }
    continueItems.forEach { add("show:${it.id}") }
    smartFeed.forEach { add("feed:${it.id}") }
    if (smartFeed.isNotEmpty()) add("feed:hero")
    previewChannels.forEach { ch ->
        ch.items.forEach { add("channel:${ch.id}:${it.id}") }
    }
    jellyfinRecs.forEach { add("jfrec:${it.id}") }
    seerrTrending.forEach { add("seerr:${it.mediaType}:${it.id}") }
    videoSubscriptions.forEach { add("video:sub:${it.id}") }
    videoRecommended.forEach { add("video:rec:${it.id}") }
    tvInputIds.forEach { add("tv_input:$it") }
    add("video:sub:row")
    add("video:rec:row")
    add("home-assistant")
    add("settings")
    add("wallpaper")
    add("all-apps")
}

internal fun retainValidHomeRequesters(
    requesters: MutableMap<String, FocusRequester>,
    validKeys: Set<String>,
) {
    requesters.keys.retainAll(validKeys)
}

internal fun resolveEffectiveOrderedRows(
    rowOrder: List<String>,
    hiddenRows: Set<String>,
    hasTvInputs: Boolean,
): List<String> {
    val base = rowOrder.filter { it !in hiddenRows }.distinct().ifEmpty { listOf("your_apps") }
    if (!hasTvInputs || "tv_inputs" in hiddenRows) return base
    if ("tv_inputs" in base) return base
    val appsIdx = base.indexOf("your_apps")
    return if (appsIdx >= 0) {
        base.toMutableList().apply { add(appsIdx + 1, "tv_inputs") }
    } else {
        base + "tv_inputs"
    }
}

/**
 * Computes the exact list of rendered row keys in [FlickHomeRows] order.
 * Inserts `"tv_inputs"` immediately after `"your_apps"` when connected inputs exist
 * and `"tv_inputs"` is neither explicitly ordered nor hidden.
 */
internal fun computeVisibleHomeRowKeys(
    orderedRows: List<String>,
    hiddenRows: Set<String>,
    child: Boolean,
    showContinue: Boolean,
    hasSmartFeed: Boolean,
    hasContinue: Boolean,
    hasJellyfinRecs: Boolean,
    hasSeerrTrending: Boolean,
    hasVideoSubs: Boolean,
    hasVideoRecs: Boolean,
    hasChannels: Boolean,
    hasTvInputs: Boolean,
): List<String> {
    val withInputs = resolveEffectiveOrderedRows(orderedRows, hiddenRows, hasTvInputs)
    return withInputs.filter { key ->
        when (key) {
            "smart_feed" -> !child && hasSmartFeed
            "your_apps" -> true
            "tv_inputs" -> !child && hasTvInputs
            "continue_watching" -> !child && showContinue && hasContinue
            "jellyfin_recs" -> !child && hasJellyfinRecs
            "seerr_trending" -> !child && hasSeerrTrending
            "video_subscriptions" -> !child && hasVideoSubs
            "video_recommended" -> !child && hasVideoRecs
            "channels" -> !child && showContinue && hasChannels
            else -> false
        }
    }
}

internal data class HomeRowJumpTarget(
    val requesterKey: String?,
    val scrollState: LazyListState,
)

internal data class UpwardRowFocusTarget(
    val rowKey: String,
    val focusKey: String,
)

internal fun resolveRowStartKey(
    rowKey: String,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    tvInputIds: List<String> = emptyList(),
): String? = when (rowKey) {
    "smart_feed" -> "feed:hero".takeIf { smartFeed.isNotEmpty() }
    "your_apps" -> displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
    "tv_inputs" -> tvInputIds.firstOrNull()?.let { "tv_input:$it" }
    "continue_watching" -> continueItems.firstOrNull()?.let { "show:${it.id}" }
    "jellyfin_recs" -> jellyfinRecs.firstOrNull()?.let { "jfrec:${it.id}" }
    "seerr_trending" -> seerrTrending.firstOrNull()?.let { "seerr:${it.mediaType}:${it.id}" }
    "video_subscriptions" -> videoSubscriptions.firstOrNull()?.let { "video:sub:${it.id}" } ?: "video:sub:row"
    "video_recommended" -> videoRecommended.firstOrNull()?.let { "video:rec:${it.id}" } ?: "video:rec:row"
    "channels" -> previewChannels.firstOrNull()?.let { ch -> ch.items.firstOrNull()?.let { "channel:${ch.id}:${it.id}" } }
    else -> displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
}

/**
 * Resolves the target row and item key when pressing D-Pad Up from [activeRowKey].
 * Returns `null` only when already at the topmost visible row (idx <= 0), signalling header focus.
 */
internal fun resolveUpwardRowFocusTarget(
    activeRowKey: String,
    visibleRowKeys: List<String>,
    lastFocusedKeyByRow: Map<String, String>,
    rowStartKey: (String) -> String?,
): UpwardRowFocusTarget? {
    val idx = visibleRowKeys.indexOf(activeRowKey)
    if (idx <= 0) return null
    val targetRow = visibleRowKeys[idx - 1]
    val focusKey = lastFocusedKeyByRow[targetRow] ?: rowStartKey(targetRow) ?: return null
    return UpwardRowFocusTarget(rowKey = targetRow, focusKey = focusKey)
}

/**
 * Resolves the target row and item key when pressing D-Pad Down from the top header bar.
 * Always targets row 0 (`visibleRowKeys.firstOrNull()`) to prevent jumping back to a lower row.
 */
internal fun resolveTopRowFocusTarget(
    visibleRowKeys: List<String>,
    lastFocusedKeyByRow: Map<String, String>,
    rowStartKey: (String) -> String?,
): UpwardRowFocusTarget? {
    val topRow = visibleRowKeys.firstOrNull() ?: return null
    val focusKey = lastFocusedKeyByRow[topRow] ?: rowStartKey(topRow) ?: return null
    return UpwardRowFocusTarget(rowKey = topRow, focusKey = focusKey)
}

internal fun rowLazyColumnIndex(
    targetRowKey: String,
    visibleRowKeys: List<String>,
    headerItemsCount: Int,
): Int {
    val idx = visibleRowKeys.indexOf(targetRowKey).coerceAtLeast(0)
    return headerItemsCount.coerceAtLeast(0) + idx
}

internal suspend fun scrollAndFocusRowTarget(
    target: UpwardRowFocusTarget,
    visibleRowKeys: List<String>,
    headerItemsCount: Int,
    homeListState: LazyListState,
    requesters: Map<String, FocusRequester>,
    rowStartKey: (String) -> String?,
) {
    runCatching { homeListState.animateScrollToItem(rowLazyColumnIndex(target.rowKey, visibleRowKeys, headerItemsCount)) }
    androidx.compose.runtime.withFrameNanos { }
    val ok = requesters[target.focusKey]?.let { runCatching { it.requestFocus() }.isSuccess } == true
    if (!ok) rowStartKey(target.rowKey)?.let { fb -> runCatching { requesters[fb]?.requestFocus() } }
}

/**
 * Resolves the target row-start focus key and scroll state for TV Double-Back jump.
 * Supports `"tv_inputs"`, `"jellyfin_recs"`, `"seerr_trending"`, `"video_subscriptions"`, and `"video_recommended"`.
 */
internal fun resolveHomeRowStartTarget(
    activeRowKey: String,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    feedScroll: LazyListState,
    appsScroll: LazyListState,
    continueScroll: LazyListState,
    jellyfinRecsScroll: LazyListState,
    seerrHomeScroll: LazyListState,
    videoSubsScroll: LazyListState,
    videoRecsScroll: LazyListState,
    channelScroll: LazyListState,
    tvInputIds: List<String> = emptyList(),
    tvInputsScroll: LazyListState = appsScroll,
): HomeRowJumpTarget {
    val key = resolveRowStartKey(
        activeRowKey, displayedApps, continueItems, smartFeed, previewChannels,
        jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
    )
    val scroll = when (activeRowKey) {
        "smart_feed" -> feedScroll
        "your_apps" -> appsScroll
        "tv_inputs" -> tvInputsScroll
        "continue_watching" -> continueScroll
        "jellyfin_recs" -> jellyfinRecsScroll
        "seerr_trending" -> seerrHomeScroll
        "video_subscriptions" -> videoSubsScroll
        "video_recommended" -> videoRecsScroll
        "channels" -> channelScroll
        else -> appsScroll
    }
    return HomeRowJumpTarget(key, scroll)
}

internal fun resolveInitialHomeFocusCandidates(
    returnFocus: String,
    visibleAppKeys: List<String>,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
): List<String> = buildList {
    if (returnFocus.isNotBlank() && returnFocus != "all-apps") add(returnFocus)
    addAll(displayedApps.map { "app:${it.packageName}" })
    addAll(visibleAppKeys.filter { it != "all-apps" })
    addAll(continueItems.take(5).map { "show:${it.id}" })
    if (smartFeed.isNotEmpty()) add("feed:hero")
    add("all-apps")
}.distinct()
