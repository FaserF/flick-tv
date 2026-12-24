// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.media.tv.TvInputManager
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import de.faserf.common.SmartFeedCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlickFocusRegistryTest {
    private val sampleApps = listOf(
        AppEntry("com.example.one", "One", null),
        AppEntry("com.example.two", "Two", null),
    )
    private val sampleContinue = listOf(
        ContinueItem(1L, "com.example.one", "Show A", null, "intent://a"),
    )

    @Test fun visibleRowsInsertTvInputsAfterYourAppsWhenConnected() {
        val visible = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "continue_watching", "smart_feed"),
            hiddenRows = emptySet(),
            child = false,
            showContinue = true,
            hasSmartFeed = true,
            hasContinue = true,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps", "tv_inputs", "continue_watching", "smart_feed"), visible)
    }

    @Test fun visibleRowsRespectHiddenTvInputsAndChildMode() {
        val hidden = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "tv_inputs", "continue_watching"),
            hiddenRows = setOf("tv_inputs"),
            child = false,
            showContinue = true,
            hasSmartFeed = false,
            hasContinue = true,
            hasJellyfinRecs = false,
            hasSeerrTrending = false,
            hasVideoSubs = false,
            hasVideoRecs = false,
            hasChannels = false,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps", "continue_watching"), hidden)

        val childRows = computeVisibleHomeRowKeys(
            orderedRows = listOf("your_apps", "continue_watching", "smart_feed"),
            hiddenRows = emptySet(),
            child = true,
            showContinue = true,
            hasSmartFeed = true,
            hasContinue = true,
            hasJellyfinRecs = true,
            hasSeerrTrending = true,
            hasVideoSubs = true,
            hasVideoRecs = true,
            hasChannels = true,
            hasTvInputs = true,
        )
        assertEquals(listOf("your_apps"), childRows)
    }

    @Test fun upwardFocusStepsStrictlyOneRowUpAndRemembersLastFocusedKey() {
        val visible = listOf("your_apps", "tv_inputs", "continue_watching", "jellyfin_recs")
        val lastByRow = mapOf(
            "your_apps" to "app:com.example.two",
            "tv_inputs" to "tv_input:hdmi2",
        )
        val fromContinue = resolveUpwardRowFocusTarget("continue_watching", visible, lastByRow) { row ->
            when (row) {
                "your_apps" -> "app:com.example.one"
                "tv_inputs" -> "tv_input:hdmi1"
                else -> null
            }
        }
        assertEquals(UpwardRowFocusTarget("tv_inputs", "tv_input:hdmi2"), fromContinue)

        val fromTvInputs = resolveUpwardRowFocusTarget("tv_inputs", visible, lastByRow) { row ->
            if (row == "your_apps") "app:com.example.one" else null
        }
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.two"), fromTvInputs)

        val fromTopRow = resolveUpwardRowFocusTarget("your_apps", visible, lastByRow) { "app:com.example.one" }
        assertNull(fromTopRow)
    }

    @Test fun upwardFocusFallsBackToRowStartKeyWhenRowNeverFocused() {
        val target = resolveUpwardRowFocusTarget(
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching"),
            lastFocusedKeyByRow = emptyMap(),
            rowStartKey = { row -> if (row == "your_apps") "app:com.example.one" else null },
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), target)
    }

    @Test fun topRowFromHeaderAlwaysTargetsRowZero() {
        val visible = listOf("your_apps", "continue_watching", "jellyfin_recs")
        val target = resolveTopRowFocusTarget(
            visibleRowKeys = visible,
            lastFocusedKeyByRow = mapOf("continue_watching" to "show:1", "jellyfin_recs" to "jfrec:99"),
            rowStartKey = { row -> if (row == "your_apps") "app:com.example.one" else null },
        )
        assertEquals(UpwardRowFocusTarget("your_apps", "app:com.example.one"), target)
    }

    @Test fun rowLazyColumnIndexAccountsForHeaderItems() {
        val visible = listOf("your_apps", "tv_inputs", "continue_watching")
        assertEquals(0, rowLazyColumnIndex("your_apps", visible, headerItemsCount = 0))
        assertEquals(2, rowLazyColumnIndex("your_apps", visible, headerItemsCount = 2))
        assertEquals(3, rowLazyColumnIndex("tv_inputs", visible, headerItemsCount = 2))
    }

    @Test fun validKeysIncludeTvInputsAndAllRows() {
        val keys = computeValidHomeFocusKeys(
            displayedApps = sampleApps,
            continueItems = sampleContinue,
            smartFeed = emptyList<SmartFeedCard>(),
            previewChannels = emptyList(),
            jellyfinRecs = emptyList(),
            seerrTrending = emptyList(),
            videoSubscriptions = emptyList(),
            videoRecommended = emptyList(),
            tvInputIds = listOf("hdmi1", "hdmi2"),
        )
        assertTrue("tv_input:hdmi1" in keys)
        assertTrue("tv_input:hdmi2" in keys)
        assertTrue("app:com.example.one" in keys)
        assertTrue("show:1" in keys)
        assertTrue("all-apps" in keys)
    }

    @Test fun filterConnectedTvInputsKeepsConnectedAndSortsHdmiFirst() {
        val inputs = listOf(
            TvInputItem("tuner", "Live TV", TvInputManager.INPUT_STATE_CONNECTED, isTuner = true, isPassthrough = false),
            TvInputItem("hdmi3", "HDMI 3", TvInputManager.INPUT_STATE_DISCONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi2", "HDMI 2", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi1", "HDMI 1", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("av1", "AV", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
            TvInputItem("hdmi1", "HDMI 1 dup", TvInputManager.INPUT_STATE_CONNECTED, isTuner = false, isPassthrough = true),
        )
        assertEquals(listOf("hdmi1", "hdmi2", "av1", "tuner"), filterConnectedTvInputs(inputs).map { it.id })
    }
}
