package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderNavigationModelTest {
    private val allTabs = LauncherTab.entries.toList()

    @Test
    fun `smart grouping compresses all 11 tabs into 6 focused slots and 5 resting slots keeping More visible`() {
        val focusedSlots = computeHeaderSlots(allTabs, selected = LauncherTab.ForYou, groupingEnabled = true, headerFocused = true)
        assertEquals(6, focusedSlots.size)
        assertEquals(
            listOf("Start", "Media", "Music", "Home", "Hermes", "More"),
            focusedSlots.map { it.label },
        )
        val restingSlots = computeHeaderSlots(allTabs, selected = LauncherTab.ForYou, groupingEnabled = true, headerFocused = false)
        assertEquals(
            listOf("Start", "Media", "Music", "Home", "More"),
            restingSlots.map { it.label },
        )
        val hermesSelectedResting = computeHeaderSlots(allTabs, selected = LauncherTab.Hermes, groupingEnabled = true, headerFocused = false)
        assertTrue(hermesSelectedResting.any { it.primaryTab == LauncherTab.Hermes })

        val media = focusedSlots.first { it.kind == HeaderSlotKind.MEDIA_HUB }
        assertEquals(
            listOf(LauncherTab.Movies, LauncherTab.Series, LauncherTab.Collections, LauncherTab.Seerr, LauncherTab.LiveTv),
            media.subTabs,
        )
        val more = focusedSlots.first { it.kind == HeaderSlotKind.OVERFLOW }
        assertEquals(listOf(LauncherTab.Agents, LauncherTab.Widgets), more.subTabs)
    }

    @Test
    fun `media hub remembers last selected media tab and marks itself active`() {
        val slots = computeHeaderSlots(
            visibleTabs = allTabs,
            selected = LauncherTab.Seerr,
            groupingEnabled = true,
            lastMediaTab = LauncherTab.Series,
        )
        val media = slots.first { it.kind == HeaderSlotKind.MEDIA_HUB }
        assertTrue(media.isActive)
        assertEquals(LauncherTab.Seerr, media.primaryTab)

        val homeSelected = computeHeaderSlots(
            visibleTabs = allTabs,
            selected = LauncherTab.HomeAssistant,
            groupingEnabled = true,
            lastMediaTab = LauncherTab.Series,
        )
        val mediaAfter = homeSelected.first { it.kind == HeaderSlotKind.MEDIA_HUB }
        assertFalse(mediaAfter.isActive)
        assertEquals(LauncherTab.Series, mediaAfter.primaryTab)
    }

    @Test
    fun `grouping respects disabled modular tabs and omits empty hubs`() {
        val subset = listOf(LauncherTab.ForYou, LauncherTab.Music, LauncherTab.HomeAssistant)
        val slots = computeHeaderSlots(subset, selected = LauncherTab.Music, groupingEnabled = true)
        assertEquals(listOf("Start", "Music", "Home"), slots.map { it.label })
        assertTrue(slots.none { it.kind == HeaderSlotKind.MEDIA_HUB })
        assertTrue(slots.none { it.kind == HeaderSlotKind.OVERFLOW })
    }

    @Test
    fun `cold start skeleton hides immediately when cached or live items exist`() {
        assertTrue(shouldShowColdStartSkeleton(isLoading = true, hasItems = false))
        assertFalse(shouldShowColdStartSkeleton(isLoading = true, hasItems = true))
        assertFalse(shouldShowColdStartSkeleton(isLoading = false, hasItems = false))
    }

    @Test
    fun `reconnect backoff doubles smoothly and caps at maxMs`() {
        assertEquals(2_000L, computeReconnectBackoffMs(0))
        assertEquals(4_000L, computeReconnectBackoffMs(1))
        assertEquals(8_000L, computeReconnectBackoffMs(2))
        assertEquals(60_000L, computeReconnectBackoffMs(10))
        assertEquals(2_000L, computeReconnectBackoffMs(-3))
    }

    @Test
    fun `home button focuses hero on single press and first app on double press`() {
        assertEquals(
            HomeButtonTarget.HERO_CAROUSEL,
            resolveHomeButtonTarget(nowMs = 1_000L, lastHomePressMs = 0L, canFocusHero = true),
        )
        assertEquals(
            HomeButtonTarget.FIRST_APP,
            resolveHomeButtonTarget(nowMs = 1_400L, lastHomePressMs = 1_000L, canFocusHero = true),
        )
        assertEquals(
            HomeButtonTarget.HERO_CAROUSEL,
            resolveHomeButtonTarget(nowMs = 2_200L, lastHomePressMs = 1_000L, canFocusHero = true),
        )
        assertEquals(
            HomeButtonTarget.FIRST_APP,
            resolveHomeButtonTarget(nowMs = 3_000L, lastHomePressMs = 0L, canFocusHero = false),
        )
    }

    @Test
    fun `all apps chip hides empty Not on Home and Virtual categories`() {
        assertEquals("Not on Home", AllAppsFilter.Other.label)
        assertTrue(shouldShowAllAppsChip(AllAppsFilter.All, 0))
        assertTrue(shouldShowAllAppsChip(AllAppsFilter.Pinned, 0))
        assertFalse(shouldShowAllAppsChip(AllAppsFilter.Other, 0))
        assertTrue(shouldShowAllAppsChip(AllAppsFilter.Other, 4))
        assertFalse(shouldShowAllAppsChip(AllAppsFilter.Virtual, 0))
        assertTrue(shouldShowAllAppsChip(AllAppsFilter.Virtual, 2))
    }

    @Test
    fun `availability filtering hides unconfigured tabs only when hideUnavailableFeatures is enabled`() {
        val unconfiguredKeep = de.faserf.common.FaserfRuntimeConfig(hideUnavailableFeatures = false)
        assertEquals(allTabs, filterHeaderTabsByAvailability(allTabs, unconfiguredKeep))
        val hints = unavailableTabHintsFor(unconfiguredKeep, isGerman = false)
        assertTrue(hints.containsKey(LauncherTab.HomeAssistant))
        assertTrue(hints.containsKey(LauncherTab.Hermes))
        assertFalse(hints.containsKey(LauncherTab.ForYou))
        assertFalse(hints.containsKey(LauncherTab.Widgets))

        val unconfiguredHide = de.faserf.common.FaserfRuntimeConfig(hideUnavailableFeatures = true)
        val filtered = filterHeaderTabsByAvailability(allTabs, unconfiguredHide)
        assertTrue(LauncherTab.ForYou in filtered)
        assertTrue(LauncherTab.Widgets in filtered)
        assertFalse(LauncherTab.HomeAssistant in filtered)
        assertFalse(LauncherTab.Hermes in filtered)
        assertTrue(unavailableTabHintsFor(unconfiguredHide, isGerman = false).isEmpty())

        val configuredHa = de.faserf.common.FaserfRuntimeConfig(
            hideUnavailableFeatures = true,
            haUrl = "https://ha.example.invalid",
        )
        assertTrue(LauncherTab.HomeAssistant in filterHeaderTabsByAvailability(allTabs, configuredHa))
    }
}
