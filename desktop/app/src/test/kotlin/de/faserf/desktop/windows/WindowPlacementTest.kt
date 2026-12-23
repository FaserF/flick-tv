package de.faserf.desktop.windows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowPlacementTest {
    private val placement = WindowPlacement(
        flags = 0,
        showCmd = 1,
        minX = -1,
        minY = -1,
        maxX = -1,
        maxY = -1,
        normal = PlacementRect(100, 50, 1380, 770),
    )

    private val primary = PlacementMonitor(PlacementRect(0, 0, 1920, 1080), PlacementRect(0, 48, 1920, 1080))

    @Test
    fun placementRoundTripsAs44Bytes() {
        val bytes = placement.encode()
        assertEquals(44, bytes.size)
        assertEquals(listOf<Byte>(44, 0, 0, 0), bytes.take(4))
        assertEquals(listOf<Byte>(100, 0, 0, 0), bytes.slice(28 until 32))
        assertEquals(placement, WindowPlacement.decode(bytes))
    }

    @Test
    fun invalidSizeOrEmptyRectRestoresNothing() {
        assertNull(WindowPlacement.decode(ByteArray(40)))
        assertNull(WindowPlacement.decode(placement.encode() + 0))
        assertNull(WindowPlacement.decode(ByteArray(44)))
        assertNull(WindowPlacement.decode(placement.copy(normal = PlacementRect(100, 50, 100, 770)).encode()))
        assertNull(WindowPlacement.decode(placement.copy(normal = PlacementRect(100, 50, 1380, 40)).encode()))
    }

    @Test
    fun minimizedFromFullscreenStaysFullscreen() {
        assertTrue(showsFullscreen(WindowPlacementMode.Fullscreen, WindowPlacementMode.Fullscreen))
        assertTrue(showsFullscreen(WindowPlacementMode.Minimized, WindowPlacementMode.Fullscreen))
        assertFalse(showsFullscreen(WindowPlacementMode.Minimized, WindowPlacementMode.Normal))
        assertFalse(showsFullscreen(WindowPlacementMode.Minimized, WindowPlacementMode.Maximized))
        assertFalse(showsFullscreen(WindowPlacementMode.Normal, WindowPlacementMode.Fullscreen))
    }

    @Test
    fun maximizedAndRestoreToMaximizedSnapshotAsMaximized() {
        assertTrue(placement.copy(showCmd = WindowPlacement.SW_SHOWMAXIMIZED).maximized)
        assertTrue(placement.copy(showCmd = 2, flags = WindowPlacement.WPF_RESTORETOMAXIMIZED).maximized)
        assertFalse(placement.copy(showCmd = 2).maximized)
        assertFalse(placement.maximized)
        assertEquals(WindowPlacementSnapshot(100, 50, 1280, 720, WindowPlacementMode.Normal), placement.snapshot())
        assertEquals(
            WindowPlacementMode.Maximized,
            placement.copy(showCmd = 2, flags = WindowPlacement.WPF_RESTORETOMAXIMIZED).snapshot().mode,
        )
    }

    @Test
    fun snappedWindowConvertsToMonitorWorkspaceCoordinates() {
        val snapped = WindowPlacement.arranged(placement, PlacementRect(0, 48, 960, 1080), primary)
        assertEquals(PlacementRect(0, 0, 960, 1032), snapped.normal)
        assertEquals(placement.showCmd, snapped.showCmd)
    }
}
