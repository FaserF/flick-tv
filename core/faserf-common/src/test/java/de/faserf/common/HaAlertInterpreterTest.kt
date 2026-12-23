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

    @Test
    fun doesNotFlagShieldDnsAsSmokeOrCoAlarm() {
        val alert = HaAlertInterpreter.interpret(
            entityId = "binary_sensor.shielddns_eco_mode",
            friendlyName = "ShieldDNS (shieldha.example.local)",
            state = "on",
        )
        assertFalse(alert.severity == "critical")
        assertFalse(alert.whatHappened.contains("Rauch/CO"))
    }

    @Test
    fun stillFlagsRealSmokeSensorAsCritical() {
        val alert = HaAlertInterpreter.interpret(
            entityId = "binary_sensor.smoke_hallway",
            friendlyName = "Hallway Smoke Detector",
            state = "on",
        )
        assertTrue(alert.severity == "critical")
        assertTrue(alert.whatHappened.contains("Rauch/CO"))
    }
}
