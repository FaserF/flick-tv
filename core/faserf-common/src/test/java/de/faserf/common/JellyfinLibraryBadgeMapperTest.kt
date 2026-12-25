// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinLibraryBadgeMapperTest {
    @Test
    fun defaultSpecMapsSerienAndFilmeToJellyfin() {
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Serien"))
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("  serien  "))
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Filme"))
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("FILME"))
    }

    @Test
    fun unmappedLibraryShowsExactLibraryName() {
        assertEquals("Anime", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Anime"))
        assertEquals("Dokus", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Dokus"))
        assertEquals("Kids 4K", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Kids 4K"))
    }

    @Test
    fun blankOrNullFallsBackToJellyfinNeverLauncher() {
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge(""))
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("   "))
        assertEquals("Jellyfin", JellyfinLibraryBadgeMapper.resolveJellyfinBadge(null))
    }

    @Test
    fun emptySpecDisplaysAllLibrariesVerbatim() {
        assertEquals("Serien", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Serien", ""))
        assertEquals("Filme", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Filme", ""))
        assertTrue(JellyfinLibraryBadgeMapper.parseRules("").isEmpty())
    }

    @Test
    fun customRulesSupportArrowAndEqualsAndRoundTrip() {
        val raw = "Anime -> Crunchy-JF; Kids=Kinder, Serien=TV Shows"
        val rules = JellyfinLibraryBadgeMapper.parseRules(raw)
        assertEquals(3, rules.size)
        assertEquals("Crunchy-JF", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("anime", raw))
        assertEquals("Kinder", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Kids", raw))
        assertEquals("TV Shows", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Serien", raw))
        assertEquals("Filme", JellyfinLibraryBadgeMapper.resolveJellyfinBadge("Filme", raw))

        val serialized = JellyfinLibraryBadgeMapper.serializeRules(rules)
        assertEquals("Anime=Crunchy-JF\nKids=Kinder\nSerien=TV Shows", serialized)
        assertEquals(rules, JellyfinLibraryBadgeMapper.parseRules(serialized))
    }
}
