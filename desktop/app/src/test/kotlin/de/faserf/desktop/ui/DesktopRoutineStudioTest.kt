// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopRoutineStudioTest {

    @Test
    fun formatsAllMediaWireTriggersAndActionsIntoReadableSummaries() {
        val presets = DesktopRoutinePresets.all()
        assertEquals(5, presets.size)
        for (rule in presets) {
            val summary = DesktopRoutineFormatter.formatRuleSummary(rule)
            assertTrue(summary.isNotBlank())
            assertFalse("Summary leaked raw JSON: $summary", summary.contains("{") || summary.contains("}"))
            val roundTrip = DesktopRoutineRule.fromWireJson(rule.toWireJson())
            assertNotNull(roundTrip)
            assertEquals(rule.id, roundTrip!!.id)
            assertEquals(rule.triggers.size, roundTrip.triggers.size)
            assertEquals(rule.actions.size, roundTrip.actions.size)
        }
    }

    @Test
    fun offlineGeneratorBuildsValidCinemaAndSleepRules() {
        val cinema = DesktopRoutineService.buildOfflineRule("Starte meinen Kino Abend mit Licht und EQ")
        assertTrue(cinema.triggers.any { it.optString("t") == "media_life" })
        assertTrue(cinema.actions.any { it.optString("t") == "ambilight_preset" })
        assertTrue(cinema.actions.any { it.optString("t") == "set_eq" })
        assertTrue(cinema.actions.any { it.optString("t") == "ha" })

        val sleep = DesktopRoutineService.buildOfflineRule("Sleep timer stop")
        assertTrue(sleep.triggers.any { it.optString("t") == "sleep_timer" })
    }

    @Test
    fun formatsTransferCastAndAvModeStepsCleanly() {
        val castStep = DesktopRoutineFormatter.formatAction(
            JSONObject().put("t", "transfer_cast").put("dev", "Living Room TV"),
        )
        assertEquals("Transfer Cast", castStep.title)
        assertTrue(castStep.summary.contains("Living Room TV"))

        val avStep = DesktopRoutineFormatter.formatAction(
            JSONObject().put("t", "switch_av_mode").put("mode", "audio"),
        )
        assertEquals("Audio / Video Mode", avStep.title)
        assertTrue(avStep.summary.contains("Audio"))
    }
}
