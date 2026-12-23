package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceCopyTest {
    @Test
    fun tvCopyUsesScanAndPressOk() {
        assertEquals("Scan to open Home Assistant", DeviceCopy.openTarget(false, "Home Assistant"))
        assertEquals("Scan to inspect Home Assistant", DeviceCopy.inspectTarget(false, "Home Assistant"))
        assertEquals("Press OK to cycle presets", DeviceCopy.action(false, "cycle presets"))
        assertEquals("Scan to open", DeviceCopy.qrActionLabel(false))
        assertEquals("Scan to connect Home Assistant", DeviceCopy.connectPrompt(false, "Home Assistant"))
    }

    @Test
    fun phoneCopyUsesClick() {
        assertEquals("Click to open Home Assistant", DeviceCopy.openTarget(true, "Home Assistant"))
        assertEquals("Click to inspect Home Assistant", DeviceCopy.inspectTarget(true, "Home Assistant"))
        assertEquals("Click to cycle presets", DeviceCopy.action(true, "cycle presets"))
        assertEquals("Click to open", DeviceCopy.qrActionLabel(true))
        assertEquals("Click to connect Home Assistant", DeviceCopy.connectPrompt(true, "Home Assistant"))
    }
}
