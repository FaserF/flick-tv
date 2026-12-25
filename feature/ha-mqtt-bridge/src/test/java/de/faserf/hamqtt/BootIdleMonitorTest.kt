// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.TriggerSpec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BootIdleMonitorTest {
    private fun idleRule(
        id: String = "r1",
        enabled: Boolean = true,
        idleSeconds: Int = 120,
        onBoot: Boolean = true,
        onWake: Boolean = true,
    ) = AutomationRule(
        id = id,
        name = "Idle Music",
        domain = AutomationDomain.LAUNCHER,
        enabled = enabled,
        triggers = listOf(TriggerSpec.BootOrWakeIdle(idleSeconds, onBoot, onWake)),
    )

    @Test
    fun firesWhenIdleDurationElapsed() = runTest {
        var fired: Pair<String, Int>? = null
        val count = BootIdleMonitor.arm("boot", listOf(idleRule(idleSeconds = 10)), this) { k, s ->
            fired = k to s
        }
        assertEquals(1, count)
        advanceTimeBy(9_999L)
        runCurrent()
        assertEquals(null, fired)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("boot" to 10, fired)
    }

    @Test
    fun cancelsOnUserInteraction() = runTest {
        var fired = false
        BootIdleMonitor.arm("wake", listOf(idleRule(idleSeconds = 10)), this) { _, _ ->
            fired = true
        }
        assertTrue(BootIdleMonitor.hasPendingTimers())
        BootIdleMonitor.recordInteraction("key:23")
        assertFalse(BootIdleMonitor.hasPendingTimers())

        advanceTimeBy(20_000L)
        runCurrent()
        assertFalse(fired)
    }

    @Test
    fun ignoresDisabledRules() = runTest {
        val count = BootIdleMonitor.arm("boot", listOf(idleRule(enabled = false)), this) { _, _ -> }
        assertEquals(0, count)
        assertFalse(BootIdleMonitor.hasPendingTimers())
    }
}
