package de.faserf.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/** OS-appropriate user-private cache and data directories for SmartHomeLauncher Desktop. */
object DesktopCache {
    const val VENDOR_FOLDER = "FaserF"
    const val APP_FOLDER = "SmartHomeLauncher"

    @Volatile
    var dataDirOverride: Path? = null

    fun cacheDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): Path = dataDirOverride?.resolve("cache") ?: when {
        osName.startsWith("Windows") -> {
            val base = env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, "AppData", "Local").toString()
            Path.of(base, VENDOR_FOLDER, APP_FOLDER, "cache")
        }
        osName.lowercase().startsWith("mac") ->
            Path.of(home, "Library", "Caches", "de.faserf.smarthomelauncher")
        else -> {
            val base = env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, ".cache").toString()
            Path.of(base, "smarthomelauncher")
        }
    }

    fun dataDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): Path = dataDirOverride ?: when {
        osName.startsWith("Windows") -> {
            val base = env("APPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, "AppData", "Roaming").toString()
            Path.of(base, VENDOR_FOLDER, APP_FOLDER)
        }
        osName.lowercase().startsWith("mac") ->
            Path.of(home, "Library", "Application Support", "de.faserf.smarthomelauncher")
        else -> {
            val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, ".local", "share").toString()
            Path.of(base, "smarthomelauncher")
        }
    }

    fun artworkCacheDirectory(
        osName: String = System.getProperty("os.name"),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home"),
    ): File = createPrivateDirectories(cacheDirectory(osName, env, home).resolve("artwork"), osName).toFile()

    /** Creates [directory] restricted to the current user on POSIX platforms. */
    fun createPrivateDirectories(
        directory: Path,
        osName: String = System.getProperty("os.name"),
    ): Path {
        Files.createDirectories(directory)
        if (!osName.startsWith("Windows")) {
            try {
                Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX filesystem; directory already created.
            } catch (e: IOException) {
                DesktopLog.w("DesktopCache", e) { "Could not tighten permissions on $directory" }
            }
        }
        return directory
    }
}
