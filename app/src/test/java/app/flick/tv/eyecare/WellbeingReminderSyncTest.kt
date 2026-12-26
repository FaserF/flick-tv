// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingReminderSyncTest {

    @Test
    fun persistenceRoundTripsCooldownSnoozeAndElapsedAcrossRestarts() {
        var stored: String? = null
        val sync1 = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
            persistJson = { stored = it },
            loadJson = { stored },
        )

        val nowMs = 1_000_000L
        val due = sync1.evaluateTick(deltaMinutes = 65, nowMs = nowMs, suppression = PresenceSuppression(), isGerman = true)
        assertEquals(1, due.size)
        assertEquals("wellbeing_stand_up", due.first().id)

        sync1.acknowledge(WellbeingKind.STAND_UP, minCooldownMinutes = 30, nowMs = nowMs)
        sync1.snooze(WellbeingKind.EYE_CARE_20_20_20, snoozeMinutes = 5, nowMs = nowMs)

        // Recreate instance simulating process restart (within active session)
        val sync2 = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
            persistJson = { stored = it },
            loadJson = { stored },
        )
        val snap = sync2.snapshotJson().getJSONArray("reminders")
        val standUp = (0 until snap.length()).map(snap::getJSONObject).first { it.getString("kind") == "stand_up" }
        assertEquals(0, standUp.getInt("elapsed_min"))
        assertEquals(nowMs + 30L * 60_000L, standUp.getLong("cooldown_until_ms"))

        // Still suppressed 10 minutes after Hold-to-Dismiss
        val retriggered = sync2.evaluateTick(
            deltaMinutes = 65,
            nowMs = nowMs + 10L * 60_000L,
            suppression = PresenceSuppression(),
            isGerman = true,
        )
        assertTrue(retriggered.none { it.id == "wellbeing_stand_up" })
    }

    @Test
    fun tvDefaultsUseLongMovieIntervalsAndDisable202020() {
        val staleOldTvJson = """
            {"last_interactive_ms": 1000, "reminders": [
                {"kind": "eye_care_20_20_20", "enabled": true, "interval_min": 20, "elapsed_min": 32},
                {"kind": "stand_up", "enabled": true, "interval_min": 50, "elapsed_min": 40},
                {"kind": "hydration_stretch", "enabled": true, "interval_min": 75, "elapsed_min": 35}
            ]}
        """.trimIndent()
        val tvSync = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
            loadJson = { staleOldTvJson },
            isTv = true,
        )
        val snap = tvSync.snapshotJson().getJSONArray("reminders")
        val byKind = (0 until snap.length()).map(snap::getJSONObject).associateBy { it.getString("kind") }
        // Stale elapsed_min reset after standby AND migrated to TV-friendly intervals
        assertEquals(false, byKind.getValue("eye_care_20_20_20").getBoolean("enabled"))
        assertEquals(0, byKind.getValue("eye_care_20_20_20").getInt("elapsed_min"))
        assertEquals(120, byKind.getValue("stand_up").getInt("interval_min"))
        assertEquals(0, byKind.getValue("stand_up").getInt("elapsed_min"))
        assertEquals(120, byKind.getValue("hydration_stretch").getInt("interval_min"))
        assertEquals(0, byKind.getValue("hydration_stretch").getInt("elapsed_min"))
    }

    @Test
    fun concurrentDueRemindersDoNotAdvanceLastPromptForDeferredKinds() {
        val sync = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
        )
        val t0 = 2_000_000L
        // Advance 95 min so all 3 phone reminders (45m, 60m, 90m) are due simultaneously
        val firstBatch = sync.evaluateTick(deltaMinutes = 95, nowMs = t0, suppression = PresenceSuppression(), isGerman = true)
        assertEquals(1, firstBatch.size)
        assertEquals("wellbeing_stand_up", firstBatch.first().id)

        val snap = sync.snapshotJson().getJSONArray("reminders")
        val byKind = (0 until snap.length()).map(snap::getJSONObject).associateBy { it.getString("kind") }
        assertEquals(t0, byKind.getValue("stand_up").getLong("last_prompt_ms"))
        assertEquals(0L, byKind.getValue("eye_care_20_20_20").getLong("last_prompt_ms"))
        assertEquals(0L, byKind.getValue("hydration_stretch").getLong("last_prompt_ms"))
    }
}
