// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Ensures closed OkHttp response / updater exceptions never crash-loop the TV launcher. */
class FleetUpdateCrashGuardTest {
    @Test
    fun checkLauncherSelfHandlesClosedResponseException() = runTest {
        val pm = mockk<PackageManager> {
            every { getPackageInfo("de.fabiseitz.launcher", 0) } returns PackageInfo().apply {
                versionName = "0.5.7"
            }
        }
        val context = mockk<Context> {
            every { packageName } returns "de.fabiseitz.launcher"
            every { packageManager } returns pm
        }
        val configStore = mockk<EcosystemConfigStore> {
            every { current } returns de.faserf.common.FaserfRuntimeConfig()
        }
        val updateRepo = mockk<UpdateRepository> {
            coEvery { check(any(), any(), any(), any(), any(), any(), any(), any()) } throws IllegalStateException("closed")
        }
        val checkers = FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = updateRepo,
            forgejoSource = mockk<ForgejoReleaseSource>(relaxed = true),
            morpheSource = mockk<MorphePortalSource>(relaxed = true),
            storeSource = mockk<HybridStoreSource>(relaxed = true),
            isTvDevice = true,
        )

        val item = checkers.checkLauncherSelf(UpdateChannel.STABLE)
        assertTrue("Expected error to be captured safely", item.error.contains("closed"))
        assertTrue("Expected item ID to match launcher self", item.id == BuiltInUpdateCatalog.ID_LAUNCHER)
    }

    @Test
    fun checkLauncherSelfAndGitHubSpecRethrowCancellation() = runTest {
        val pm = mockk<PackageManager> {
            every { getPackageInfo("de.fabiseitz.launcher", 0) } returns PackageInfo().apply {
                versionName = "0.5.7"
            }
        }
        val context = mockk<Context> {
            every { packageName } returns "de.fabiseitz.launcher"
            every { packageManager } returns pm
        }
        val configStore = mockk<EcosystemConfigStore> {
            every { current } returns de.faserf.common.FaserfRuntimeConfig()
        }
        val updateRepo = mockk<UpdateRepository> {
            coEvery { check(any(), any(), any(), any(), any(), any(), any(), any()) } throws CancellationException("cancelled")
        }
        val checkers = FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = updateRepo,
            forgejoSource = mockk<ForgejoReleaseSource>(relaxed = true),
            morpheSource = mockk<MorphePortalSource>(relaxed = true),
            storeSource = mockk<HybridStoreSource>(relaxed = true),
            isTvDevice = true,
        )

        try {
            checkers.checkLauncherSelf(UpdateChannel.STABLE)
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }

        val spec = BuiltInUpdateCatalog.byId(BuiltInUpdateCatalog.ID_LAUNCHER)!!
        val pkg = spec.packageCandidates.firstOrNull() ?: "de.fabiseitz.launcher"
        val installed = mapOf(pkg to InstalledAppSummary(pkg, "Launcher", "0.5.7", 1L))
        try {
            checkers.checkGitHubSpec(spec.copy(packageCandidates = listOf(pkg)), installed, UpdateChannel.STABLE)
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
    }
}
