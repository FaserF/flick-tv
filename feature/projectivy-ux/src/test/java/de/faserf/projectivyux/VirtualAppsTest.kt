package de.faserf.projectivyux

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppsTest {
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
}
