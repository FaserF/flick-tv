// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import de.faserf.ecosystem.ha.HaLiveEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSmartHomeSearchProviderTest {
    @Test
    fun excludesAutomationsScenesAndScripts() {
        val sample = listOf(
            HaLiveEntity("light.tv_leds", "light", "Fernseher LEDs", "on", "80%"),
            HaLiveEntity("switch.pc", "switch", "PC Steckdose", "off", "OFF"),
            HaLiveEntity("climate.wz", "climate", "Wohnzimmer Heizung", "heat", "21°C"),
            HaLiveEntity("automation.night", "automation", "Nacht Modus", "on", "ON"),
            HaLiveEntity("scene.movie", "scene", "Kino Szene", "scening", "SCENING"),
            HaLiveEntity("script.bedtime", "script", "Schlafenszeit", "off", "OFF"),
        )
        val filtered = PhoneSmartHomeSearchProvider.filterInteractiveDevices(sample)
        assertEquals(3, filtered.size)
        assertFalse(filtered.any { it.domain == "automation" || it.domain == "scene" || it.domain == "script" })
        assertTrue(filtered.any { it.entityId == "light.tv_leds" })
    }

    @Test
    fun scoresMatchingDeviceByNameAreaAndSynonym() {
        val led = HaLiveEntity("light.tv_leds", "light", "Fernseher LEDs", "off", "OFF", areaName = "Wohnzimmer")
        val nameScore = PhoneSmartHomeSearchProvider.scoreDevice(led, "leds", explicit = false)!!
        val areaScore = PhoneSmartHomeSearchProvider.scoreDevice(led, "wohnzimmer", explicit = false)!!
        val synScore = PhoneSmartHomeSearchProvider.scoreDevice(led, "lampe", explicit = false)!!
        assertTrue(nameScore > areaScore)
        assertTrue(areaScore > synScore)
    }

    @Test
    fun excludesHiddenDisabledRestoredAndPatterns() {
        val sample = listOf(
            HaLiveEntity("light.visible", "light", "Visible", "on", "ON"),
            HaLiveEntity("light.hidden", "light", "Hidden", "on", "ON", hiddenBy = "user"),
            HaLiveEntity("switch.disabled", "switch", "Disabled", "on", "ON", disabledBy = "user"),
            HaLiveEntity("switch.orphan", "switch", "Orphan", "on", "ON", restored = true),
            HaLiveEntity("switch.node_route_0", "switch", "Route", "on", "ON"),
        )
        val filtered = PhoneSmartHomeSearchProvider.filterInteractiveDevices(
            sample,
            excludedPatterns = setOf("switch.*_route_*"),
            showHidden = false,
        )
        assertEquals(listOf("light.visible"), filtered.map { it.entityId })
    }
}
