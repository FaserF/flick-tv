// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePresenceMonitorTest {
    @Test
    fun cleansQuotedAndUnknownSsids() {
        assertEquals("HomeNet_5G", HomePresenceMonitor.cleanSsid("\"HomeNet_5G\""))
        assertEquals("", HomePresenceMonitor.cleanSsid("<unknown ssid>"))
        assertEquals("", HomePresenceMonitor.cleanSsid("   "))
    }

    @Test
    fun matchesCommaAndSlashSeparatedGlobPatterns() {
        assertTrue(HomePresenceMonitor.ssidMatchesHome("HomeNet_5G", "HomeNet*, Office*"))
        assertTrue(HomePresenceMonitor.ssidMatchesHome("OfficeMesh", "HomeNet*/Office*"))
        assertFalse(HomePresenceMonitor.ssidMatchesHome("CafeFreeWifi", "HomeNet*, Office*"))
        assertFalse(HomePresenceMonitor.ssidMatchesHome("", "HomeNet*"))
        assertFalse(HomePresenceMonitor.ssidMatchesHome("HomeNet_5G", ""))
    }
}
