// SPDX-License-Identifier: MIT
package app.flick.tv.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppActionUtilsTest {
    @Test
    fun isValidPackageName_acceptsStandardAndRejectsInjection() {
        assertTrue(AppActionUtils.isValidPackageName("com.example.app"))
        assertTrue(AppActionUtils.isValidPackageName("de.faserf.tv_launcher2"))
        assertFalse(AppActionUtils.isValidPackageName(""))
        assertFalse(AppActionUtils.isValidPackageName("com.example.app; rm -rf /"))
        assertFalse(AppActionUtils.isValidPackageName("com.example.app && id"))
        assertFalse(AppActionUtils.isValidPackageName("com.example app"))
        assertFalse(AppActionUtils.isValidPackageName("com.example/app"))
    }

    @Test
    fun isExcludedFromSystemActions_excludesVirtualPwaAndSelf() {
        val self = "app.flick.tv"
        assertTrue(AppActionUtils.isExcludedFromSystemActions(self, self))
        assertTrue(AppActionUtils.isExcludedFromSystemActions("virtual.music", self))
        assertTrue(AppActionUtils.isExcludedFromSystemActions("de.faserf.virtual.ha", self))
        assertTrue(AppActionUtils.isExcludedFromSystemActions("pwa.youtube", self))
        assertTrue(AppActionUtils.isExcludedFromSystemActions("   ", self))
        assertFalse(AppActionUtils.isExcludedFromSystemActions("com.spotify.music", self))
    }

    @Test
    fun formatVersionLabel_normalizesPrefixAndBlankValues() {
        assertNull(AppActionUtils.formatVersionLabel(null))
        assertNull(AppActionUtils.formatVersionLabel(""))
        assertNull(AppActionUtils.formatVersionLabel("   "))
        assertEquals("v4.2.1", AppActionUtils.formatVersionLabel("4.2.1"))
        assertEquals("v4.2.1", AppActionUtils.formatVersionLabel("v4.2.1"))
        assertEquals("v4.2.1", AppActionUtils.formatVersionLabel("V4.2.1"))
        assertNull(AppActionUtils.formatVersionLabel("v"))
    }

    @Test
    fun evaluateHeuristicRunning_stoppedFlagOverridesAllSignals() {
        val state = AppActionUtils.evaluateHeuristicRunning(
            isStoppedFlag = true,
            isInRecentApps = true,
            lastUsedMsAgo = 1_000L,
            hasActiveNotification = true,
        )
        assertFalse(state.isRunning)
        assertTrue(state.isStoppedFlag)
        assertEquals(RunningDetectionSource.NONE, state.source)
    }

    @Test
    fun evaluateHeuristicRunning_detectsRecentUsageOrNotification() {
        val recent = AppActionUtils.evaluateHeuristicRunning(
            isStoppedFlag = false,
            isInRecentApps = true,
            lastUsedMsAgo = null,
            hasActiveNotification = false,
        )
        assertTrue(recent.isRunning)
        assertEquals(RunningDetectionSource.HEURISTIC, recent.source)

        val usedRecently = AppActionUtils.evaluateHeuristicRunning(
            isStoppedFlag = false,
            isInRecentApps = false,
            lastUsedMsAgo = 5 * 60_000L,
            hasActiveNotification = false,
        )
        assertTrue(usedRecently.isRunning)

        val stale = AppActionUtils.evaluateHeuristicRunning(
            isStoppedFlag = false,
            isInRecentApps = false,
            lastUsedMsAgo = 60 * 60_000L,
            hasActiveNotification = false,
        )
        assertFalse(stale.isRunning)
        assertEquals(RunningDetectionSource.NONE, stale.source)

        val activeNotif = AppActionUtils.evaluateHeuristicRunning(
            isStoppedFlag = false,
            isInRecentApps = false,
            lastUsedMsAgo = null,
            hasActiveNotification = true,
        )
        assertTrue(activeNotif.isRunning)
    }

    @Test
    fun resolveStoreOrder_prefersPlayStoreByDefaultAndFdroidWhenInstalledFromFdroid() {
        assertEquals(
            listOf(StoreTarget.PLAY_STORE, StoreTarget.AURORA, StoreTarget.PLAY_WEB, StoreTarget.F_DROID_WEB),
            AppActionUtils.resolveStoreOrder(installerPackage = "com.android.vending", hasPlayStore = true, hasAurora = true),
        )
        assertEquals(
            listOf(StoreTarget.AURORA, StoreTarget.PLAY_WEB, StoreTarget.F_DROID_WEB),
            AppActionUtils.resolveStoreOrder(installerPackage = null, hasPlayStore = false, hasAurora = true),
        )
        assertEquals(
            listOf(StoreTarget.F_DROID_WEB, StoreTarget.PLAY_STORE, StoreTarget.AURORA, StoreTarget.PLAY_WEB),
            AppActionUtils.resolveStoreOrder(installerPackage = "org.fdroid.fdroid", hasPlayStore = true, hasAurora = true),
        )
    }
}
