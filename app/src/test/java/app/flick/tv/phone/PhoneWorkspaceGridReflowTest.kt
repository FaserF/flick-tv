// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceGridReflowTest {
    @Test
    fun `reflow expands 4x5 layout into 5th column and shrinks 5x6 into 4x4 bounds`() {
        val pkgs = (1..20).map { "com.example.app$it" }
        val initial = PhoneWorkspaceOps.migrateFromLists(pkgs, emptyList(), cols = 4, rows = 5, dockSlots = 5)
        assertEquals(4, initial.gridCols)
        assertEquals(5, initial.gridRows)
        assertTrue(initial.items.all { it.cellX in 0..3 && it.cellY in 0..4 })

        val expanded = PhoneWorkspaceOps.reflowForGrid(initial, cols = 5, rows = 6)
        assertEquals(5, expanded.gridCols)
        assertEquals(6, expanded.gridRows)
        assertTrue(expanded.items.any { it.cellX == 4 })

        val withWidget = expanded.copy(
            items = expanded.items + PhoneGridItem.WidgetTile("w1", 99, "pkg/cls", page = 0, cellX = 3, cellY = 4, spanX = 2, spanY = 2),
        )
        val shrunk = PhoneWorkspaceOps.reflowForGrid(withWidget, cols = 4, rows = 4)
        assertEquals(4, shrunk.gridCols)
        assertEquals(4, shrunk.gridRows)
        shrunk.items.forEach { item ->
            assertTrue("item $item out of bounds X", item.cellX >= 0 && item.cellX + item.spanX <= 4)
            assertTrue("item $item out of bounds Y", item.cellY >= 0 && item.cellY + item.spanY <= 4)
        }
    }

    @Test
    fun `dock supports up to 7 slots across normalize codec and moveItemToDockSlot`() {
        val dockPkgs = (1..7).map { "com.example.dock$it" }
        val ws = PhoneWorkspaceOps.migrateFromLists(listOf("com.example.home1"), dockPkgs, cols = 4, rows = 5, dockSlots = 7)
        assertEquals(7, ws.dock.size)
        assertTrue(ws.dock.all { it is PhoneDockItem.App })

        val decoded = PhoneWorkspaceCodec.decode(PhoneWorkspaceCodec.encode(ws))
        assertNotNull(decoded)
        assertEquals(7, decoded!!.dock.size)
        assertEquals("com.example.dock7", (decoded.dock[6] as PhoneDockItem.App).packageName)

        val moved = PhoneWorkspaceOps.moveItemToDockSlot(decoded, "app_com.example.home1", slotIndex = 6, maxDockSlots = 7)
        assertEquals("com.example.home1", (moved.dock[6] as PhoneDockItem.App).packageName)
    }
}
