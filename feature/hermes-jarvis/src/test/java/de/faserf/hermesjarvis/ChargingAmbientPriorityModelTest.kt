// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingAmbientPriorityModelTest {
    @Test
    fun surfacesAlertsAlarmEtaAndGermanLabels() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 62,
                isCharging = true,
                chargeSourceLabel = "USB",
                chargeEtaLabel = "~25 Min.",
                nextAlarmLabel = "06:45",
                weatherWarningText = "Starkregen erwartet",
                agyPendingApprovals = 1,
                breakingNewsHeadline = "Wichtige Nachricht",
                german = true,
            ),
        )
        assertTrue(display.batteryLine.contains("~25 Min."))
        assertFalse(display.isMinimalIdle)
        assertEquals(4, display.priorityItems.size)
        assertEquals("Wetterwarnung", display.priorityItems[0].label)
        assertTrue(display.priorityItems[1].label.contains("1 Freigabe"))
        assertTrue(display.priorityItems.any { it.label == "Wecker 06:45" })
    }
}
