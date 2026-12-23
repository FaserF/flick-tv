package de.faserf.desktop

import de.faserf.desktop.windows.WindowsDisplay
import de.faserf.desktop.windows.WindowsRegistry
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private const val TAG = "DesktopDevice"

/** Display resolution metadata used to size artwork caches. */
data class ArtworkDevice(val displayWidth: Int? = null, val displayHeight: Int? = null)

/** Device identity reported to connected media servers. */
data class DeviceIdentity(
    val platform: String,
    val platformVersion: String,
    val deviceModel: String?,
    val deviceName: String?,
    val isTv: Boolean = false,
)

/** Reads primary display mode in pixels (Windows GDI primary or Linux DRM first connected output). */
fun screenArtworkDevice(): ArtworkDevice {
    val mode = if (System.getProperty("os.name").startsWith("Windows")) {
        WindowsDisplay.primaryMode()
    } else {
        drmMode(Path.of("/sys/class/drm"))
    }
    return mode?.let { (width, height) -> ArtworkDevice(displayWidth = width, displayHeight = height) } ?: ArtworkDevice()
}

/** First connected output mode (`WxH`) under [drm] (`/sys/class/drm`). */
fun drmMode(drm: Path): Pair<Int, Int>? {
    if (!Files.isDirectory(drm)) return null
    return try {
        Files.list(drm).use { connectors -> connectors.toList() }.sorted().firstNotNullOfOrNull { connector ->
            val status = connector.resolve("status").takeIf { Files.isRegularFile(it) }?.let(Files::readString)?.trim()
            if (status != "connected") return@firstNotNullOfOrNull null
            Files.readAllLines(connector.resolve("modes")).firstOrNull()?.split('x')
                ?.mapNotNull { it.toIntOrNull() }
                ?.takeIf { it.size == 2 }
                ?.let { (width, height) -> width to height }
        }
    } catch (e: IOException) {
        DesktopLog.w(TAG, e) { "The display's mode can't be read" }
        null
    }
}

/** Injectable host system probe for deterministic unit testing. */
class DesktopHostEnv(
    val osName: String = System.getProperty("os.name"),
    val osVersion: String = System.getProperty("os.version"),
    val env: (String) -> String? = System::getenv,
    val readFile: (String) -> String = { Files.readString(Path.of(it)) },
    val currentVersion: (String) -> String? = {
        WindowsRegistry.string(
            WindowsRegistry.Root.LOCAL_MACHINE,
            """SOFTWARE\Microsoft\Windows NT\CurrentVersion""",
            it,
        )
    },
)

/** Computes the device identity reported to Jellyfin/Emby servers. Never throws. */
fun desktopDeviceIdentity(system: DesktopHostEnv = DesktopHostEnv()): DeviceIdentity = try {
    val windows = system.osName.startsWith("Windows")
    val platform = if (windows) "Windows" else "Linux"
    DeviceIdentity(
        platform = platform,
        platformVersion = if (windows) system.windowsVersion() else system.linuxVersion(),
        deviceModel = platform,
        deviceName = if (windows) system.env("COMPUTERNAME")?.takeIf { it.isNotBlank() } else system.linuxDeviceName(),
        isTv = false,
    )
} catch (e: IOException) {
    system.osIdentity(e)
} catch (e: IllegalStateException) {
    system.osIdentity(e)
}

private fun DesktopHostEnv.osIdentity(failure: Exception): DeviceIdentity {
    DesktopLog.w(TAG, failure) { "Host identity unavailable; falling back to $osName" }
    return DeviceIdentity(platform = osName, platformVersion = osVersion, deviceModel = null, deviceName = null, isTv = false)
}

private fun DesktopHostEnv.windowsVersion(): String {
    val product = checkNotNull(currentVersion("ProductName")) { "Windows has no product name" }
    val build = checkNotNull(currentVersion("CurrentBuild")) { "Windows has no build number" }
    return windowsOsVersion(product, osVersion, build)
}

/** Windows registry keeps "Windows 10" in ProductName on Windows 11 (build >= 22000); normalize it. */
fun windowsOsVersion(productName: String, version: String, build: String): String {
    val windows11 = (build.toIntOrNull() ?: 0) >= 22_000 && productName.startsWith("Windows 10")
    val edition = if (windows11) "Windows 11" + productName.removePrefix("Windows 10") else productName
    return "\"$edition\" $version (Build $build)"
}

fun linuxOsVersion(release: String, version: String): String = "Linux $release $version"

private fun DesktopHostEnv.linuxVersion(): String =
    linuxOsVersion(readFile("/proc/sys/kernel/osrelease").trim(), readFile("/proc/sys/kernel/version").trim())

private fun DesktopHostEnv.linuxDeviceName(): String {
    val host = try {
        readFile("/proc/sys/kernel/hostname").trim()
    } catch (_: IOException) {
        ""
    }
    if (host.isNotEmpty() && host != "localhost") return host
    val release = listOf("/etc/os-release", "/usr/lib/os-release").firstNotNullOfOrNull { path ->
        try {
            readFile(path).lines()
        } catch (_: IOException) {
            null
        }
    }
    return osReleaseName(release.orEmpty())
}

/** Reads `NAME` from `os-release` lines, defaulting to `"Linux"`. */
fun osReleaseName(lines: List<String>): String {
    var name: String? = null
    for (line in lines) {
        val parts = line.split('=')
        if (parts.first() != "NAME") continue
        name = if (parts.size == 2) parts[1].removePrefix("\"").removeSuffix("\"") else null
    }
    return name ?: "Linux"
}
