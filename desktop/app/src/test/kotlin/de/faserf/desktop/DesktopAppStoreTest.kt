// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.appstore.RemoteInstallProtocol
import de.faserf.appstore.StoreBackend
import de.faserf.desktop.ui.WingetCliDriver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopAppStoreTest {
    @Test
    fun wingetSanitizerAcceptsValidPackageIdsAndRejectsInjection() {
        assertTrue(WingetCliDriver.isValidPackageId("VideoLAN.VLC"))
        assertTrue(WingetCliDriver.isValidPackageId("Telegram.TelegramDesktop"))
        assertTrue(WingetCliDriver.isValidPackageId("9WZDNCRFJ3TJ"))

        assertFalse(WingetCliDriver.isValidPackageId("VideoLAN.VLC && calc.exe"))
        assertFalse(WingetCliDriver.isValidPackageId("pkg;rm -rf /"))
        assertFalse(WingetCliDriver.isValidPackageId("$(whoami)"))
        assertFalse(WingetCliDriver.isValidPackageId("bad id with spaces"))
        assertFalse(WingetCliDriver.isValidPackageId(""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun wingetInstallCommandRejectsUnsafePackageId() {
        WingetCliDriver.buildInstallCommand("evil.pkg | powershell")
    }

    @Test
    fun wingetInstallAndUpgradeCommandsUseArgvArrayWithoutShell() {
        val install = WingetCliDriver.buildInstallCommand("Jellyfin.JellyfinMediaPlayer")
        assertEquals("winget", install[0])
        assertEquals("install", install[1])
        assertEquals("--id", install[2])
        assertEquals("Jellyfin.JellyfinMediaPlayer", install[3])

        val upgrade = WingetCliDriver.buildUpgradeCommand("VideoLAN.VLC")
        assertEquals("upgrade", upgrade[1])
        assertEquals("VideoLAN.VLC", upgrade[3])
    }

    @Test
    fun wingetSearchAndOsGuardWorkCorrectly() = runTest {
        val search = WingetCliDriver.buildSearchCommand("VLC")
        assertEquals(listOf("winget", "search", "VLC", "--accept-source-agreements"), search)

        val ok = WingetCliDriver.runCommand(search, allowNonWindows = true) { 0 to "VideoLAN.VLC" }
        assertTrue(ok.isSuccess)
    }

    @Test
    fun wingetRunnerReturnsFailureOnNonZeroExit() = runTest {
        val cmd = WingetCliDriver.buildInstallCommand("VideoLAN.VLC")
        val ok = WingetCliDriver.runCommand(cmd, allowNonWindows = true) { 0 to "Successfully installed" }
        assertTrue(ok.isSuccess)

        val fail = WingetCliDriver.runCommand(cmd, allowNonWindows = true) { 1 to "Package not found" }
        assertTrue(fail.isFailure)
    }

    @Test
    fun remoteInstallPayloadEncodesForCompanionOrMqttRelay() {
        val payload = RemoteInstallProtocol.encodeCommand(
            RemoteInstallProtocol.RemoteInstallCommand(
                commandId = "desk-99",
                action = RemoteInstallProtocol.ACTION_INSTALL,
                appId = "org.jellyfin.androidtv",
                backend = StoreBackend.GITHUB_RELEASES,
                title = "Jellyfin TV",
                targetDeviceId = "tv-living",
                preferSilent = true,
            ),
        )
        val decoded = RemoteInstallProtocol.decodeCommand(payload).getOrThrow()
        assertEquals("desk-99", decoded.commandId)
        assertEquals("tv-living", decoded.targetDeviceId)
        assertEquals(StoreBackend.GITHUB_RELEASES, decoded.backend)
    }
}
