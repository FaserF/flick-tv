// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyConnectConfigTest {
    @Test
    fun defaultStateIsEnabledAndIdle() {
        val st = SpotifyConnectState(deviceName = "Living Room TV", deviceType = "TV")
        assertTrue(st.enabled)
        assertFalse(st.running)
        assertFalse(st.isPlaying)
        assertEquals("Living Room TV", st.deviceName)
        assertEquals("TV", st.deviceType)
    }
}
