// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyFeaturePolicyTest {
    @Test
    fun cinemaDndSuppressesProactiveToasts() {
        assertTrue(AgyFeatureController.shouldEmitProactiveToast(alertsEnabled = true, cinemaOrVideoPlaying = false))
        assertFalse(AgyFeatureController.shouldEmitProactiveToast(alertsEnabled = true, cinemaOrVideoPlaying = true))
        assertFalse(AgyFeatureController.shouldEmitProactiveToast(alertsEnabled = false, cinemaOrVideoPlaying = false))
    }
}
