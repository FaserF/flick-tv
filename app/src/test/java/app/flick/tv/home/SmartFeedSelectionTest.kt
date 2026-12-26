// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Test

class SmartFeedSelectionTest {
    private data class FakeCard(val id: String, val title: String)

    @Test
    fun `freezeOrder keeps existing order and updates payloads in place`() {
        val currentIds = listOf("a", "b", "c")
        val incoming = listOf(
            FakeCard("c", "C updated"),
            FakeCard("d", "D new"),
            FakeCard("a", "A updated"),
            FakeCard("b", "B updated"),
        )
        val result = stabilizeSmartFeedOrder(currentIds, incoming, freezeOrder = true) { it.id }
        assertEquals(
            listOf(
                FakeCard("a", "A updated"),
                FakeCard("b", "B updated"),
                FakeCard("c", "C updated"),
                FakeCard("d", "D new"),
            ),
            result,
        )
    }

    @Test
    fun `unfrozen returns incoming order directly`() {
        val incoming = listOf(FakeCard("c", "C"), FakeCard("a", "A"))
        val result = stabilizeSmartFeedOrder(listOf("a", "b", "c"), incoming, freezeOrder = false) { it.id }
        assertEquals(incoming, result)
    }

    @Test
    fun `resolveActiveSmartFeedIndex falls back safely to zero when active missing`() {
        assertEquals(0, resolveActiveSmartFeedIndex(listOf("a", "b"), "missing"))
        assertEquals(1, resolveActiveSmartFeedIndex(listOf("a", "b"), "b"))
        assertEquals(0, resolveActiveSmartFeedIndex(emptyList(), "a"))
    }
}
