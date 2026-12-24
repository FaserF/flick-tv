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
 * never purges `"jfrec:*"`, `"seerr:*"`, or `"video:*"` requesters.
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

internal data class HomeRowJumpTarget(
    val requesterKey: String?,
    val scrollState: LazyListState,
)

/**
 * Resolves the target row-start focus key and scroll state for TV Double-Back jump.
 * Supports `"jellyfin_recs"`, `"seerr_trending"`, `"video_subscriptions"`, and `"video_recommended"`.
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
): HomeRowJumpTarget = when (activeRowKey) {
    "smart_feed" -> HomeRowJumpTarget("feed:hero".takeIf { smartFeed.isNotEmpty() }, feedScroll)
    "your_apps" -> HomeRowJumpTarget(displayedApps.firstOrNull()?.let { "app:${it.packageName}" }, appsScroll)
    "continue_watching" -> HomeRowJumpTarget(continueItems.firstOrNull()?.let { "show:${it.id}" }, continueScroll)
    "jellyfin_recs" -> HomeRowJumpTarget(jellyfinRecs.firstOrNull()?.let { "jfrec:${it.id}" }, jellyfinRecsScroll)
    "seerr_trending" -> HomeRowJumpTarget(seerrTrending.firstOrNull()?.let { "seerr:${it.mediaType}:${it.id}" }, seerrHomeScroll)
    "video_subscriptions" -> HomeRowJumpTarget(
        videoSubscriptions.firstOrNull()?.let { "video:sub:${it.id}" } ?: "video:sub:row",
        videoSubsScroll,
    )
    "video_recommended" -> HomeRowJumpTarget(
        videoRecommended.firstOrNull()?.let { "video:rec:${it.id}" } ?: "video:rec:row",
        videoRecsScroll,
    )
    "channels" -> HomeRowJumpTarget(
        previewChannels.firstOrNull()?.let { ch -> ch.items.firstOrNull()?.let { "channel:${ch.id}:${it.id}" } },
        channelScroll,
    )
    else -> HomeRowJumpTarget(displayedApps.firstOrNull()?.let { "app:${it.packageName}" }, appsScroll)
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
