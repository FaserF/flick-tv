package de.faserf.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkRegistrationTest {
    @Test
    fun onlyPortableWindowsCopyRegistersItself() {
        val folder = Files.createTempDirectory("shl-portable")
        val launcher = folder.resolve("SmartHomeLauncher.exe")
        assertTrue(LinkRegistration.isPortableWindowsCopy(launcher))
        assertFalse(LinkRegistration.isPortableWindowsCopy(Path.of("C:\\Program Files\\WindowsApps\\FaserF.SmartHomeLauncher_8.6_x64\\SmartHomeLauncher.exe")))
        folder.resolve("unins000.exe").createFile()
        assertFalse(LinkRegistration.isPortableWindowsCopy(launcher))
    }

    @Test
    fun onlyPortableLinuxCopyRegistersItself() {
        val tarball = Path.of("/opt/testuser/SmartHomeLauncher/bin/SmartHomeLauncher")
        assertTrue(LinkRegistration.isPortableLinuxCopy(tarball, emptyMap()))
        assertFalse(LinkRegistration.isPortableLinuxCopy(tarball, mapOf("FLATPAK_ID" to "de.faserf.smarthomelauncher")))
        assertFalse(LinkRegistration.isPortableLinuxCopy(tarball, mapOf("APPIMAGE" to "/opt/testuser/app.AppImage")))
        assertFalse(LinkRegistration.isPortableLinuxCopy(Path.of("/opt/smarthomelauncher/bin/SmartHomeLauncher"), emptyMap()))
    }

    @Test
    fun commandAndDesktopFileQuoteDeepLinkProperly() {
        assertEquals(
            "\"C:\\Apps\\SmartHomeLauncher\\SmartHomeLauncher.exe\" \"%1\"",
            LinkRegistration.windowsCommand(Path.of("C:\\Apps\\SmartHomeLauncher\\SmartHomeLauncher.exe")),
        )
        val desktop = LinkRegistration.linuxDesktopFile(Path.of("/opt/testuser/My Apps/bin/SmartHomeLauncher"))
        assertTrue("Exec=\"/opt/testuser/My Apps/bin/SmartHomeLauncher\" %u\n" in desktop)
        assertTrue("MimeType=x-scheme-handler/faserf-app;x-scheme-handler/smarthome-launcher;\n" in desktop)
        assertTrue("NoDisplay=true\n" in desktop)
    }

    @Test
    fun tarballUsesShellWrapperWhenPresent() {
        val root = Files.createTempDirectory("shl-tarball").resolve("SmartHomeLauncher")
        val launcher = Files.createDirectories(root.resolve("bin")).resolve("SmartHomeLauncher").createFile()
        val wrapper = root.resolve("smarthomelauncher.sh").createFile()
        val desktop = LinkRegistration.linuxDesktopFile(launcher)
        assertTrue(wrapper.invariantSeparatorsPathString in desktop)
        if (File.separatorChar == '/') {
            assertTrue("NoDisplay=true" in desktop)
        }
    }
}
