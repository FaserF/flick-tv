// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import app.flick.tv.home.SmartWidgetContext
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.rankSmartWidgets
import app.flick.tv.phone.PhoneDockItem
import app.flick.tv.phone.PhoneGridItem
import app.flick.tv.phone.PhoneWorkspaceCodec
import app.flick.tv.phone.PhoneWorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceV5AndBackupTest {
    @Test
    fun roundTripsV5SmartWidgetAndOsWidgetTiles() {
        val state = PhoneWorkspaceState(
            pageCount = 3,
            defaultHomePage = 0,
            gridCols = 5,
            gridRows = 5,
            items = listOf(
                PhoneGridItem.SmartWidgetTile(
                    id = "sw_glance",
                    widgetId = "AT_A_GLANCE",
                    titleOverride = "Today",
                    configJson = "{\"showWeather\":true}",
                    page = 0,
                    cellX = 0,
                    cellY = 0,
                    spanX = 5,
                    spanY = 1,
                ),
                PhoneGridItem.SmartWidgetTile(
                    id = "sw_hermes",
                    widgetId = "HERMES_AI",
                    page = 1,
                    cellX = 3,
                    cellY = 3,
                    spanX = 2,
                    spanY = 1,
                ),
                PhoneGridItem.WidgetTile(
                    id = "os_clock",
                    appWidgetId = -1,
                    provider = "com.google.android.deskclock/com.android.alarmclock.DigitalAppWidgetProvider",
                    page = 2,
                    cellX = 0,
                    cellY = 0,
                    spanX = 4,
                    spanY = 1,
                ),
            ),
            dock = listOf(PhoneDockItem.App("com.google.android.dialer")),
        )
        val encoded = PhoneWorkspaceCodec.encode(state)
        assertTrue(encoded.contains("\"version\":5"))
        val decoded = PhoneWorkspaceCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.pageCount)
        assertEquals(3, decoded.items.size)
        val glance = decoded.items.first() as PhoneGridItem.SmartWidgetTile
        assertEquals("AT_A_GLANCE", glance.widgetId)
        assertEquals("Today", glance.titleOverride)
        val osWidget = decoded.items.last() as PhoneGridItem.WidgetTile
        assertEquals(-1, osWidget.appWidgetId)
        assertTrue(osWidget.provider.contains("deskclock"))
    }

    @Test
    fun decodesLegacyV4WorkspaceWithoutSmartWidgets() {
        val rawV4 = """{"version":4,"pageCount":1,"gridCols":4,"gridRows":5,"items":[{"id":"a1","type":"app","pkg":"com.example.app","page":0,"x":0,"y":0}],"dock":[{"type":"app","pkg":"com.example.dialer"}]}"""
        val decoded = PhoneWorkspaceCodec.decode(rawV4)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.items.size)
        assertTrue(decoded.items.first() is PhoneGridItem.AppTile)
    }

    @Test
    fun ranksNewSmartWidgetIds() {
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 20, hasActiveAlert = true, isMediaPlaying = true))
        assertEquals(SmartWidgetId.AT_A_GLANCE, ranked.first())
        assertTrue(SmartWidgetId.HERMES_AI in ranked)
        assertTrue(SmartWidgetId.JELLYFIN_PICKS in ranked)
        assertTrue(SmartWidgetId.LIVE_UPDATES in ranked)
        assertTrue(SmartWidgetId.FLEET_STATUS in ranked)
    }

    @Test
    fun normalizesSmartSpaceKeyForDiscoverStore() {
        val camel = org.json.JSONObject()
            .put("discover", org.json.JSONObject().put("preset", "ALL_IN"))
            .put("smartSpace", org.json.JSONObject().put("surface_style", "LIQUID_GLASS_PILL"))
        val patched = UnifiedLauncherConfigSections.buildDiscoverSmartSpacePatch(camel)
        assertNotNull(patched)
        assertEquals("LIQUID_GLASS_PILL", patched!!.getJSONObject("smart_space").getString("surface_style"))
        assertEquals("ALL_IN", patched.getJSONObject("discover").getString("preset"))

        val snake = org.json.JSONObject()
            .put("smart_space", org.json.JSONObject().put("alignment", "CENTER"))
        val patchedSnake = UnifiedLauncherConfigSections.buildDiscoverSmartSpacePatch(snake)
        assertNotNull(patchedSnake)
        assertEquals("CENTER", patchedSnake!!.getJSONObject("smart_space").getString("alignment"))
    }
}
