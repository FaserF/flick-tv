package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SmartCalendarEngineTest {
    private val tz = TimeZone.getTimeZone("Europe/Berlin")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance(tz).apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun hidesTodaysWasteCollectionAfter9AmAndPromotesNextEvent() {
        val now = epoch(2026, 12, 23, 13, 30)
        val events = listOf(
            CalendarEventItem("Restmüll", isAllDay = true, startEpochMs = epoch(2026, 12, 23, 0, 0)),
            CalendarEventItem("Zahnarzt", description = "Dr. Müller", location = "Hauptstr. 1", startEpochMs = epoch(2026, 12, 24, 10, 0), endEpochMs = epoch(2026, 12, 24, 11, 0)),
        )
        val summary = SmartCalendarEngine.summarize(events, nowEpochMs = now, timeZone = tz)
        assertNotNull(summary)
        assertEquals("Zahnarzt", summary!!.primaryTitle)
        assertTrue(summary.primaryDetail.contains("Dr. Müller"))
    }

    @Test
    fun showsMorningWasteBefore9AmAndReturnsNullIfOnlyPastWaste() {
        val early = epoch(2026, 12, 23, 7, 15)
        val waste = listOf(CalendarEventItem("Restmüll", isAllDay = true, startEpochMs = epoch(2026, 12, 23, 0, 0)))
        val morningSummary = SmartCalendarEngine.summarize(waste, nowEpochMs = early, timeZone = tz)
        assertNotNull(morningSummary)
        assertTrue(morningSummary!!.isUrgent)
        assertEquals("HEUTE FRÜH", morningSummary.badge)

        val afternoon = epoch(2026, 12, 23, 14, 0)
        assertNull(SmartCalendarEngine.summarize(waste, nowEpochMs = afternoon, timeZone = tz))
    }

    @Test
    fun highlightsTomorrowsWasteAfter1700() {
        val evening = epoch(2026, 12, 22, 18, 0)
        val events = listOf(
            CalendarEventItem("Gelber Sack", isAllDay = true, startEpochMs = epoch(2026, 12, 23, 0, 0)),
            CalendarEventItem("Team Meeting", description = "Q4 Planning", startEpochMs = epoch(2026, 12, 24, 9, 0), endEpochMs = epoch(2026, 12, 24, 10, 0)),
        )
        val summary = SmartCalendarEngine.summarize(events, nowEpochMs = evening, timeZone = tz)
        assertNotNull(summary)
        assertEquals("MORGEN FRÜH", summary!!.badge)
        assertTrue(summary.primaryDetail.contains("Tonne rausstellen"))
        assertEquals(1, summary.upcomingLines.size)
    }
}
