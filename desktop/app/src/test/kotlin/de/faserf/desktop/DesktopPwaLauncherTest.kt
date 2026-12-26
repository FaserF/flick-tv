package de.faserf.desktop

import de.faserf.desktop.state.DesktopPwaAppEntry
import de.faserf.desktop.state.DesktopPwaLauncher
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopPwaLauncherTest {
    @Test
    fun validatesUrlsAndBuildsChromiumAppCommand() {
        assertTrue(DesktopPwaLauncher.validateUrl("https://ha.example.invalid").isSuccess)
        assertTrue(DesktopPwaLauncher.validateUrl("http://localhost:8123").isSuccess)
        assertTrue(DesktopPwaLauncher.validateUrl("ftp://invalid.example").isFailure)
        assertTrue(DesktopPwaLauncher.validateUrl("javascript:alert(1)").isFailure)
        assertTrue(DesktopPwaLauncher.validateUrl("").isFailure)

        val browser = Path.of("/usr/bin/chromium")
        val cmd = DesktopPwaLauncher.buildLaunchCommand(
            "https://jf.example.invalid",
            browser,
        )
        assertEquals(listOf(browser.toString(), "--app=https://jf.example.invalid"), cmd)
    }

    @Test
    fun persistsRemovesAndMergesPwaEntriesLww() {
        val dir = Files.createTempDirectory("shl-pwa-launcher-test")
        try {
            var now = 1000L
            val launcher = DesktopPwaLauncher(dataDir = dir, clockMs = { now })
            val added = launcher.upsert("Home Assistant", "https://ha.example.invalid", templateId = "home-assistant")
            assertEquals("home-assistant", added.id)
            assertEquals(1, launcher.loadVisible().size)

            now = 2000L
            val remoteNewer = DesktopPwaAppEntry(
                id = "home-assistant",
                name = "HA Updated",
                url = "https://ha2.example.invalid",
                updatedAtMs = 2000L,
            )
            val remoteOther = DesktopPwaAppEntry(
                id = "nextcloud",
                name = "Nextcloud",
                url = "https://nc.example.invalid",
                updatedAtMs = 1500L,
            )
            launcher.mergeWithRemote(listOf(remoteNewer, remoteOther))
            val byId = launcher.loadVisible().associateBy { it.id }
            assertEquals("HA Updated", byId["home-assistant"]?.name)
            assertEquals("https://nc.example.invalid", byId["nextcloud"]?.url)

            now = 3000L
            launcher.remove("nextcloud")
            assertFalse(launcher.loadVisible().any { it.id == "nextcloud" })
            assertTrue(launcher.loadAll().first { it.id == "nextcloud" }.deleted)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
