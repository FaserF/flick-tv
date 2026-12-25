// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.windows.LauncherWindowsSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsPermissionsInspectorTest {
    @Test
    fun `inspect reports all 9 checks and matches schema`() {
        val snap = LauncherWindowsSupport.inspectPermissions(
            telegramApprovalRequired = true,
            omnideskConnected = true,
            respectFocusAssist = true,
        )
        assertEquals(9, snap.totalCount)
        assertTrue(snap.telegramApprovalRequired)
        val json = snap.toJson()
        assertEquals(9, json.getJSONObject("summary").getInt("total"))
        assertTrue(json.getBoolean("telegram_approval_required"))
        val ids = (0 until json.getJSONArray("checks").length()).map {
            json.getJSONArray("checks").getJSONObject(it).getString("id")
        }
        assertTrue(ids.contains("win_firewall_rules"))
        assertTrue(ids.contains("win_autostart"))
        assertTrue(ids.contains("win_focus_assist"))
        assertTrue(ids.contains("telegram_approval_gate"))
        assertTrue(snap.checks.first { it.id == "win_omnidesk_hid" }.granted)
    }

    @Test
    fun `firewall script covers companion phonelink and mdns ports`() {
        val script = LauncherWindowsSupport.buildFirewallScript()
        assertTrue(script.contains("localport=8765"))
        assertTrue(script.contains("localport=8766"))
        assertTrue(script.contains("localport=5353"))
        assertTrue(script.contains("protocol=TCP"))
        assertTrue(script.contains("protocol=UDP"))
        assertTrue(script.contains("profile=private,domain"))
    }

    @Test
    fun `telegram gate false marks check not granted`() {
        val snap = LauncherWindowsSupport.inspectPermissions(telegramApprovalRequired = false)
        assertFalse(snap.telegramApprovalRequired)
        assertFalse(snap.checks.first { it.id == "telegram_approval_gate" }.granted)
    }
}
