package app.flick.tv.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.ui.graphics.vector.ImageVector

/** Media sub-tabs grouped cleanly under the single "Media" top-bar hub when smart grouping is enabled. */
internal val MEDIA_GROUP_TABS: Set<LauncherTab> = setOf(
    LauncherTab.Movies,
    LauncherTab.Series,
    LauncherTab.Collections,
    LauncherTab.Seerr,
    LauncherTab.LiveTv,
)

/** Secondary tabs placed inside the compact "More" overflow menu when smart grouping is enabled. */
internal val OVERFLOW_GROUP_TABS: Set<LauncherTab> = setOf(
    LauncherTab.Agents,
    LauncherTab.Widgets,
)

internal enum class HeaderSlotKind {
    SINGLE,
    MEDIA_HUB,
    OVERFLOW,
}

internal data class HeaderSlot(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val kind: HeaderSlotKind,
    val primaryTab: LauncherTab,
    val subTabs: List<LauncherTab> = emptyList(),
    val isActive: Boolean = false,
)

/** Returns true when [tab] belongs to the grouped Media Hub. */
internal fun isMediaTab(tab: LauncherTab): Boolean = tab in MEDIA_GROUP_TABS

/**
 * Pure, testable header slot builder keeping the TV top bar crisp (max 5–6 slots)
 * so Notifications, Settings, and Clock + Weather are NEVER pushed off-screen.
 */
internal fun computeHeaderSlots(
    visibleTabs: List<LauncherTab>,
    selected: LauncherTab,
    groupingEnabled: Boolean = true,
    lastMediaTab: LauncherTab? = null,
    headerFocused: Boolean = true,
): List<HeaderSlot> {
    if (!groupingEnabled) {
        return visibleTabs.map { tab ->
            HeaderSlot(
                id = "tab_${tab.name}",
                label = tab.label,
                icon = tab.icon,
                kind = HeaderSlotKind.SINGLE,
                primaryTab = tab,
                isActive = tab == selected,
            )
        }
    }

    val mediaTabs = visibleTabs.filter { it in MEDIA_GROUP_TABS }
    val overflowTabs = visibleTabs.filter { it in OVERFLOW_GROUP_TABS }
    val primaryMediaTarget = when {
        selected in mediaTabs -> selected
        lastMediaTab != null && lastMediaTab in mediaTabs -> lastMediaTab
        else -> mediaTabs.firstOrNull()
    }

    val slots = mutableListOf<HeaderSlot>()
    var mediaAdded = false
    for (tab in visibleTabs) {
        when {
            tab in MEDIA_GROUP_TABS -> {
                if (!mediaAdded && primaryMediaTarget != null) {
                    slots.add(
                        HeaderSlot(
                            id = "hub_media",
                            label = "Media",
                            icon = Icons.Default.VideoLibrary,
                            kind = HeaderSlotKind.MEDIA_HUB,
                            primaryTab = primaryMediaTarget,
                            subTabs = mediaTabs,
                            isActive = selected in MEDIA_GROUP_TABS,
                        ),
                    )
                    mediaAdded = true
                }
            }
            tab in OVERFLOW_GROUP_TABS -> Unit
            tab == LauncherTab.Hermes && !headerFocused && selected != LauncherTab.Hermes -> Unit
            else -> {
                slots.add(
                    HeaderSlot(
                        id = "tab_${tab.name}",
                        label = tab.label,
                        icon = tab.icon,
                        kind = HeaderSlotKind.SINGLE,
                        primaryTab = tab,
                        isActive = tab == selected,
                    ),
                )
            }
        }
    }
    if (overflowTabs.isNotEmpty() && (headerFocused || selected in OVERFLOW_GROUP_TABS)) {
        slots.add(
            HeaderSlot(
                id = "hub_more",
                label = "More",
                icon = Icons.Default.GridView,
                kind = HeaderSlotKind.OVERFLOW,
                primaryTab = if (selected in overflowTabs) selected else overflowTabs.first(),
                subTabs = overflowTabs,
                isActive = selected in OVERFLOW_GROUP_TABS,
            ),
        )
    }
    return slots
}

/**
 * Pure cold-start skeleton visibility rule:
 * only show shimmering placeholders when loading AND no cached/live data is rendered yet.
 */
internal fun shouldShowColdStartSkeleton(isLoading: Boolean, hasItems: Boolean): Boolean =
    isLoading && !hasItems

