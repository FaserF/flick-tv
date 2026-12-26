// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvOsSettingsIndexTest {
    @Test
    fun androidTvAndTclCatalogsContainUniqueIdsAndTargets() {
        val all = TvOsSettingsIndex.androidTvEntries +
            TvOsSettingsIndex.tclAndroidTvEntries +
            TvOsSettingsIndex.tclTvEntries
        assertEquals(all.size, all.map { it.id }.distinct().size)
        for (spec in all) {
            assertTrue("Blank title on ${spec.id}", spec.title.isNotBlank())
            assertTrue(
                "No target action/component/package on ${spec.id}",
                spec.actions.isNotEmpty() || (!spec.componentPkg.isNullOrBlank() && !spec.componentCls.isNullOrBlank()) || !spec.launchPackage.isNullOrBlank(),
            )
        }
    }

    @Test
    fun includesTclAndroidTvAndLiveTvSpecificEntries() {
        val tclAndroidIds = TvOsSettingsIndex.tclAndroidTvEntries.map { it.id }.toSet()
        assertTrue("tcl_quick" in tclAndroidIds)
        assertTrue("tcl_picture" in tclAndroidIds)
        assertTrue("tcl_bt_pair" in tclAndroidIds)
        assertTrue("tcl_guard" in tclAndroidIds)

        val tclTvIds = TvOsSettingsIndex.tclTvEntries.map { it.id }.toSet()
        assertTrue("tcl_tv_live" in tclTvIds)
        assertTrue("tcl_tv_autoscan" in tclTvIds)
        assertTrue("tcl_tv_timeshift" in tclTvIds)
    }

    @Test
    fun tclAudioOutputProtocolSupportsVerifiedBitmasks() {
        assertEquals(10, de.faserf.hamqtt.companion.TclTvProtocol.outputFromKey("speaker_and_headphone")?.vendorValue)
        assertEquals("hdmi_arc", de.faserf.hamqtt.companion.TclTvProtocol.outputFromVendorValue(16)?.id)
    }

    @Test
    fun pixelSpecialsGroupIsPresentWithFallbackChains() {
        val specials = PixelOsSettingsIndex.entriesForGroup("px_special")
        assertTrue(specials.isNotEmpty())
        assertTrue(specials.any { it.id == "px_sp_quick_tap" })
        assertTrue(specials.any { it.id == "px_sp_private_space" })
        assertTrue(specials.any { it.id == "px_sp_promoted" })
    }
}
