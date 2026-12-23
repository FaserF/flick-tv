package de.faserf.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopDeviceTest {
    @Test
    fun normalizesWindows11RegistryProductName() {
        assertEquals(
            "\"Windows 11 Pro\" 10.0 (Build 22631)",
            windowsOsVersion("Windows 10 Pro", "10.0", "22631"),
        )
        assertEquals(
            "\"Windows 10 Home\" 10.0 (Build 19045)",
            windowsOsVersion("Windows 10 Home", "10.0", "19045"),
        )
    }

    @Test
    fun parsesOsReleaseAndMeminfo() {
        assertEquals("Ubuntu", osReleaseName(listOf("ID=ubuntu", "NAME=\"Ubuntu\"", "VERSION=24.04")))
        assertEquals("Linux", osReleaseName(emptyList()))
        assertEquals(16L * 1024L * 1024L * 1024L, DesktopMemory.parseMeminfoTotalBytes(listOf("MemTotal:       16777216 kB")))
    }

    @Test
    fun readsFirstConnectedDrmMode() {
        val drm = Files.createTempDirectory("shl-drm")
        try {
            val disconnected = Files.createDirectories(drm.resolve("card0-DP-1"))
            Files.writeString(disconnected.resolve("status"), "disconnected\n")
            Files.writeString(disconnected.resolve("modes"), "1920x1080\n")

            val connected = Files.createDirectories(drm.resolve("card0-HDMI-A-1"))
            Files.writeString(connected.resolve("status"), "connected\n")
            Files.writeString(connected.resolve("modes"), "3840x2160\n1920x1080\n")

            assertEquals(3840 to 2160, drmMode(drm))
        } finally {
            drm.toFile().deleteRecursively()
        }
    }

    @Test
    fun buildsWindowsIdentityWithoutTouchingRegistry() {
        val env = DesktopHostEnv(
            osName = "Windows 11",
            osVersion = "10.0",
            env = { if (it == "COMPUTERNAME") "MEDIA-PC" else null },
            currentVersion = {
                when (it) {
                    "ProductName" -> "Windows 10 Pro"
                    "CurrentBuild" -> "26100"
                    else -> null
                }
            },
        )
        val identity = desktopDeviceIdentity(env)
        assertEquals("Windows", identity.platform)
        assertEquals("\"Windows 11 Pro\" 10.0 (Build 26100)", identity.platformVersion)
        assertEquals("MEDIA-PC", identity.deviceName)
    }
}
