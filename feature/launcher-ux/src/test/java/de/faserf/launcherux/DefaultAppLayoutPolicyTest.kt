package de.faserf.launcherux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultAppLayoutPolicyTest {
    @Test
    fun resolvesPreferredFallbackPerSlotWithoutDuplicates() {
        val resolved = DefaultAppLayoutPolicy.resolve(
            listOf(
                VirtualApps.LAUNCHER_PKG,
                "org.jellyfin.androidtv",
                "com.netflix.ninja",
                "org.smarttube.stable",
                "com.google.android.youtube.tv",
                VirtualApps.HERMES_PKG,
            ),
        )
        assertEquals(
            listOf(
                VirtualApps.LAUNCHER_PKG,
                "org.jellyfin.androidtv",
                "org.smarttube.stable",
                VirtualApps.HERMES_PKG,
            ),
            resolved,
        )
    }

    @Test
    fun hidesManagedMusicAppsOnlyWhenNativeMusicActive() {
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.spotify.music", nativeMusicActive = true))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("app.morphe.android.apps.youtube.music", nativeMusicActive = true))
        assertFalse(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.spotify.music", nativeMusicActive = false))
        assertFalse(DefaultAppLayoutPolicy.shouldHideManagedIcon("org.smarttube.stable", nativeMusicActive = true))
    }
}
