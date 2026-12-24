// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UnifiedContinueRepositoryTest {
    @Test
    fun deduplicatesInProgressOverNextUpWithSameTitle() {
        val raw = listOf(
            UnifiedContinueEntry(
                id = "ep-next",
                serverId = "s1",
                title = "Dune",
                subtitle = "2021",
                mediaType = "Movie",
                positionMs = 0L,
                durationMs = 9_000_000L,
                progress = 0f,
                imageUrl = "",
                isNextUp = true,
            ),
            UnifiedContinueEntry(
                id = "ep-resume",
                serverId = "s1",
                title = "Dune",
                subtitle = "2021",
                mediaType = "Movie",
                positionMs = 1_200_000L,
                durationMs = 9_000_000L,
                progress = 0.13f,
                imageUrl = "",
                isNextUp = false,
            ),
        )
        val out = UnifiedContinueRepository.deduplicate(raw)
        assertEquals(1, out.size)
        assertEquals("ep-resume", out.first().id)
        assertFalse(out.first().isNextUp)
    }
}
