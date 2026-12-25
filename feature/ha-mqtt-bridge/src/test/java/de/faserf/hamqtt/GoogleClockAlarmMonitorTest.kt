// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import de.faserf.automation.AlarmEventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GoogleClockAlarmMonitorTest {
    @Before
    fun setUp() {
        GoogleClockAlarmMonitor.resetForTest()
    }

    @Test
    fun classifiesBroadcastActionsAccurately() {
        assertEquals(AlarmEventKind.RINGING, GoogleClockAlarmMonitor.classifyBroadcastAction("com.google.android.deskclock.ALARM_ALERT"))
        assertEquals(AlarmEventKind.DISMISSED, GoogleClockAlarmMonitor.classifyBroadcastAction("com.google.android.deskclock.ALARM_DISMISS"))
        assertEquals(AlarmEventKind.DISMISSED, GoogleClockAlarmMonitor.classifyBroadcastAction("com.android.deskclock.ALARM_DONE"))
        assertEquals(AlarmEventKind.SNOOZED, GoogleClockAlarmMonitor.classifyBroadcastAction("com.google.android.deskclock.ALARM_SNOOZE"))
        assertNull(GoogleClockAlarmMonitor.classifyBroadcastAction("com.example.OTHER"))
    }

    @Test
    fun classifiesGoogleClockNotificationsAndIgnoresUpcoming() {
        assertEquals(
            AlarmEventKind.RINGING,
            GoogleClockAlarmMonitor.classifyNotification(
                packageName = "com.google.android.deskclock",
                category = Notification.CATEGORY_ALARM,
                isOngoing = true,
                title = "06:30 Alarm",
                text = "Wake up",
                actionLabels = listOf("Snooze", "Dismiss"),
            ),
        )
        assertNull(
            GoogleClockAlarmMonitor.classifyNotification(
                packageName = "com.google.android.deskclock",
                category = Notification.CATEGORY_ALARM,
                isOngoing = false,
                title = "Upcoming alarm",
                text = "Mon 06:30",
                actionLabels = listOf("Dismiss now"),
            ),
        )
        assertEquals(
            AlarmEventKind.SNOOZED,
            GoogleClockAlarmMonitor.classifyNotification(
                packageName = "com.google.android.deskclock",
                category = Notification.CATEGORY_ALARM,
                isOngoing = true,
                title = "Alarm snoozed",
                text = "06:39",
                actionLabels = listOf("Dismiss"),
            ),
        )
    }

    @Test
    fun deduplicatesSignalsWithinWindowAndAllowsNextAlarm() {
        val captured = mutableListOf<AlarmEventKind>()
        GoogleClockAlarmMonitor.onAlarmEvent = { kind, _, _ -> captured.add(kind) }

        assertTrue(GoogleClockAlarmMonitor.emitIfFresh(AlarmEventKind.RINGING, "com.google.android.deskclock", "Morning", nowMs = 10_000L))
        assertFalse(GoogleClockAlarmMonitor.emitIfFresh(AlarmEventKind.RINGING, "com.google.android.deskclock", "Morning", nowMs = 25_000L))
        assertTrue(GoogleClockAlarmMonitor.emitIfFresh(AlarmEventKind.DISMISSED, "com.google.android.deskclock", "Morning", nowMs = 26_000L))
        assertTrue(GoogleClockAlarmMonitor.emitIfFresh(AlarmEventKind.RINGING, "com.google.android.deskclock", "Morning", nowMs = 80_000L))
        assertEquals(listOf(AlarmEventKind.RINGING, AlarmEventKind.DISMISSED, AlarmEventKind.RINGING), captured)
    }
}
