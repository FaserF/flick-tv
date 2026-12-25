// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHomeOverridePolicyTest {

    @Test
    fun redirectsKnownStockLaunchersWhenEnabledAndNotBypassed() {
        assertTrue(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.google.android.apps.nexuslauncher",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
            ),
        )
        assertTrue(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.google.android.apps.tv.launcherx",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
            ),
        )
    }

    @Test
    fun respectsBypassWindowDebounceDisabledAndRegularApps() {
        // Bypass active (e.g. one-shot "System Launcher" escape)
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", true,
                nowMs = 5_000L, bypassUntilMs = 20_000L, lastRedirectMs = 0L,
            ),
        )
        // Debounce prevents redirect loops
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", true,
                nowMs = 10_400L, bypassUntilMs = 0L, lastRedirectMs = 10_000L,
            ),
        )
        // Toggle off
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", false,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
            ),
        )
        // Regular app or self
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "org.telegram.messenger", "de.fabiseitz.launcher", true,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
            ),
        )
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "de.fabiseitz.launcher", "de.fabiseitz.launcher", true,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
            ),
        )
        // Quickstep Recents / Overview must never trigger a home redirect loop
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", true,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
                foregroundClass = "com.android.quickstep.RecentsActivity",
            ),
        )
    }
}
