// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationHumanFormatter
import de.faserf.automation.AutomationLocale
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationStepDescriptors
import de.faserf.automation.ConditionSpec
import de.faserf.automation.MediaLifecycleKind
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.TriggerSpec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineStudioClientTest {

    @Test
    fun syncPayloadRoundTripsMediaTriggersAndActionsViaFleetCodec() {
        val mediaRule = AutomationRule(
            id = "cinema_night",
            name = "Cinema Night",
            domain = AutomationDomain.LAUNCHER,
            enabled = true,
            triggers = listOf(
                TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, "video"),
                TriggerSpec.CastSessionChanged(connected = true, targetName = "TV"),
            ),
            conditions = listOf(ConditionSpec.TimeWindow(19, 2)),
            actions = listOf(
                ActionSpec.SwitchAmbilightPreset("cinema"),
                ActionSpec.SetAudioEqProfile("cinema"),
                ActionSpec.PlayMediaTarget("radio://morning", "audio", "local"),
                ActionSpec.SwitchAudioVideoMode("video"),
                ActionSpec.TransferCastPlayback("Living Room TV"),
            ),
            tags = listOf("media", "cinema"),
        )

        val requestRaw = RoutineStudioClient.encodeSyncRequestJson(
            rules = listOf(mediaRule),
            deviceId = "tv_living",
            revision = 3L,
            timestampMs = 1_700_000_000_000L,
        )
        val reqObj = JSONObject(requestRaw)
        assertEquals("tv_living", reqObj.getString("device_id"))
        assertEquals(3L, reqObj.getLong("base_revision"))
        assertEquals(1, reqObj.getInt("rule_count"))

        val fakeServerResp = JSONObject()
            .put("ok", true)
            .put("revision", 4L)
            .put("device_id", "tv_living")
            .put("routines", reqObj.getJSONArray("routines"))
            .toString()

        val decoded = RoutineStudioClient.decodeSyncResponse(fakeServerResp)
        assertNotNull(decoded)
        assertEquals(4L, decoded!!.revision)
        assertEquals(1, decoded.rules.size)
        assertEquals(mediaRule.triggers, decoded.rules.first().triggers)
        assertEquals(mediaRule.actions, decoded.rules.first().actions)
    }

    @Test
    fun offlineGeneratorMatchesMediaAndCinemaPrompts() {
        val cinema = RoutineStudioClient.buildOfflineGeneratedRule("Starte meinen Kino Abend mit Ambilight und EQ")
        assertTrue(cinema.triggers.any { it is TriggerSpec.MediaPlaybackLifecycle })
        assertTrue(cinema.actions.any { it is ActionSpec.SwitchAmbilightPreset })
        assertTrue(cinema.actions.any { it is ActionSpec.SetAudioEqProfile })

        val sleep = RoutineStudioClient.buildOfflineGeneratedRule("When sleep timer finishes enable DND")
        assertTrue(sleep.triggers.any { it is TriggerSpec.SleepTimerFinished })
        assertTrue(sleep.actions.any { it is ActionSpec.AudioVolumeDnd })
    }

    @Test
    fun stepEditorsAndDescriptorsNeverExposeKotlinToStringDumps() {
        val editedTrigger = applyTriggerEdits(
            TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, "video"),
            mapOf("kind" to "PAUSED", "sourceFilter" to "music"),
        ) as TriggerSpec.MediaPlaybackLifecycle
        assertEquals(MediaLifecycleKind.PAUSED, editedTrigger.kind)
        assertEquals("music", editedTrigger.sourceFilter)

        val editedAction = applyActionEdits(
            ActionSpec.SwitchAmbilightPreset("cinema"),
            mapOf("preset" to "music"),
        ) as ActionSpec.SwitchAmbilightPreset
        assertEquals("music", editedAction.preset)

        val editedCond = applyConditionEdits(
            ConditionSpec.TimeWindow(19, 2),
            mapOf("startHour" to "20", "endHour" to "6"),
        ) as ConditionSpec.TimeWindow
        assertEquals(20, editedCond.startHour)
        assertEquals(6, editedCond.endHour)

        for (preset in SmartAutomationPresets.all()) {
            val summary = AutomationHumanFormatter.formatRuleSummary(preset, AutomationLocale.EN)
            assertFalse("Summary leaked raw spec class: $summary", summary.contains("TriggerSpec.") || summary.contains("ActionSpec."))
            preset.triggers.forEach { t ->
                val d = AutomationStepDescriptors.describe(t, "en")
                assertTrue(d.title.isNotBlank())
                assertFalse(d.subtitle.contains("TriggerSpec"))
            }
            preset.actions.forEach { a ->
                val d = AutomationStepDescriptors.describe(a, "en")
                assertTrue(d.title.isNotBlank())
                assertFalse(d.subtitle.contains("ActionSpec"))
            }
        }
    }

    @Test
    fun categoryFilterSeparatesMediaPresetsCleanly() {
        val all = SmartAutomationPresets.all()
        val media = RoutineStudioClient.filterRulesByCategory(all, "media")
        assertTrue("Expected >= 5 media presets", media.size >= 5)
    }
}
