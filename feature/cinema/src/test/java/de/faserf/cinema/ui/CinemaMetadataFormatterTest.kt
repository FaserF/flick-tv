// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CinemaMetadataFormatterTest {
    @Test
    fun `resolveDisplayYear prefers productionYear and falls back to premiereDate`() {
        assertEquals(2024, resolveDisplayYear(2024, "2023-11-10T00:00:00Z"))
        assertEquals(2023, resolveDisplayYear(null, "2023-11-10T00:00:00Z"))
        assertEquals(1999, resolveDisplayYear(0, "1999-03-31"))
        assertNull(resolveDisplayYear(null, null))
        assertNull(resolveDisplayYear(1800, "invalid"))
    }

    @Test
    fun `formatRatingBadges formats IMDb and Rotten Tomatoes cleanly`() {
        val both = formatRatingBadges(8.36, 94.0)
        assertEquals("★ 8.4", both.community)
        assertEquals("🍅 94%", both.critic)

        val empty = formatRatingBadges(0.0, Double.NaN)
        assertNull(empty.community)
        assertNull(empty.critic)
    }
}
