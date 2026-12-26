// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.updater.UpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherOtaPolicyRulesTest {
    @Test
    fun defaultsAreStableAnd24Hours() {
        assertEquals("stable", LauncherOtaPolicyRules.DEFAULT_CHANNEL)
        assertEquals(24, LauncherOtaPolicyRules.DEFAULT_INTERVAL_HOURS)
        assertEquals(UpdateChannel.STABLE, LauncherOtaPolicyRules.normalizeChannel(null))
        assertEquals(UpdateChannel.BETA, LauncherOtaPolicyRules.normalizeChannel("rc"))
        assertEquals(UpdateChannel.DEV, LauncherOtaPolicyRules.normalizeChannel("nightly"))
    }

    @Test
    fun switchingToDevAutoSelectsFourHours() {
        assertEquals(
            4,
            LauncherOtaPolicyRules.effectiveIntervalForChannelChange(
                previous = UpdateChannel.STABLE,
                next = UpdateChannel.DEV,
                currentIntervalHours = 24,
            ),
        )
        assertEquals(
            6,
            LauncherOtaPolicyRules.effectiveIntervalForChannelChange(
                previous = UpdateChannel.STABLE,
                next = UpdateChannel.DEV,
                currentIntervalHours = 24,
                explicitIntervalHours = 6,
            ),
        )
        assertEquals(
            12,
            LauncherOtaPolicyRules.effectiveIntervalForChannelChange(
                previous = UpdateChannel.DEV,
                next = UpdateChannel.STABLE,
                currentIntervalHours = 12,
            ),
        )
    }

    @Test
    fun skipAndSnoozeWorkCorrectly() {
        assertTrue(LauncherOtaPolicyRules.shouldSkipVersion("v2.0.0", "2.0.0", 0L, 100L))
        assertTrue(LauncherOtaPolicyRules.shouldSkipVersion("v2.0.0", null, 5_000L, 100L))
        assertFalse(LauncherOtaPolicyRules.shouldSkipVersion("v2.0.0", "1.9.0", 50L, 100L))
    }
}
