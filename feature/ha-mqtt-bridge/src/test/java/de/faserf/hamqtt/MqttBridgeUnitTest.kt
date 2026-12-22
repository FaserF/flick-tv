package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttBridgeUnitTest {
    @Test
    fun updateEntityStateSerializesProgressAndSummary() {
        val st = UpdateEntityState(
            target = "launcher",
            title = "Launcher",
            installedVersion = "0.2.39",
            latestVersion = "0.3.0",
            inProgress = true,
            updatePercentage = 64,
            releaseSummary = "MQTT + Dual Notify",
        )
        val json = st.toJson()
        assertEquals("0.2.39", json.getString("installed_version"))
        assertEquals("0.3.0", json.getString("latest_version"))
        assertTrue(json.getBoolean("in_progress"))
        assertEquals(64, json.getInt("update_percentage"))
    }
}
