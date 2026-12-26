// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.ActionSpec
import de.faserf.automation.DeviceControlKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineLiveProgressNotifierTest {

    @Test
    fun formatsHelpfulLocalizedStepCopyAndDescription() {
        val copyDe = RoutineLiveProgressNotifier.buildStepCopy(
            ruleName = "Deep Battery Saver (<= 15%)",
            ruleDescription = "Automatic at 15% battery.",
            action = ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
            stepIndex = 0,
            totalSteps = 8,
            isExitPhase = false,
            isGerman = true,
        )
        assertEquals("Deep Battery Saver (<= 15%)", copyDe.title)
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
        )
        assertEquals("Restoring 3/5 · Set refresh rate to 120 Hz", copyEn.body)
        assertEquals("3/5", copyEn.shortText)
    }
}
