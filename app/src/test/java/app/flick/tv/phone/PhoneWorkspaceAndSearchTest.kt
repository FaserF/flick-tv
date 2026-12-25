// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceAndSearchTest {
    private fun app(pkg: String, name: String) = AppEntry(packageName = pkg, name = name, artwork = null)

    @Test
    fun migrateAndJsonRoundTripPreservesPagesDockAndItems() {
        val home = (1..22).map { "com.example.app$it" }
        val dock = listOf("com.dialer", "com.msg", "com.browser")
        val state = PhoneWorkspaceOps.migrateFromLists(home, dock, cols = 4, rows = 5)
        assertEquals(2, state.pageCount)
        assertEquals(22, state.items.size)
        assertEquals(MAX_DOCK_SLOT_COUNT, state.dock.size)
        assertTrue(state.dock[0] is PhoneDockItem.App)
        assertEquals(PhoneDockItem.Empty, state.dock[4])

        val encoded = PhoneWorkspaceCodec.encode(state)
        val decoded = PhoneWorkspaceCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(state.pageCount, decoded!!.pageCount)
        assertEquals(state.items.size, decoded.items.size)
        assertEquals(state.dock, decoded.dock)
    }

    @Test
    fun folderMergeAndExtractWorkCorrectly() {
        val initial = PhoneWorkspaceOps.migrateFromLists(
            homePackages = listOf("a.one", "a.two", "a.three"),
            dockPackages = emptyList(),
            cols = 4,
            rows = 5,
        )
        val movedId = initial.items[1].id
        val merged = PhoneWorkspaceOps.moveItemOrMergeFolder(initial, movedId, 0, 0, 0, 4, 5)
        val folder = merged.items.filterIsInstance<PhoneGridItem.FolderTile>().single()
        assertEquals(listOf("a.one", "a.two"), folder.packages)

        val extracted = PhoneWorkspaceOps.extractFromFolder(merged, folder.id, "a.two", 4, 5)
        assertTrue(extracted.items.none { it is PhoneGridItem.FolderTile })
        assertEquals(3, extracted.items.filterIsInstance<PhoneGridItem.AppTile>().size)
    }

    @Test
    fun widgetPlacementAndResizeRespectCollisionAndBounds() {
        val w1 = PhoneGridItem.WidgetTile("w1", 1, "pkg/.W", page = 0, cellX = 0, cellY = 0, spanX = 2, spanY = 2)
        val blocker = PhoneGridItem.AppTile("b1", "pkg.blocker", page = 0, cellX = 2, cellY = 0)
        val state = PhoneWorkspaceState(1, listOf(w1, blocker))

        // Overlapping resize into (2,0) must be rejected
        val blocked = PhoneWorkspaceOps.resizeWidgetClamped(state, "w1", 3, 2, 4, 5)
        assertEquals(2, (blocked.items.first { it.id == "w1" } as PhoneGridItem.WidgetTile).spanX)

        // Vertical expansion into free cells (0..1, 2) must succeed
        val grown = PhoneWorkspaceOps.resizeWidgetClamped(state, "w1", 2, 3, 4, 5)
        assertEquals(3, (grown.items.first { it.id == "w1" } as PhoneGridItem.WidgetTile).spanY)

        // Next 2x2 free slot skips occupied top area
        val slot = PhoneWorkspaceOps.findFirstFreeSlot(grown, 2, 2, 4, 5)
        assertEquals(Triple(0, 2, 1), slot)
    }

    @Test
    fun searchEngineRanksAppsEvaluatesMathFiltersHiddenAndMatchesHa() {
        val apps = listOf(
            app("com.whatsapp", "WhatsApp"),
            app("com.google.android.youtube", "YouTube"),
            app("com.hidden.secret", "SecretApp"),
        )
        val ha = listOf(HaControl(id = "light.living", name = "Living Room Light", kind = "light", state = "on"))

        val fuzzy = PhoneSearchEngine.search("wa", apps, setOf("com.hidden.secret"), ha)
        assertEquals("com.whatsapp", fuzzy.apps.firstOrNull()?.packageName)

        val acronym = PhoneSearchEngine.search("liv", apps, emptySet(), ha)
        assertEquals("light.living", acronym.haControls.single().id)

        val hidden = PhoneSearchEngine.search("secret", apps, setOf("com.hidden.secret"), ha)
        assertTrue(hidden.apps.isEmpty())

        assertEquals("49.98", PhoneSearchEngine.evaluateMath("42 * 1.19"))
        assertEquals("5", PhoneSearchEngine.evaluateMath("(10 + 5) / 3"))
        assertNull(PhoneSearchEngine.evaluateMath("not math"))
    }

    @Test
    fun backTargetUnwindsInStrictPriorityOrder() {
        assertEquals(PhoneBackTarget.POPUP, resolvePhoneBackTarget(true, true, true, true, true, 0))
        assertEquals(PhoneBackTarget.FOLDER, resolvePhoneBackTarget(false, true, true, true, true, 0))
        assertEquals(PhoneBackTarget.SHEET, resolvePhoneBackTarget(false, false, true, true, true, 0))
        assertEquals(PhoneBackTarget.DRAWER_OR_SEARCH, resolvePhoneBackTarget(false, false, false, true, true, 0))
        assertEquals(PhoneBackTarget.EDIT_OR_RESIZE, resolvePhoneBackTarget(false, false, false, false, true, 0))
        assertEquals(PhoneBackTarget.NON_HOME_PAGE, resolvePhoneBackTarget(false, false, false, false, false, 0))
        assertEquals(PhoneBackTarget.NONE, resolvePhoneBackTarget(false, false, false, false, false, 1))
    }
}
