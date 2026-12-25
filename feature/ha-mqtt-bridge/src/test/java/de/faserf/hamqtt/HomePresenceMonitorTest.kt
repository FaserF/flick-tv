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

    @Test
    fun recognizesStrictRfc1918PrivateLanHosts() {
        assertTrue(HomePresenceMonitor.isPrivateLanHost("10.0.0.5"))
        assertTrue(HomePresenceMonitor.isPrivateLanHost("192.168.10.2"))
        assertTrue(HomePresenceMonitor.isPrivateLanHost("172.16.0.1"))
        assertTrue(HomePresenceMonitor.isPrivateLanHost("172.31.255.254"))
        assertFalse(HomePresenceMonitor.isPrivateLanHost("172.15.0.1"))
        assertFalse(HomePresenceMonitor.isPrivateLanHost("172.32.0.1"))
        assertFalse(HomePresenceMonitor.isPrivateLanHost("8.8.8.8"))
        assertFalse(HomePresenceMonitor.isPrivateLanHost("example.com"))
        assertFalse(HomePresenceMonitor.isPrivateLanHost(""))
    }
}