/**
 * Bounded exponential backoff for network-dependent launcher loaders after TV reboot
 * (avoids hammering or reload-looping while Wi-Fi / LAN is still connecting).
 */
internal fun computeReconnectBackoffMs(
    attempt: Int,
    baseMs: Long = 2_000L,
    maxMs: Long = 60_000L,
): Long {
    val safeAttempt = attempt.coerceIn(0, 8)
    val factor = 1L shl safeAttempt
    return (baseMs * factor).coerceAtMost(maxMs)
}

internal enum class HomeButtonTarget {
    HERO_CAROUSEL,
    FIRST_APP,
}

/**
 * Default TV Home button behavior:
 * - 1× Home (or > [doublePressWindowMs] after last press) -> focus Hero Carousel (falls back to first app).
 * - 2× Home within [doublePressWindowMs] -> jump straight to the first app in "Your Apps".
 */
internal fun resolveHomeButtonTarget(
    nowMs: Long,
    lastHomePressMs: Long,
    canFocusHero: Boolean,
    doublePressWindowMs: Long = 650L,
): HomeButtonTarget {
    val isDoublePress = lastHomePressMs > 0L && (nowMs - lastHomePressMs) in 0L..doublePressWindowMs
    return if (!isDoublePress && canFocusHero) HomeButtonTarget.HERO_CAROUSEL else HomeButtonTarget.FIRST_APP
}

/** Maps a TV [LauncherTab] to its canonical [de.faserf.common.FeatureAvailabilityResolver] ID. */
internal fun featureIdForLauncherTab(tab: LauncherTab): String? = when (tab) {
    LauncherTab.ForYou -> null
    LauncherTab.Movies,
    LauncherTab.Series,
    LauncherTab.Collections,
    LauncherTab.LiveTv,
    -> "tab_media"
    LauncherTab.Seerr -> "streaming"
    LauncherTab.Music -> "music"
    LauncherTab.HomeAssistant -> "tab_home"
    LauncherTab.Hermes -> "tab_hermes"
    LauncherTab.Agents -> "tab_agents"
    LauncherTab.Widgets -> "tab_widgets"
}

internal fun pluginSlugForLauncherTab(tab: LauncherTab): String? = when (tab) {
    LauncherTab.ForYou, LauncherTab.Widgets -> null
    LauncherTab.Movies,
    LauncherTab.Series,
    LauncherTab.Collections,
    LauncherTab.LiveTv,
    -> "jellyfin"
    LauncherTab.Seerr -> "seerr"
    LauncherTab.Music -> "media-hub"
    LauncherTab.HomeAssistant -> "homeassistant"
    LauncherTab.Hermes -> "hermes-ai"
    LauncherTab.Agents -> "antigravity"
}

/** Filters tabs strictly by live availability and active Mini-OS plugin state. */
internal fun filterHeaderTabsByAvailability(
    tabs: List<LauncherTab>,
    cfg: de.faserf.common.FaserfRuntimeConfig,
    isPluginActive: (String) -> Boolean = de.faserf.common.minios.MiniOsProviderBridge::isPluginActive,
): List<LauncherTab> = tabs.filter { tab ->
    val slug = pluginSlugForLauncherTab(tab)
    if (slug != null && !isPluginActive(slug)) return@filter false
    if (!cfg.hideUnavailableFeatures) return@filter true
    val fid = featureIdForLauncherTab(tab) ?: return@filter true
    de.faserf.common.FeatureAvailabilityResolver.forFeature(cfg, fid).available
}

/** Returns localized requirement hints for currently unconfigured tabs (empty when hidden). */
internal fun unavailableTabHintsFor(
    cfg: de.faserf.common.FaserfRuntimeConfig,
    isGerman: Boolean,
): Map<LauncherTab, String> {
    if (cfg.hideUnavailableFeatures) return emptyMap()
    return buildMap {
        LauncherTab.entries.forEach { tab ->
            val fid = featureIdForLauncherTab(tab) ?: return@forEach
            val avail = de.faserf.common.FeatureAvailabilityResolver.forFeature(cfg, fid)
            if (!avail.available) put(tab, avail.localizedHint(isGerman))
        }
    }
}

/** Hide empty optional filter chips (Not on Home / Virtual) so users never see redundant/empty pills. */
internal fun shouldShowAllAppsChip(filter: AllAppsFilter, count: Int): Boolean =
    filter == AllAppsFilter.All || filter == AllAppsFilter.Pinned || count > 0
