// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.phone.smartspace.SmartSpaceChipAction
import app.flick.tv.phone.smartspace.SmartSpacePersonalizationStore
import app.flick.tv.phone.smartspace.SmartSpaceSignalsBridge
import de.faserf.hamqtt.PhoneNotificationBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSpaceEnhancementsTest {
    @Test
    fun summarizeUnread_aggregatesCountsAndReturnsTopTwoApps() {
        val badges = listOf(
            PhoneNotificationBadge(packageName = "com.whatsapp", count = 2, title = "Alex", text = "Hey", key = "k1", contentIntent = null),
            PhoneNotificationBadge(packageName = "org.telegram.messenger", count = 1, title = "Dev", text = "Build ok", key = "k2", contentIntent = null),
            PhoneNotificationBadge(packageName = "com.reddit.frontpage", count = 4, title = "r/android", text = "Post", key = "k3", contentIntent = null),
            PhoneNotificationBadge(packageName = "", count = 5, title = "Ignored", text = "", key = "k4", contentIntent = null),
        )
        val summary = SmartSpaceSignalsBridge.summarizeUnread(badges) { pkg ->
            when (pkg) {
                "com.whatsapp" -> "WhatsApp"
                "org.telegram.messenger" -> "Telegram"
                "com.reddit.frontpage" -> "Reddit"
                else -> pkg
            }
        }
        assertEquals(7, summary.totalCount)
        assertEquals(listOf("Reddit", "WhatsApp"), summary.topApps)
    }

    @Test
    fun buildInlineChips_includesAirplaneLowBatteryUnreadAndLightsWithCap() {
        val input = AtAGlanceInput(
            dateLabel = "Fri, 25.12.2026",
            airplaneMode = true,
            batteryPct = 27,
            isCharging = false,
            unreadNotificationCount = 3,
            haConfigured = true,
            lightsOnCount = 4,
            climateTempLabel = "21°",
            nextAlarmLabel = "07:30",
        )
        val chips = SmartSpaceSignalsBridge.buildInlineChips(input, german = false, maxChips = 4)
        assertEquals(4, chips.size)
        assertEquals(SmartSpaceChipAction.OPEN_AIRPLANE, chips[0].action)
        assertEquals(SmartSpaceChipAction.OPEN_BATTERY, chips[1].action)
        assertTrue(chips[1].isWarning)
        assertEquals("27%", chips[1].label)
        assertEquals(SmartSpaceChipAction.OPEN_NOTIFICATIONS, chips[2].action)
        assertEquals(SmartSpaceChipAction.OPEN_SMART_HOME, chips[3].action)
    }

    @Test
    fun smartAnchorIconKey_neverBlankAcrossStates() {
        assertEquals("weather", SmartSpaceSignalsBridge.smartAnchorIconKey(true, 12, false, 0))
        assertEquals("airplane", SmartSpaceSignalsBridge.smartAnchorIconKey(false, 12, true, 4))
        assertEquals("morning", SmartSpaceSignalsBridge.smartAnchorIconKey(false, 8, false, 0))
        assertEquals("night", SmartSpaceSignalsBridge.smartAnchorIconKey(false, 22, false, 0))
        assertEquals("home", SmartSpaceSignalsBridge.smartAnchorIconKey(false, 15, false, 2))
        assertEquals("calendar", SmartSpaceSignalsBridge.smartAnchorIconKey(false, 15, false, 0))
    }

    @Test
    fun computeTapBoost_scalesAndCapsProperly() {
        assertEquals(0, SmartSpacePersonalizationStore.computeTapBoost(emptyMap(), SmartSpaceProviderId.SMART_HOME))
        assertEquals(2, SmartSpacePersonalizationStore.computeTapBoost(mapOf(SmartSpaceProviderId.SMART_HOME to 2), SmartSpaceProviderId.SMART_HOME))
        val boosted = SmartSpacePersonalizationStore.computeTapBoost(mapOf(SmartSpaceProviderId.SMART_HOME to 100), SmartSpaceProviderId.SMART_HOME)
        assertEquals(SmartSpacePersonalizationStore.MAX_TAP_BOOST, boosted)
    }

    @Test
    fun engine_snoozesSecondaryCardsButNeverAnchorAndSurfacesUnread() {
        val cards = AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(
                dateLabel = "Fri, 25.12.2026",
                hourOfDay = 20,
                airplaneMode = true,
                batteryPct = 27,
                unreadNotificationCount = 3,
                unreadAppLabels = listOf("WhatsApp", "Telegram"),
                haConfigured = true,
                lightsOnCount = 4,
                snoozedCardIds = setOf("anchor_date", "low_battery"),
            ),
        )
        assertTrue(cards.any { it.id == "anchor_date" })
        assertFalse(cards.any { it.id == "low_battery" })
        val anchor = cards.first { it.id == "anchor_date" }
        assertTrue(anchor.subtitle.contains("Good evening"))
        assertTrue(anchor.subtitle.contains("4 lights on"))
        assertTrue(anchor.chips.isNotEmpty())
        assertTrue(cards.any { it.id == "unread_messages" && it.headline.contains("WhatsApp") })
    }
}
