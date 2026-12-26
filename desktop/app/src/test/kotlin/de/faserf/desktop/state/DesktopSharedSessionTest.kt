// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.mesh.SharedPlaybackMode
import de.faserf.mesh.SharedSessionConfig
import de.faserf.mesh.SharedSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopSharedSessionTest {
    @Test
    fun `share url builder and dialog toggle work cleanly`() {
        val host = DesktopSharedSessionHost(
            hostDeviceId = "pc-1",
            hostName = "Notebook",
            baseUrlProvider = { "https://hub.example.org/" },
        )
        assertFalse(host.createDialogOpen.value)
        host.openCreateDialog()
        assertTrue(host.createDialogOpen.value)
        host.closeCreateDialog()
        assertFalse(host.createDialogOpen.value)

        val state = SharedSessionState(
            sessionId = "s-1",
            shareToken = "tok-xyz",
            title = "Friday Jam",
            hostDeviceId = "pc-1",
            hostName = "Notebook",
            active = true,
            config = SharedSessionConfig(playbackMode = SharedPlaybackMode.SYNCED),
        )
        assertEquals("https://hub.example.org/s/tok-xyz", host.shareUrlFor(state))
    }
}
