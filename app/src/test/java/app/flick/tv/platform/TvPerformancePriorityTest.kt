// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.platform

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvPerformancePriorityTest {
    @Before
    fun setUp() {
        TvLowRamInteractionGuard.resetForTest()
    }

    @Test
    fun remainingQuietMsZeroWhenMemoryComfortable() {
        val wait = TvLowRamInteractionGuard.remainingQuietMs(
            nowMs = 1_500L,
            lastInteractMs = 1_000L,
            memConstrained = false,
            quietMs = 3_500L,
        )
        assertEquals(0L, wait)
    }

    @Test
    fun remainingQuietMsWaitsWhenMemoryTightAndRecentlyInteracted() {
        val wait = TvLowRamInteractionGuard.remainingQuietMs(
            nowMs = 2_000L,
            lastInteractMs = 1_000L,
            memConstrained = true,
            quietMs = 3_500L,
        )
        assertEquals(2_500L, wait)
    }

    @Test
    fun remainingQuietMsZeroAfterQuietWindowElapsed() {
        val wait = TvLowRamInteractionGuard.remainingQuietMs(
            nowMs = 5_000L,
            lastInteractMs = 1_000L,
            memConstrained = true,
            quietMs = 3_500L,
        )
        assertEquals(0L, wait)
    }

    @Test
    fun markUserInteractionClearsIdlePowerState() {
        TvIdlePowerController.setIdle(true)
        assertTrue(TvIdlePowerController.isIdle.value)

        TvLowRamInteractionGuard.markUserInteraction(nowMs = 4_200L)
        assertFalse(TvIdlePowerController.isIdle.value)
    }

    @Test
    fun awaitActiveSuspendsWhileIdleAndResumesOnWake() = runTest {
        TvIdlePowerController.setIdle(true)
        var resumed = false
        val job = async {
            TvIdlePowerController.awaitActive()
            resumed = true
        }
        delay(50L)
        assertFalse(resumed)

        TvIdlePowerController.markActive()
        job.await()
        assertTrue(resumed)
    }

    @Test
    fun resolveThresholdsComputesTwoStageIdleTimings() {
        val def = TvIdlePowerController.resolveThresholds(60)
        assertEquals(60, def.softChromeFadeSec)
        assertEquals(120, def.deepPowerDimSec)

        val disabledFallback = TvIdlePowerController.resolveThresholds(0)
        assertEquals(60, disabledFallback.softChromeFadeSec)
        assertEquals(120, disabledFallback.deepPowerDimSec)

        val customShort = TvIdlePowerController.resolveThresholds(30)
        assertEquals(30, customShort.softChromeFadeSec)
        assertEquals(90, customShort.deepPowerDimSec)

        val clampedMax = TvIdlePowerController.resolveThresholds(240)
        assertEquals(240, clampedMax.softChromeFadeSec)
        assertEquals(300, clampedMax.deepPowerDimSec)
    }

    @Test
    fun awaitIdleWindowReturnsImmediatelyWhenNotConstrained() = runTest {
        TvLowRamInteractionGuard.markUserInteraction(nowMs = 1_000L)
        TvLowRamInteractionGuard.awaitIdleWindow(
            context = null,
            quietMs = 3_500L,
            clock = { 1_200L },
            constrainedCheck = { false },
        )
    }
}
