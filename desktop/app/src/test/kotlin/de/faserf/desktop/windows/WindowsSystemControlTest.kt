// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsSystemControlTest {
    @Test
    fun `readVitals returns valid json snapshot`() {
        val vitals = WindowsSystemControl.readVitals()
        val json = vitals.toJson()
        assertTrue(json.has("ac_online"))
        assertTrue(json.has("battery_saver"))
        assertTrue(json.has("total_ram_mb"))
        assertTrue(json.has("used_ram_mb"))
        assertTrue(json.has("ram_percent"))
        assertTrue(json.has("focus_assist_busy"))
        assertTrue(vitals.ramUsedPercent() in 0.0..100.0)
    }

    @Test
    fun `unknown action returns ok false`() {
        val res = WindowsSystemControl.executeAction("self_destruct")
        assertFalse(res.getBoolean("ok"))
        assertTrue(res.getString("error").contains("Unknown system action"))
    }
}
