// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationHaExecutorPayloadTest {
    @Test
    fun coercesNumbersAndBooleansAndEncodesMultiEntityArray() {
        val single = AutomationHaExecutor.buildServicePayload("cover.bedroom", mapOf("position" to "30", "tilt" to "15.5", "dry_run" to "false"))
        assertEquals("cover.bedroom", single.getString("entity_id"))
        assertEquals(30, single.get("position"))
        assertEquals(15.5, single.get("tilt"))
        assertEquals(false, single.get("dry_run"))

        val multi = AutomationHaExecutor.buildServicePayload("light.a, light.b", mapOf("brightness_pct" to "35"))
        val arr = multi.getJSONArray("entity_id") as JSONArray
        assertEquals(2, arr.length())
        assertEquals("light.a", arr.getString(0))
        assertEquals("light.b", arr.getString(1))
        assertEquals(35, multi.get("brightness_pct"))
        assertTrue(AutomationHaExecutor.coerceJsonValue("true") == true)
    }
}
