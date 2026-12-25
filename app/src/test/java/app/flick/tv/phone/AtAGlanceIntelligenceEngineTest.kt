// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AtAGlanceIntelligenceEngineTest {
    @Test
    fun idleStateReturnsOnlyDateAnchor() {
        val cards = AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(dateLabel = "Fri, 25.12.2026", weatherTempLabel = "4°C"),
        )
        assertEquals(1, cards.size)
        assertEquals(AtAGlanceCardKind.DATE_WEATHER, cards.first().kind)
        assertEquals("4°C", cards.first().subtitle)
    }

    @Test
    fun urgentAlertsAndApprovalsRankAboveCalendarAndAnchor() {
        val cards = AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(
                dateLabel = "Fri, 25.12.2026",
                weatherTempLabel = "2°C",
                weatherWarning = "Severe frost warning",
                haConfigured = true,
                haAlertTitle = "Front door open",
                agyPendingApprovals = 2,
                calendarTitle = "Standup",
                calendarIsUrgent = false,
                lightsOnCount = 3,
                climateTempLabel = "21°",
            ),
        )
        assertEquals(4, cards.size)
        assertEquals(AtAGlanceCardKind.URGENT_WARNING, cards[0].kind)
        assertEquals(AtAGlanceCardKind.HA_ALERT, cards[1].kind)
        assertEquals(AtAGlanceCardKind.HERMES_AGY, cards[2].kind)
        assertTrue(cards[2].headline.contains("2 approvals"))
        assertEquals(AtAGlanceCardKind.CALENDAR, cards[3].kind)
    }

    @Test
    fun liveUpdatesAndUrgentCalendarSurfaceAboveSmartHome() {
        val cards = AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(
                dateLabel = "Fri, 25.12.2026",
                haConfigured = true,
                lightsOnCount = 1,
                calendarTitle = "Flight boarding",
                calendarIsUrgent = true,
                liveUpdates = listOf(AtAGlanceLiveInput("t1", "Timer 04:12", "Pasta", 0.6f)),
            ),
        )
        assertEquals(AtAGlanceCardKind.CALENDAR_URGENT, cards[0].kind)
        assertEquals(AtAGlanceCardKind.LIVE_UPDATE, cards[1].kind)
        assertEquals(AtAGlanceCardKind.DATE_WEATHER, cards[2].kind)
        assertTrue(cards[2].subtitle.contains("1 light on"))
    }
}
