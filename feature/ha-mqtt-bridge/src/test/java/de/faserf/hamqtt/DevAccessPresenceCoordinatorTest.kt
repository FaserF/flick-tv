// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.ActionSpec
import de.faserf.automation.DeviceSettingNamespace
import de.faserf.automation.TriggerSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DevAccessPresenceCoordinatorTest {
    @Before
    fun setUp() {
        DevAccessPresenceCoordinator.resetForTests()
        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = false)
    }

    @Test
    fun tailscaleCgnatRangeMatchesCorrectly() {
        assertTrue(HomePresenceMonitor.isTailscaleCgnatAddress("100.64.10.20"))
        assertTrue(HomePresenceMonitor.isTailscaleCgnatAddress("100.127.255.254"))
        assertFalse(HomePresenceMonitor.isTailscaleCgnatAddress("100.63.255.255"))
        assertFalse(HomePresenceMonitor.isTailscaleCgnatAddress("100.128.0.1"))
        assertFalse(HomePresenceMonitor.isTailscaleCgnatAddress("192.0.2.50"))
        assertFalse(HomePresenceMonitor.isTailscaleCgnatAddress(""))
    }

    @Test
    fun dispatchesOnOnceForHomeOrTailnetAndDebouncesOff() = runBlocking {
        val dispatched = mutableListOf<String>()
        val emit: (String) -> Unit = { dispatched.add(it) }

        HomePresenceMonitor.setStateForTests(atHome = true, tailnetActive = false)
        DevAccessPresenceCoordinator.onPresenceStateChanged(true, false, this, emit, cooldownMs = 150L)
        assertEquals(listOf(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON), dispatched)

        // Switching from Home to Tailnet should stay ON without re-dispatching
        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = true)
        DevAccessPresenceCoordinator.onPresenceStateChanged(false, true, this, emit, cooldownMs = 150L)
        assertEquals(listOf(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON), dispatched)

        // Brief drop below cooldown should NOT dispatch OFF
        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = false)
        DevAccessPresenceCoordinator.onPresenceStateChanged(false, false, this, emit, cooldownMs = 150L)
        delay(50L)
        assertEquals(listOf(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON), dispatched)

        // Recover before cooldown expires cancels OFF
        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = true)
        DevAccessPresenceCoordinator.onPresenceStateChanged(false, true, this, emit, cooldownMs = 150L)
        delay(180L)
        assertEquals(listOf(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON), dispatched)

        // Sustained away + no Tailnet dispatches OFF after cooldown
        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = false)
        DevAccessPresenceCoordinator.onPresenceStateChanged(false, false, this, emit, cooldownMs = 80L)
        delay(150L)
        assertEquals(
            listOf(
                DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON,
                DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_OFF,
            ),
            dispatched,
        )
    }

    @Test
    fun selfAdbProtectionPreventsOffWhenLocalAdbOrShizukuIsActive() = runBlocking {
        val dispatched = mutableListOf<String>()
        val emit: (String) -> Unit = { dispatched.add(it) }

        HomePresenceMonitor.setStateForTests(atHome = false, tailnetActive = false)
        DevAccessPresenceCoordinator.onPresenceStateChanged(
            atHome = false,
            tailnetActive = false,
            scope = this,
            dispatch = emit,
            cooldownMs = 0L,
            localAdbEnabled = true,
            shizukuActive = false,
        )
        assertTrue(dispatched.isEmpty())

        DevAccessPresenceCoordinator.onPresenceStateChanged(
            atHome = false,
            tailnetActive = false,
            scope = this,
            dispatch = emit,
            cooldownMs = 0L,
            localAdbEnabled = false,
            shizukuActive = true,
        )
        assertTrue(dispatched.isEmpty())

        DevAccessPresenceCoordinator.onPresenceStateChanged(
            atHome = false,
            tailnetActive = false,
            scope = this,
            dispatch = emit,
            cooldownMs = 0L,
            localAdbEnabled = false,
            shizukuActive = false,
        )
        assertEquals(listOf(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_OFF), dispatched)
    }

    @Test
    fun defaultRulesAreDisabledOneShotGlobalSettingsRules() {
        val rules = DevAccessPresenceCoordinator.buildDefaultRules()
        assertEquals(2, rules.size)
        val onRule = rules.first { it.id == DevAccessPresenceCoordinator.RULE_ID_DEV_OPTIONS_ON }
        val offRule = rules.first { it.id == DevAccessPresenceCoordinator.RULE_ID_DEV_OPTIONS_OFF }
        assertFalse(onRule.enabled)
        assertFalse(offRule.enabled)
        assertTrue(onRule.exitActions.isEmpty())
        assertTrue(offRule.exitActions.isEmpty())
        assertEquals(
            listOf(TriggerSpec.CustomBroadcastReceived(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON)),
            onRule.triggers,
        )
        assertEquals(
            listOf(
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "development_settings_enabled", "1"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_enabled", "1"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_wifi_enabled", "1"),
            ),
            onRule.actions,
        )
        assertEquals(
            listOf(
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_wifi_enabled", "0"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "adb_enabled", "0"),
                ActionSpec.SystemSettingWrite(DeviceSettingNamespace.GLOBAL, "development_settings_enabled", "0"),
            ),
            offRule.actions,
        )
    }
}
