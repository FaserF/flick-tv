// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTimestampTest {
    @Test
    fun `formats relative timestamps in english and german`() {
        val now = 1_000_000_000L
        assertEquals("", formatRelativeTimestamp(0L, now, german = false))
        assertEquals("Just now", formatRelativeTimestamp(now - 20_000L, now, german = false))
        assertEquals("Gerade eben", formatRelativeTimestamp(now - 20_000L, now, german = true))
        assertEquals("5m ago", formatRelativeTimestamp(now - 5 * 60_000L, now, german = false))
        assertEquals("vor 5m", formatRelativeTimestamp(now - 5 * 60_000L, now, german = true))
        assertEquals("3h ago", formatRelativeTimestamp(now - 3 * 3_600_000L, now, german = false))
        assertEquals("vor 2d", formatRelativeTimestamp(now - 2 * 86_400_000L, now, german = true))
        assertEquals(">1w ago", formatRelativeTimestamp(now - 10 * 86_400_000L, now, german = false))
    }
}
