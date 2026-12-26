// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.ActionSpec
import de.faserf.automation.DeviceControlKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineLiveProgressNotifierTest {

    @Test
    fun formatsHelpfulLocalizedStepCopyWithSubTextAndDescription() {
        val copyDe = RoutineLiveProgressNotifier.buildStepCopy(
            ruleName = "Deep Battery Saver (<= 15%)",
            ruleDescription = "Automatic at 15% battery.",
            action = ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
            stepIndex = 0,
            totalSteps = 8,
            isExitPhase = false,
            isGerman = true,
            batteryPct = 6,
        )
        assertEquals("Deep Battery Saver (<= 15%)", copyDe.title)
        assertEquals("Automation · 6% Akku", copyDe.subText)
        assertEquals("Schritt 1/8 · Energiesparmodus an", copyDe.body)
        assertEquals("1/8", copyDe.shortText)
        assertTrue(copyDe.bigText.contains("Automatic at 15% battery."))

        val copyEn = RoutineLiveProgressNotifier.buildStepCopy(
            ruleName = "Deep Battery Saver (<= 15%)",
            ruleDescription = "",
            action = ActionSpec.DeviceControlAction(DeviceControlKind.REFRESH_RATE, "120"),
            stepIndex = 2,
            totalSteps = 5,
            isExitPhase = true,
            isGerman = false,
            batteryPct = null,
        )
        assertEquals("Restoring", copyEn.subText)
        assertEquals("Restoring 3/5 · Refresh rate 120 Hz", copyEn.body)
        assertEquals("3/5", copyEn.shortText)
    }

    @Test
    fun completionSummaryHidesOnFullSuccessAndExplainsFailures() {
        assertNull(
            RoutineLiveProgressNotifier.buildCompletionSummaryCopy(
                ruleName = "Deep Battery Saver (<= 15%)",
                succeededSteps = 8,
                skippedSteps = 0,
                totalSteps = 8,
                failures = emptyList(),
                isExitPhase = false,
                isGerman = false,
            ),
        )
        val partial = RoutineLiveProgressNotifier.buildCompletionSummaryCopy(
            ruleName = "Deep Battery Saver (<= 15%)",
            succeededSteps = 5,
            skippedSteps = 1,
            totalSteps = 8,
            failures = listOf(
                "Battery Saver ON" to RoutineLiveProgressNotifier.formatFailureReason("WRITE_SECURE_SETTINGS permission denied", false),
                "Always-On Display OFF" to RoutineLiveProgressNotifier.formatFailureReason("ADB unavailable", false),
            ),
            isExitPhase = false,
            isGerman = false,
            batteryPct = 6,
        )
        assertNotNull(partial)
        assertEquals("Automation · 6% Battery", partial!!.subText)
        assertTrue(partial.body.contains("5/8 applied"))
        assertTrue(partial.body.contains("1 skipped"))
        assertTrue(partial.body.contains("2 failed"))
        assertEquals(2, partial.inboxLines.size)
        assertTrue(partial.inboxLines[0].contains("Permission missing"))
        assertTrue(partial.inboxLines[1].contains("not connected"))
    }

    @Test
    fun segmentColorsReflectStepOutcomes() {
        val segs = RoutineLiveProgressNotifier.buildSegments(
            clampedTotal = 4,
            stepStatuses = mapOf(0 to StepOutcome.SUCCEEDED, 1 to StepOutcome.FAILED),
            activeIndex = 2,
        )
        assertEquals(4, segs.size)
        assertEquals(0xFF10B981.toInt(), segs[0].colorArgb)
        assertEquals(0xFFF97316.toInt(), segs[1].colorArgb)
        assertEquals(0xFF38BDF8.toInt(), segs[2].colorArgb)
        assertEquals(0xFF334155.toInt(), segs[3].colorArgb)
    }

    @Test
    fun brightnessActionShowsPercentNotRawByte() {
        val text = RoutineLiveProgressNotifier.describeAction(
            ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "50"),
            isGerman = false,
        )
        assertEquals("Brightness 19%", text)
    }
}
