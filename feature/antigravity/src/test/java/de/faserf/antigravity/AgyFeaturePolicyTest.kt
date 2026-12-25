// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import de.faserf.agy.model.AgyPaseoWorker
import org.junit.Assert.assertEquals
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

    @Test
    fun backendSourceLabelReflectsHybridHaHubAndOfflineStates() {
        assertEquals("hybrid", AgyFeatureController.backendSourceLabel(haOk = true, hubOk = true))
        assertEquals("ha", AgyFeatureController.backendSourceLabel(haOk = true, hubOk = false))
        assertEquals("hub", AgyFeatureController.backendSourceLabel(haOk = false, hubOk = true))
        assertEquals("offline", AgyFeatureController.backendSourceLabel(haOk = false, hubOk = false))
    }

    @Test
    fun uiStateStoresPaseoWorkersAndBackendSource() {
        val worker = AgyPaseoWorker(id = "w1", title = "Audit UI", status = "running", node = "dell")
        val state = AgyUiState(paseoWorkers = listOf(worker), hubConnected = true, backendSource = "hybrid")
        assertEquals(1, state.paseoWorkers.size)
        assertEquals("hybrid", state.backendSource)
        assertTrue(state.hubConnected)
    }
}
