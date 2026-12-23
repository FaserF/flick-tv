package app.flick.tv.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BudgetGuardTest {
    private class MemoryBudgetStore : BudgetBackingStore {
        var day = ""
        var used = 0
        override fun getString(key: String, default: String): String = day.ifBlank { default }
        override fun getInt(key: String, default: Int): Int = used
        override fun save(day: String, used: Int) {
            this.day = day
            this.used = used
        }
    }

    @Test
    fun tracksUsageTriggersFallbackAndResetsAtMidnight() {
        var today = LocalDate.of(2026, 12, 23)
        val guard = BudgetGuard(MemoryBudgetStore()) { today }
        val budget = 100

        assertEquals(BudgetMode.FullSegments, guard.mode(budget))
        guard.record(80)
        assertEquals(20, guard.remaining(budget))
        assertEquals(BudgetMode.FullSegments, guard.mode(budget))

        guard.record(1)
        assertEquals(19, guard.remaining(budget))
        assertEquals(BudgetMode.WholeFallback, guard.mode(budget))

        assertFalse(guard.canConsume(budget, 20))
        assertTrue(guard.canConsume(budget, 19))
        guard.record(19)
        assertEquals(BudgetMode.Paused, guard.mode(budget))

        // Midnight rollover resets usage cleanly.
        today = today.plusDays(1)
        assertEquals(0, guard.used())
        assertEquals(100, guard.remaining(budget))
        assertEquals(BudgetMode.FullSegments, guard.mode(budget))
    }
}
