// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupWizardFlowTest {
    @Test
    fun `shouldShowSetupOnLaunch always returns true until completed unless skipped or e2e`() {
        assertTrue(shouldShowSetupOnLaunch(setupCompleted = false, skipForE2e = false, sessionSkipped = false))
        assertFalse(shouldShowSetupOnLaunch(setupCompleted = true, skipForE2e = false, sessionSkipped = false))
        assertFalse(shouldShowSetupOnLaunch(setupCompleted = false, skipForE2e = true, sessionSkipped = false))
        assertFalse(shouldShowSetupOnLaunch(setupCompleted = false, skipForE2e = false, sessionSkipped = true))
    }

    @Test
    fun `parseSetupStep handles case insensitivity and rejects invalid values`() {
        assertEquals(SetupStep.WELCOME, parseSetupStep("welcome"))
        assertEquals(SetupStep.PRESET, parseSetupStep("preset"))
        assertEquals(SetupStep.PERMISSIONS, parseSetupStep("  PERMISSIONS  "))
        assertEquals(SetupStep.PAIR_HUB, parseSetupStep("Pair_Hub"))
        assertEquals(SetupStep.READY, parseSetupStep("READY"))
        assertNull(parseSetupStep(""))
        assertNull(parseSetupStep(null))
        assertNull(parseSetupStep("unknown_step"))
    }

    @Test
    fun `minimal standalone offers direct skip from pair hub to ready`() {
        assertTrue(shouldOfferDirectReadySkip(de.faserf.common.LauncherPreset.MINIMAL_STANDALONE.id))
        assertFalse(shouldOfferDirectReadySkip(de.faserf.common.LauncherPreset.DEFAULT.id))
        assertFalse(shouldOfferDirectReadySkip(de.faserf.common.LauncherPreset.FASERF_DEFAULT.id))
    }
}
