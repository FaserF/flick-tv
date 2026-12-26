// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TclTvLocalControllerTest {
    @Test
    fun resolvesVerifiedTclAudioOutputBitmasks() {
        assertEquals(10, TclTvProtocol.outputFromKey("speaker_and_headphone")?.vendorValue)
        assertEquals("hdmi_arc", TclTvProtocol.outputFromVendorValue(16)?.id)
        assertEquals("hdmi_arc", TclTvProtocol.outputFromKey("earc")?.id)
        assertEquals("spdif", TclTvProtocol.outputFromKey("optical")?.id)
        assertEquals("bluetooth", TclTvProtocol.outputFromKey("bt")?.id)
        assertEquals("auto", TclTvProtocol.outputFromKey("1")?.id)
        assertNull(TclTvProtocol.outputFromKey("invalid;whoami"))
    }

    @Test
    fun mapsTclSettingsSectionsToNativeTargets() {
        val pic = TclTvProtocol.sectionTarget("picture")
        assertEquals("com.tcl.settings", pic.second)
        assertEquals("com.tcl.settings.PictureActivity", pic.third)

        val main = TclTvProtocol.sectionTarget("main")
        assertEquals("com.tcl.settings.action.QUICKSETTINGS", main.first)
        assertEquals("com.tcl.settings.MainActivity", main.third)

        val live = TclTvProtocol.sectionTarget("live_tv")
        assertEquals("com.tcl.tv", live.second)
        assertTrue(live.third.endsWith("TVActivity"))
    }

    @Test
    fun optimizerExposesAllSupportedOutputLabels() {
        val ids = TclTvProtocol.audioOutputOptions.map { it.id }.toSet()
        assertTrue("auto" in ids && "speaker" in ids && "hdmi_arc" in ids && "spdif" in ids)
        assertEquals(8, ids.size)
    }
}
