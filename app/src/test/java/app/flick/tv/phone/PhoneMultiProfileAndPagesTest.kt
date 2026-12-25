// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMultiProfileAndPagesTest {
    private fun app(
        pkg: String,
        name: String,
        userSerial: Long = 0L,
        isWork: Boolean = false,
        isPrivate: Boolean = false,
    ) = AppEntry(
        packageName = pkg,
        name = name,
        artwork = null,
        userSerial = userSerial,
        isWorkProfile = isWork,
        isPrivateSpace = isPrivate,
    )

    @Test
    fun personalPreferredMapNeverOverwrittenByWorkClone() {
        val personal = app("com.android.chrome", "Chrome", userSerial = 0L, isWork = false)
        val work = app("com.android.chrome", "Chrome", userSerial = 10L, isWork = true)
        val workOnly = app("com.corp.vpn", "Corp VPN", userSerial = 10L, isWork = true)
        val privateApp = app("com.secret.vault", "Secret", userSerial = 20L, isPrivate = true)

        // Work sorts AFTER Personal — old associateBy bug returned Work!
        val map = buildPersonalPreferredMap(listOf(personal, work, workOnly, privateApp))
        assertEquals(false, map["com.android.chrome"]!!.isWorkProfile)
        assertEquals(0L, map["com.android.chrome"]!!.userSerial)
        // Work-only app is still accessible if no Personal clone exists
        assertEquals(true, map["com.corp.vpn"]!!.isWorkProfile)
        // Private space apps excluded
        assertNull(map["com.secret.vault"])

        // Even reversed order must still prefer Personal
        val reversed = buildPersonalPreferredMap(listOf(work, personal))
        assertEquals(false, reversed["com.android.chrome"]!!.isWorkProfile)
    }

    @Test
    fun exactProfileEntryMapSeparatesPersonalAndWorkClones() {
        val personal = app("com.google.android.gm", "Gmail", userSerial = 0L, isWork = false)
        val work = app("com.google.android.gm", "Gmail", userSerial = 12L, isWork = true)
        val byPkg = buildPersonalPreferredMap(listOf(personal, work))
        val byRef = buildProfileEntryMap(listOf(personal, work))

        val resolvedPersonal = resolveProfileEntry("com.google.android.gm", 0L, byRef, byPkg)
        val resolvedWork = resolveProfileEntry("com.google.android.gm", 12L, byRef, byPkg)
        val missingWork = resolveProfileEntry("com.google.android.gm", 99L, byRef, byPkg)

        assertEquals(0L, resolvedPersonal!!.userSerial)
        assertEquals(12L, resolvedWork!!.userSerial)
        assertTrue(resolvedWork.isWorkProfile)
        assertNull(missingWork)

        val encodedWork = PhoneAppRef.fromEntry(work).encode()
        assertEquals("com.google.android.gm|12", encodedWork)
        assertEquals(12L, resolveEncodedProfileEntry(encodedWork, byRef, byPkg)!!.userSerial)
        assertEquals(0L, resolveEncodedProfileEntry("com.google.android.gm", byRef, byPkg)!!.userSerial)
    }

    @Test
    fun workspaceCodecV3RoundTripsUserSerialAndDefaultHomePage() {
        val state = PhoneWorkspaceState(
            pageCount = 3,
            items = listOf(
                PhoneGridItem.AppTile("a1", "com.chrome", page = 0, cellX = 0, cellY = 0, userSerial = 0L),
                PhoneGridItem.AppTile("a2", "com.chrome", page = 2, cellX = 1, cellY = 0, userSerial = 11L),
                PhoneGridItem.FolderTile("f1", "Work", listOf("com.slack|11", "com.gmail"), page = 1, cellX = 0, cellY = 0),
            ),
            dock = listOf(
                PhoneDockItem.App("com.chrome", userSerial = 0L),
                PhoneDockItem.App("com.chrome", userSerial = 11L),
                PhoneDockItem.Empty,
                PhoneDockItem.Empty,
                PhoneDockItem.Empty,
            ),
            defaultHomePage = 1,
        )

        val encoded = PhoneWorkspaceCodec.encode(state)
        val decoded = PhoneWorkspaceCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.pageCount)
        assertEquals(1, decoded.defaultHomePage)
        assertEquals(11L, (decoded.items.first { it.id == "a2" } as PhoneGridItem.AppTile).userSerial)
        assertEquals(11L, (decoded.dock[1] as PhoneDockItem.App).userSerial)
        assertEquals(listOf("com.slack|11", "com.gmail"), (decoded.items.first { it.id == "f1" } as PhoneGridItem.FolderTile).packages)

        // Legacy v2 JSON without defaultPage / us fields decodes cleanly
        val legacy = """{"version":2,"pageCount":2,"items":[{"id":"x","type":"app","pkg":"com.foo","page":0,"x":0,"y":0}],"dock":[{"type":"app","pkg":"com.bar"}]}"""
        val legacyDecoded = PhoneWorkspaceCodec.decode(legacy)!!
        assertEquals(0, legacyDecoded.defaultHomePage)
        assertEquals(0L, (legacyDecoded.items.single() as PhoneGridItem.AppTile).userSerial)
        assertEquals(0L, (legacyDecoded.dock.first() as PhoneDockItem.App).userSerial)
    }

    @Test
    fun pageOperationsManageReorderDeleteDefaultAndAutoPrune() {
        val initial = PhoneWorkspaceState(
            pageCount = 1,
            items = listOf(
                PhoneGridItem.AppTile("p0", "a.zero", page = 0, cellX = 0, cellY = 0),
                PhoneGridItem.AppTile("p1", "a.one", page = 1, cellX = 0, cellY = 0),
                PhoneGridItem.AppTile("p2", "a.two", page = 2, cellX = 0, cellY = 0),
            ),
            defaultHomePage = 1,
        )
        assertEquals(3, initial.normalized().pageCount)

        // Move page 1 -> 0: defaultHomePage follows to 0
        val reordered = PhoneWorkspaceOps.movePage(initial, fromIndex = 1, toIndex = 0)
        assertEquals(0, reordered.defaultHomePage)
        assertEquals(0, reordered.items.first { it.id == "p1" }.page)
        assertEquals(1, reordered.items.first { it.id == "p0" }.page)

        // Move item off trailing page -> trailing empty page auto-prunes
        val movedOff = PhoneWorkspaceOps.moveItemToPage(reordered, "p2", targetPage = 0, cols = 4, rows = 5)
        assertEquals(2, movedOff.pageCount)
        assertEquals(0, movedOff.items.first { it.id == "p2" }.page)

        // Remove page 0 while moving items to adjacent page
        val removedMove = PhoneWorkspaceOps.removePage(movedOff, pageIndex = 0, cols = 4, rows = 5, moveItemsToAdjacent = true)
        assertEquals(1, removedMove.pageCount)
        assertEquals(3, removedMove.items.size)
        assertEquals(0, removedMove.defaultHomePage)

        // Add page explicitly, then removeItem auto-prunes only trailing blank pages
        val added = PhoneWorkspaceOps.addPage(removedMove)
        assertEquals(2, added.pageCount)
        val pruned = PhoneWorkspaceOps.pruneEmptyTrailingPages(added)
        assertEquals(1, pruned.pageCount)

        // Set default home clamps properly
        val setHome = PhoneWorkspaceOps.setDefaultHomePage(added, 1)
        assertEquals(1, setHome.defaultHomePage)
        assertEquals(0, PhoneWorkspaceOps.pruneEmptyTrailingPages(setHome).defaultHomePage)

        // Remove page dropping items
        val dropped = PhoneWorkspaceOps.removePage(initial, pageIndex = 2, cols = 4, rows = 5, moveItemsToAdjacent = false)
        assertEquals(2, dropped.pageCount)
        assertEquals(2, dropped.items.size)
    }
}
