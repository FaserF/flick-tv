package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupWizardModelsTest {
    @Test fun stepNavigationWalksForwardAndBackWithoutEscaping() {
        assertEquals(SetupStep.PRESET, resolveNextSetupStep(SetupStep.WELCOME))
        assertEquals(SetupStep.PERMISSIONS, resolveNextSetupStep(SetupStep.PRESET))
        assertEquals(SetupStep.PAIR_HUB, resolveNextSetupStep(SetupStep.PERMISSIONS))
        assertEquals(SetupStep.READY, resolveNextSetupStep(SetupStep.PAIR_HUB))
        assertEquals(SetupStep.READY, resolveNextSetupStep(SetupStep.READY))

        assertEquals(SetupStep.WELCOME, resolveBackSetupStep(SetupStep.WELCOME))
        assertEquals(SetupStep.WELCOME, resolveBackSetupStep(SetupStep.PRESET))
        assertEquals(SetupStep.PRESET, resolveBackSetupStep(SetupStep.PERMISSIONS))
        assertEquals(SetupStep.PERMISSIONS, resolveBackSetupStep(SetupStep.PAIR_HUB))
        assertEquals(SetupStep.PAIR_HUB, resolveBackSetupStep(SetupStep.READY))
    }

    @Test fun computeSetupProgressSeparatesEssentialAndOptional() {
        val items = listOf(
            SetupPermissionItem(SetupPermissionId.DEFAULT_HOME, "Home", "Home", "r", "r", isEssential = true, granted = true),
            SetupPermissionItem(SetupPermissionId.POST_NOTIFICATIONS, "Notif", "Notif", "r", "r", isEssential = true, granted = false),
            SetupPermissionItem(SetupPermissionId.OVERLAY, "Overlay", "Overlay", "r", "r", isEssential = false, granted = true),
        )
        val p = computeSetupProgress(items)
        assertEquals(1, p.essentialGranted)
        assertEquals(2, p.essentialTotal)
        assertEquals(1, p.optionalGranted)
        assertEquals(1, p.optionalTotal)
        assertFalse(p.allEssentialGranted)

        val allOk = computeSetupProgress(items.map { it.copy(granted = true) })
        assertTrue(allOk.allEssentialGranted)
        assertEquals(3, allOk.totalGranted)
        assertEquals(3, allOk.totalCount)
    }
}
