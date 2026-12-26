package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HaEntityFilterTest {
    private data class FakeEnt(val id: String, val state: String)

    @Test
    fun hidesNoisyRouterAdaptiveLightingAndUnavailableByDefault() {
        val items = listOf(
            FakeEnt("switch.2_4_ghz_physical_radio", "on"),
            FakeEnt("switch.adaptive_lighting_wohnzimmer", "on"),
            FakeEnt("light.stehlampe_oben", "unavailable"),
            FakeEnt("light.fernseher_leds", "on"),
            FakeEnt("light.led_stehlampe", "on"),
            FakeEnt("cover.wohnzimmer_links", "closed"),
        )
        val curated = HaEntityFilter.curate(
            items = items,
            entityIdOf = { it.id },
            stateOf = { it.state },
            syncedCsv = "",
            pinnedCsv = "cover.wohnzimmer_links",
            hiddenCsv = "light.led_stehlampe",
            showHidden = false,
        )
        assertEquals(listOf("cover.wohnzimmer_links", "light.fernseher_leds"), curated.map { it.id })
    }

    @Test
    fun showHiddenAndOnlyHiddenWorkCorrectly() {
        val items = listOf(
            FakeEnt("light.fernseher_leds", "on"),
            FakeEnt("light.led_stehlampe", "on"),
        )
        val hiddenOnly = HaEntityFilter.curate(
            items = items,
            entityIdOf = { it.id },
            stateOf = { it.state },
            syncedCsv = "",
            pinnedCsv = "",
            hiddenCsv = "light.led_stehlampe",
            showHidden = true,
            onlyHidden = true,
        )
        assertEquals(listOf("light.led_stehlampe"), hiddenOnly.map { it.id })
    }

    @Test
    fun toggleCsvEntryAddsAndRemovesCaseInsensitively() {
        val added = HaEntityFilter.toggleCsvEntry("light.a", "light.b")
        assertTrue(added.contains("light.a") && added.contains("light.b"))
        val removed = HaEntityFilter.toggleCsvEntry(added, "LIGHT.A")
        assertFalse(removed.contains("light.a"))
        assertTrue(removed.contains("light.b"))
    }

    @Test
    fun filtersGlobPatternsAndHaUserHiddenFlags() {
        data class RichEnt(val id: String, val state: String, val haHidden: Boolean = false)
        val items = listOf(
            RichEnt("light.keep", "on"),
            RichEnt("light.user_hidden", "on", haHidden = true),
            RichEnt("switch.node_route_0", "on"),
            RichEnt("switch.mcp_server_enabled", "on"),
        )
        val curated = HaEntityFilter.curate(
            items = items,
            entityIdOf = { it.id },
            stateOf = { it.state },
            syncedCsv = "",
            pinnedCsv = "",
            hiddenCsv = "",
            showHidden = false,
            excludedPatternsCsv = "switch.*_route_*,*.mcp_*",
            isHaHiddenOf = { it.haHidden },
        )
        assertEquals(listOf("light.keep"), curated.map { it.id })

        val hiddenOnly = HaEntityFilter.curate(
            items = items,
            entityIdOf = { it.id },
            stateOf = { it.state },
            syncedCsv = "",
            pinnedCsv = "",
            hiddenCsv = "",
            showHidden = true,
            onlyHidden = true,
            excludedPatternsCsv = "switch.*_route_*,*.mcp_*",
            isHaHiddenOf = { it.haHidden },
        )
        assertEquals(
            setOf("light.user_hidden", "switch.node_route_0", "switch.mcp_server_enabled"),
            hiddenOnly.map { it.id }.toSet(),
        )
    }
}
