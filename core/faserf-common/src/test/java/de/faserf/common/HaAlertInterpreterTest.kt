package de.faserf.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HaAlertInterpreterTest {
    @Test
    fun translatesJamesWaterTankAttachmentToActionableGerman() {
        val alert = HaAlertInterpreter.interpret(
            entityId = "binary_sensor.james_water_tank_attachment",
            friendlyName = "James Water tank Attachment",
            state = "on",
        )
        assertTrue(alert.whatHappened.contains("Wassertank"))
        assertTrue(alert.whatItMeans.contains("Wischfunktion"))
        assertTrue(alert.whatToDo.contains("Tank"))
    }

    @Test
    fun supportsTwoHourSnooze() {
        HaAlertInterpreter.clearSnoozes()
        val now = 1_000_000L
        assertFalse(HaAlertInterpreter.isSnoozed("binary_sensor.test", now))
        HaAlertInterpreter.snooze("binary_sensor.test", now)
        assertTrue(HaAlertInterpreter.isSnoozed("binary_sensor.test", now + 60_000L))
        assertFalse(HaAlertInterpreter.isSnoozed("binary_sensor.test", now + 3 * 60 * 60 * 1000L))
    }
}
