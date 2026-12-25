// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationActionExecutor
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationEngine
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationVariableStore
import de.faserf.automation.InMemoryAutomationStore
import de.faserf.automation.MediaLifecycleKind
import de.faserf.automation.TriggerSpec
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationMediaBridgeTest {

    @After
    fun tearDown() {
        AutomationMediaExecutor.commandListener = null
    }

    @Test
    fun dispatchesAllFiveMediaActionsAndUpdatesVariables() {
        val vars = AutomationVariableStore(InMemoryAutomationStore())
        vars.set("TARGET_ROOM", "Living Room TV")
        val captured = mutableListOf<MediaAutomationCommand>()
        AutomationMediaExecutor.commandListener = { captured.add(it) }

        val playRes = AutomationMediaExecutor.execute(
            ctx = null,
            action = ActionSpec.PlayMediaTarget("radio://morning", "audio", "%TARGET_ROOM"),
            vars = vars,
        )
        assertTrue(playRes.succeeded)
        assertEquals("radio://morning -> Living Room TV", playRes.detail)
        assertEquals("radio://morning", vars.get("MEDIA_LAST_URI"))

        val avRes = AutomationMediaExecutor.execute(
            ctx = null,
            action = ActionSpec.SwitchAudioVideoMode("pip"),
            vars = vars,
        )
        assertTrue(avRes.succeeded)
        assertEquals("pip", vars.get("MEDIA_AV_MODE"))

        val eqRes = AutomationMediaExecutor.execute(
            ctx = null,
            action = ActionSpec.SetAudioEqProfile("cinema"),
            vars = vars,
        )
        assertTrue(eqRes.succeeded)
        assertEquals("cinema", vars.get("AUDIO_EQ_PROFILE"))

        val ambiRes = AutomationMediaExecutor.execute(
            ctx = null,
            action = ActionSpec.SwitchAmbilightPreset("cinema"),
            vars = vars,
        )
        assertTrue(ambiRes.succeeded)
        assertEquals("cinema", vars.get("AMBILIGHT_PRESET"))

        val castRes = AutomationMediaExecutor.execute(
            ctx = null,
            action = ActionSpec.TransferCastPlayback("%TARGET_ROOM"),
            vars = vars,
        )
        assertTrue(castRes.succeeded)
        assertEquals("Living Room TV", vars.get("CAST_TARGET"))

        assertEquals(5, captured.size)
        assertEquals(MediaAutomationCommand.PlayMedia("radio://morning", "audio", "Living Room TV"), captured[0])
        assertEquals(MediaAutomationCommand.SwitchAvMode("pip"), captured[1])
        assertEquals(MediaAutomationCommand.SetEqProfile("cinema"), captured[2])
        assertEquals(MediaAutomationCommand.SwitchAmbilight("cinema"), captured[3])
        assertEquals(MediaAutomationCommand.TransferCast("Living Room TV"), captured[4])
    }

    @Test
    fun rejectsBlankAndUnsupportedMediaActionInputs() {
        val vars = AutomationVariableStore(InMemoryAutomationStore())
        assertFalse(AutomationMediaExecutor.execute(null, ActionSpec.PlayMediaTarget(""), vars).succeeded)
        assertFalse(AutomationMediaExecutor.execute(null, ActionSpec.SwitchAudioVideoMode("invalid"), vars).succeeded)
        assertFalse(AutomationMediaExecutor.execute(null, ActionSpec.SetAudioEqProfile("  "), vars).succeeded)
        assertFalse(AutomationMediaExecutor.execute(null, ActionSpec.SwitchAmbilightPreset(""), vars).succeeded)
        assertFalse(AutomationMediaExecutor.execute(null, ActionSpec.TransferCastPlayback(""), vars).succeeded)
    }

    @Test
    fun mediaTriggerEventBuildersFireMatchingEngineRules() = runTest {
        val vars = AutomationVariableStore(InMemoryAutomationStore())
        val captured = mutableListOf<MediaAutomationCommand>()
        AutomationMediaExecutor.commandListener = { captured.add(it) }

        val engine = AutomationEngine(
            scope = this,
            executor = AutomationActionExecutor { _, action ->
                AutomationMediaExecutor.execute(null, action, vars)
            },
            variables = vars,
        )
        engine.setRules(
            listOf(
                AutomationRule(
                    id = "r_play",
                    name = "Movie Start",
                    domain = AutomationDomain.LAUNCHER,
                    enabled = true,
                    triggers = listOf(TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, "video")),
                    actions = listOf(ActionSpec.SwitchAmbilightPreset("cinema")),
                ),
                AutomationRule(
                    id = "r_sb",
                    name = "Sponsor Skip",
                    domain = AutomationDomain.LAUNCHER,
                    enabled = true,
                    triggers = listOf(TriggerSpec.SponsorBlockTriggered("sponsor")),
                    actions = listOf(ActionSpec.SetAudioEqProfile("voice")),
                ),
                AutomationRule(
                    id = "r_sleep",
                    name = "Sleep Shutdown",
                    domain = AutomationDomain.LAUNCHER,
                    enabled = true,
                    triggers = listOf(TriggerSpec.SleepTimerFinished),
                    actions = listOf(ActionSpec.SwitchAmbilightPreset("off")),
                ),
                AutomationRule(
                    id = "r_cast",
                    name = "Cast Connected",
                    domain = AutomationDomain.LAUNCHER,
                    enabled = true,
                    triggers = listOf(TriggerSpec.CastSessionChanged(connected = true, targetName = "TV")),
                    actions = listOf(ActionSpec.TransferCastPlayback("Living Room TV")),
                ),
            ),
        )

        val ev1 = AutomationMediaExecutor.buildMediaLifecycleEvent(MediaLifecycleKind.STARTED, "video", true, "HOME", "MON", 20)
        val ev2 = AutomationMediaExecutor.buildSponsorBlockEvent("sponsor", true, "HOME", "MON", 20)
        val ev3 = AutomationMediaExecutor.buildSleepTimerFinishedEvent(true, "HOME", "MON", 23)
        val ev4 = AutomationMediaExecutor.buildCastSessionChangedEvent(true, "Living Room TV", true, "HOME", "MON", 21)

        assertEquals(1, engine.evaluate(ev1).size)
        assertEquals(1, engine.evaluate(ev2).size)
        assertEquals(1, engine.evaluate(ev3).size)
        assertEquals(1, engine.evaluate(ev4).size)

        assertEquals(
            listOf(
                MediaAutomationCommand.SwitchAmbilight("cinema"),
                MediaAutomationCommand.SetEqProfile("voice"),
                MediaAutomationCommand.SwitchAmbilight("off"),
                MediaAutomationCommand.TransferCast("Living Room TV"),
            ),
            captured,
        )
    }
}
