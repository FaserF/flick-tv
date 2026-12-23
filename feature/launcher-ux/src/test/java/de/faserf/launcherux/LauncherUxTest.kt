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
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.CINEMA_PKG })
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.MUSIC_PKG })
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.VIDEO_PKG })
        assertTrue(withoutPlay.any { it.packageName == VirtualApps.PLAY_STORE_PKG })

        val withPlay = VirtualApps.buildVisibleSpecs(launcherTileHidden = true, installedPackages = setOf("com.android.vending"))
        assertFalse(withPlay.any { it.packageName == VirtualApps.LAUNCHER_PKG })
        assertFalse(withPlay.any { it.packageName == VirtualApps.PLAY_STORE_PKG })
        assertTrue(withPlay.any { it.packageName == VirtualApps.MUSIC_PKG })
    }

    @Test
    fun coreSixTilesHonorOptOutFlags() {
        val defaultVisible = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
        )
        assertTrue(defaultVisible.any { it.packageName == VirtualApps.CINEMA_PKG })
        assertTrue(defaultVisible.any { it.packageName == VirtualApps.MUSIC_PKG })
        assertTrue(defaultVisible.any { it.packageName == VirtualApps.VIDEO_PKG })

        val nativeOff = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
            mediaHubNativeEnabled = false,
            mediaHubIconEnabled = true,
        )
        assertFalse(nativeOff.any { it.packageName == VirtualApps.MUSIC_PKG })
        assertFalse(nativeOff.any { it.packageName == VirtualApps.CINEMA_PKG })

        val iconOff = VirtualApps.buildVisibleSpecs(
            launcherTileHidden = true,
            installedPackages = setOf("com.android.vending"),
            mediaHubNativeEnabled = true,
            mediaHubIconEnabled = false,
            cinemaIconEnabled = false,
            videoIconEnabled = false,
        )
        assertFalse(iconOff.any { it.packageName == VirtualApps.MUSIC_PKG })
        assertFalse(iconOff.any { it.packageName == VirtualApps.CINEMA_PKG })
        assertFalse(iconOff.any { it.packageName == VirtualApps.VIDEO_PKG })
    }

    @Test
    fun hidesManagedVideoAndMusicIconsWhenNativeActive() {
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("org.smarttube.stable"))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("app.morphe.android.youtube"))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("app.revanced.android.youtube"))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.google.android.youtube.tv"))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.spotify.tv.android"))
        assertTrue(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.google.android.apps.youtube.music"))
        assertFalse(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.netflix.ninja"))
        assertFalse(DefaultAppLayoutPolicy.shouldHideManagedIcon("org.smarttube.stable", nativeVideoActive = false))
        assertFalse(DefaultAppLayoutPolicy.shouldHideManagedIcon("com.spotify.music", nativeMusicActive = false))
    }

    @Test
    fun defaultLayoutFollowsFallbackOrderAndSkipsMissing() {
        val installed = setOf(
            VirtualApps.LAUNCHER_PKG,
            VirtualApps.CINEMA_PKG,
            VirtualApps.MUSIC_PKG,
            VirtualApps.VIDEO_PKG,
            "com.android.vending",
            "com.some.random.app",
        )
        val resolved = DefaultAppLayoutPolicy.resolve(installed)
        assertEquals(
            listOf(
                VirtualApps.LAUNCHER_PKG,
                VirtualApps.CINEMA_PKG,
                VirtualApps.MUSIC_PKG,
                VirtualApps.VIDEO_PKG,
                "com.android.vending",
            ),
            resolved,
        )
        assertFalse("com.some.random.app" in resolved)
    }
}
