// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMpvProControlsTest {
    @Test
    fun sanitizesCustomMpvConfLines() {
        val raw = """
            hwdec=auto-safe
            run /bin/sh
            script=bad.lua
            
            target-peak=auto
        """.trimIndent()
        assertEquals("hwdec=auto-safe\ntarget-peak=auto", DesktopMpvHost.sanitizeMpvConf(raw))
    }

    @Test
    fun handlesStatsShortcutWithoutLiveHandle() {
        val host = DesktopMpvHost { error("unused") }
        var toggled = false
        assertTrue(host.handleShortcut("i", ctrl = false) { toggled = true })
        assertTrue(toggled)
        assertFalse(host.handleShortcut("q", ctrl = false))
    }
}
