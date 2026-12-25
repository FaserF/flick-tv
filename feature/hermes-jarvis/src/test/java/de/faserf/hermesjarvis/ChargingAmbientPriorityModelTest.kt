package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingAmbientPriorityModelTest {
    @Test fun idleStateUsesMinimalMode() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 82,
                isCharging = true,
                chargeSourceLabel = "Wireless",
                powerWatts = 450,
                weatherSummary = "18°C Clear",
            ),
        )
        assertTrue(display.isMinimalIdle)
        assertEquals("⚡ 82% · Wireless", display.batteryLine)
        assertNull(display.mediaLine)
        assertEquals(listOf("energy", "weather"), display.priorityItems.map { it.id })
    }

    @Test fun priorityOrderingSurfacesHaAgyHermesAndCapsAtFour() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 40,
                isCharging = true,
                chargeSourceLabel = "AC",
                haCriticalCount = 2,
                haWarningText = "Water leak sensor triggered",
                agyPendingApprovals = 1,
                agyQuotaWarning = "14% remaining",
                agyActiveSessions = 3,
                hermesAlertText = "Backup delayed",
                hermesActiveTasks = 2,
                powerWatts = 1200,
                weatherSummary = "12°C Rain",
            ),
        )
        assertFalse(display.isMinimalIdle)
        assertEquals(4, display.priorityItems.size)
        assertEquals(
            listOf("ha_critical", "agy_approvals", "agy_quota", "agy_active"),
            display.priorityItems.map { it.id },
        )
        assertEquals("HA: 2 alerts", display.priorityItems[0].label)
        assertEquals("AGY: 1 approval", display.priorityItems[1].label)
    }

    @Test fun hermesAlertAndTasksSurfaceWhenNoHaOrAgyUrgency() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 65,
                isCharging = false,
                hermesAlertText = "Nightly check warning",
                hermesActiveTasks = 1,
                powerWatts = 320,
            ),
        )
        assertFalse(display.isMinimalIdle)
        assertEquals(
            listOf("hermes_alert", "hermes_tasks", "energy"),
            display.priorityItems.map { it.id },
        )
        assertEquals("🔋 65%", display.batteryLine)
    }

    @Test fun mediaLineFormatsTitleAndArtistCleanly() {
        val withArtist = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(mediaTitle = "Time", mediaArtist = "Hans Zimmer"),
        )
        assertEquals("♪ Time · Hans Zimmer", withArtist.mediaLine)

        val titleOnly = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(mediaTitle = "Time", mediaArtist = "   "),
        )
        assertEquals("♪ Time", titleOnly.mediaLine)

        val blank = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(mediaTitle = "", mediaArtist = "Hans Zimmer"),
        )
        assertNull(blank.mediaLine)
    }

    @Test fun liveUpdateSurfacesAsHighPriorityPillWithChipAndDetail() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 90,
                isCharging = true,
                activeLiveUpdateTitle = "Kitchen Timer",
                activeLiveUpdateDetail = "Pasta",
                activeLiveUpdateChip = "04:12",
                powerWatts = 120,
            ),
        )
        assertFalse(display.isMinimalIdle)
        assertEquals(listOf("live_update", "energy"), display.priorityItems.map { it.id })
        assertEquals("Kitchen Timer", display.priorityItems[0].label)
        assertEquals("04:12 · Pasta", display.priorityItems[0].detail)
        assertEquals(AmbientPriorityLevel.ACTIVE, display.priorityItems[0].level)
    }

    @Test fun liveUpdateRespectsFourPillCapBehindCriticalAndApprovals() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                haCriticalCount = 1,
                haWarningText = "Door open",
                agyPendingApprovals = 2,
                activeLiveUpdateTitle = "OTA Download",
                activeLiveUpdateChip = "68%",
                agyQuotaWarning = "10% left",
                hermesActiveTasks = 1,
            ),
        )
        assertEquals(4, display.priorityItems.size)
        assertEquals(
            listOf("ha_critical", "agy_approvals", "live_update", "agy_quota"),
            display.priorityItems.map { it.id },
        )
    }
}
