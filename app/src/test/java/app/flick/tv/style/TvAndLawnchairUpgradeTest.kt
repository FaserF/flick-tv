// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.media.tv.TvInputManager
import app.flick.tv.home.TvInputItem
import app.flick.tv.home.filterConnectedTvInputs
import app.flick.tv.home.resolveEffectiveOrderedRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAndLawnchairUpgradeTest {

    @Test
    fun tvInputsAlwaysPlacedAtVeryBottom() {
        val rows = listOf("smart_feed", "your_apps", "tv_inputs", "continue_watching", "channels")
        val resolved = resolveEffectiveOrderedRows(rows, emptySet(), hasTvInputs = true)
        assertEquals("tv_inputs", resolved.last())
        assertEquals("smart_feed", resolved.first())

        val inserted = resolveEffectiveOrderedRows(listOf("your_apps", "continue_watching"), emptySet(), hasTvInputs = true)
        assertEquals(listOf("your_apps", "continue_watching", "tv_inputs"), inserted)
    }

    @Test
    fun tvInputsFilterIncludesConnectedAndStandbyHdmiSortedFirst() {
        val items = listOf(
            TvInputItem("tuner", "Live TV", TvInputManager.INPUT_STATE_CONNECTED, isTuner = true, isPassthrough = false),
            TvInputItem("hdmi2", "HDMI 2", TvInputManager.INPUT_STATE_CONNECTED_STANDBY),
            TvInputItem("hdmi1", "HDMI 1", TvInputManager.INPUT_STATE_CONNECTED),
            TvInputItem("hdmi3", "HDMI 3", TvInputManager.INPUT_STATE_DISCONNECTED),
        )
        val filtered = filterConnectedTvInputs(items)
        assertEquals(listOf("hdmi1", "hdmi2", "tuner"), filtered.map { it.id })
        assertTrue(filtered.none { it.id == "hdmi3" })
    }
}
