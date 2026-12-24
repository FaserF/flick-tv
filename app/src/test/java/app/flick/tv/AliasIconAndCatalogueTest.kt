// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import app.flick.tv.apps.AndroidCatalogue
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.virtualapps.VirtualAppRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasIconAndCatalogueTest {
    @Test
    fun phoneDefaultHomeHidesBootstrapAndModuleAliasesUnlessExplicitlyEnabled() {
        val cfg = FaserfRuntimeConfig()
        val hidden = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = true,
            config = cfg,
            explicitOverrides = emptyMap(),
        )
        assertFalse(hidden.bootstrap)
        assertFalse(hidden.settings)
        assertFalse(hidden.tvRemote)
        assertFalse(hidden.cinema)
        assertFalse(hidden.music)
        assertFalse(hidden.video)
        assertFalse(hidden.hermes)

        val optedIn = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = true,
            config = cfg,
            explicitOverrides = mapOf(VirtualAppRegistry.CORE_TV_REMOTE to true, VirtualAppRegistry.CORE_CINEMA to true),
        )
        assertFalse(optedIn.bootstrap)
        assertTrue(optedIn.tvRemote)
        assertTrue(optedIn.cinema)
        assertFalse(optedIn.music)
    }

    @Test
    fun phoneNonDefaultHomeKeepsBootstrapEnabled() {
        val cfg = FaserfRuntimeConfig()
        val states = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = false,
            config = cfg,
            explicitOverrides = emptyMap(),
        )
        assertTrue(states.bootstrap)
        assertTrue(states.cinema)
        assertFalse(states.video)
        assertFalse(states.tvRemote)
    }

    @Test
    fun catalogueExcludesOwnPackageAndCompetingHomeLaunchers() {
        val homes = setOf("com.example.customhome")
        assertTrue(AndroidCatalogue.shouldExcludeLauncherPackage("de.fabiseitz.launcher", "de.fabiseitz.launcher", homes))
        assertTrue(AndroidCatalogue.shouldExcludeLauncherPackage("com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", homes))
        assertTrue(AndroidCatalogue.shouldExcludeLauncherPackage("com.android.launcher3", "de.fabiseitz.launcher", homes))
        assertTrue(AndroidCatalogue.shouldExcludeLauncherPackage("com.google.android.tvlauncher", "de.fabiseitz.launcher", homes))
        assertTrue(AndroidCatalogue.shouldExcludeLauncherPackage("com.example.customhome", "de.fabiseitz.launcher", homes))
        assertFalse(AndroidCatalogue.shouldExcludeLauncherPackage("org.mozilla.firefox", "de.fabiseitz.launcher", homes))
    }
}
