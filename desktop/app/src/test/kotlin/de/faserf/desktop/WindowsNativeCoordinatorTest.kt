// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.omnidesk.OmniDeskWinRtClient
import de.faserf.desktop.windows.HotkeyRegistrationStatus
import de.faserf.desktop.windows.WindowsNativeCoordinator
import de.faserf.desktop.windows.WindowsSmtcBridge
import de.faserf.desktop.windows.SmtcMetadata
import de.faserf.desktop.windows.SmtcPlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsNativeCoordinatorTest {
    @Test
    fun registersDefaultGlobalHotkeysAndDispatchesCallbacks() {
        var hermesOpened = 0
        var paletteOpened = 0
        var playPause = 0
        var continuity = 0
        val coord = WindowsNativeCoordinator(
            winRtClient = OmniDeskWinRtClient(baseUrlProvider = { "http://127.0.0.1:1" }),
            onOpenHermes = { hermesOpened++ },
            onOpenCommandPalette = { paletteOpened++ },
            onPlayPause = { playPause++ },
            onContinuityPull = { continuity++ },
        )
        try {
            coord.registerDefaultGlobalHotkeys()
            assertEquals(4, coord.globalHotkeys.listBindings().size)
            assertTrue(coord.globalHotkeys.dispatchForTest("hermes"))
            assertTrue(coord.globalHotkeys.dispatchForTest("palette"))
            assertTrue(coord.globalHotkeys.dispatchForTest("play_pause"))
            assertTrue(coord.globalHotkeys.dispatchForTest("continuity_pull"))
            assertEquals(1, hermesOpened)
            assertEquals(1, paletteOpened)
            assertEquals(1, playPause)
            assertEquals(1, continuity)
            assertEquals(HotkeyRegistrationStatus.INVALID_COMBO, coord.rebindGlobalHotkey("hermes", "NO_MODIFIER"))
            assertTrue(WindowsNativeCoordinator.SHORTCUT_ENTRIES.isNotEmpty())
        } finally {
            coord.close()
        }
    }

    @Test
    fun smtcBridgeForwardsUpdatesToRemoteHook() {
        var last: SmtcMetadata? = null
        val bridge = WindowsSmtcBridge(isWindows = false, onPublishRemote = { last = it })
        bridge.publish(SmtcMetadata(title = "Track", artist = "Artist", status = SmtcPlaybackStatus.PLAYING))
        assertNotNull(last)
        assertEquals("Track", last!!.title)
        assertEquals(SmtcPlaybackStatus.PLAYING, last!!.status)
        bridge.clear()
        assertEquals(SmtcPlaybackStatus.CLOSED, last!!.status)
    }
}
