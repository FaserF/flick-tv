package de.faserf.launcherux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherUxTest {
    @Test
    fun playStoreVirtualAppShownOnlyWhenMissing() {
        val withoutPlay = VirtualApps.buildVisibleSpecs(launcherTileHidden = false, installedPackages = emptySet())
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.LAUNCHER_PKG })
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.PLAY_STORE_PKG })

        val withPlay = VirtualApps.buildVisibleSpecs(launcherTileHidden = true, installedPackages = setOf("com.android.vending"))
        assertFalse(withPlay.any { it.packageName == VirtualApps.LAUNCHER_PKG })
        assertFalse(withPlay.any { it.packageName == VirtualApps.PLAY_STORE_PKG })
        assertTrue(withPlay.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })
    }

    @Test
    fun mediaHubTileHonorsNativeAndIconOptOutFlags() {
        val defaultVisible = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
        )
        assertTrue(defaultVisible.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })

        val nativeOff = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
            mediaHubNativeEnabled = false,
            mediaHubIconEnabled = true,
        )
        assertFalse(nativeOff.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })

        val iconOff = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
            mediaHubNativeEnabled = true,
            mediaHubIconEnabled = false,
        )
        assertFalse(iconOff.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })

        val bothOff = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = false,
            installedPackages = emptySet(),
            mediaHubNativeEnabled = false,
            mediaHubIconEnabled = false,
        )
        assertFalse(bothOff.any { it.packageName == VirtualApps.MEDIA_HUB_PKG })
        assertTrue(bothOff.any { it.packageName == VirtualApps.LAUNCHER_PKG })
        assertTrue(bothOff.any { it.packageName == VirtualApps.PLAY_STORE_PKG })
    }

    @Test
    fun defaultLayoutFollowsFallbackOrderAndSkipsMissing() {
        val installed = setOf(
            VirtualApps.LAUNCHER_PKG,
            "com.google.android.youtube.tv",
            "org.jellyfin.androidtv",
            "tv.emby.embyatv",
            "com.netflix.ninja",
            "com.spotify.tv.android",
            "com.android.vending",
            "com.some.random.app",
        )
        val resolved = DefaultAppLayoutPolicy.resolve(installed)
        assertEquals(
            listOf(
                VirtualApps.LAUNCHER_PKG,
                "com.google.android.youtube.tv",
                "org.jellyfin.androidtv",
                "com.spotify.tv.android",
                "com.android.vending",
            ),
            resolved,
        )
        assertFalse("com.some.random.app" in resolved)
    }
}
