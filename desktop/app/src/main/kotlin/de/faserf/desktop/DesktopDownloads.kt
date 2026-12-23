package de.faserf.desktop

import java.io.File
import java.nio.file.Path

/** Target storage roots for offline desktop downloads. */
enum class BaseDirectory {
    APPLICATION_SUPPORT,
    APPLICATION_DOCUMENTS,
    ROOT,
}

/** Available and total disk capacity on the volume holding a download target. */
data class VolumeCapacity(val available: Long, val total: Long)

/** Platform contract for resolving download paths and probing free storage. */
interface DownloadPlatform {
    fun baseDirectoryPath(base: BaseDirectory): String
    val tempDirectory: String
    fun capacity(path: String): VolumeCapacity?
}

/**
 * Local offline downloads storage layout and free-space checks on Windows and Linux.
 *
 * Defaults to `%LOCALAPPDATA%\FaserF\SmartHomeLauncher\Downloads` on Windows and
 * `<dataDir>/downloads` on Linux/macOS, with partial transfers staged in `download_tasks/`.
 */
class DesktopDownloads(
    private val supportDirectory: String = defaultSupportDirectory(),
    private val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows"),
) : DownloadPlatform {
    override fun baseDirectoryPath(base: BaseDirectory): String = when (base) {
        BaseDirectory.APPLICATION_SUPPORT -> supportDirectory
        BaseDirectory.APPLICATION_DOCUMENTS -> error("Desktop downloads are stored in the app's data folder")
        BaseDirectory.ROOT -> if (isWindows) "" else "/"
    }

    override val tempDirectory: String = File(supportDirectory, TEMP_DIRECTORY).path

    /** Probes volume capacity using the nearest existing ancestor directory for [path]. */
    override fun capacity(path: String): VolumeCapacity? {
        val existing = generateSequence(File(path).absoluteFile) { it.parentFile }
            .firstOrNull { it.exists() } ?: return null
        return VolumeCapacity(available = existing.usableSpace, total = existing.totalSpace)
    }

    /** Returns true when the target volume can hold [requiredBytes] plus [reserveBytes] safety margin. */
    fun hasSpaceFor(path: String, requiredBytes: Long, reserveBytes: Long = DEFAULT_RESERVE_BYTES): Boolean {
        val cap = capacity(path) ?: return false
        return cap.available >= requiredBytes + reserveBytes
    }

    companion object {
        const val TEMP_DIRECTORY = "download_tasks"
        const val DEFAULT_RESERVE_BYTES = 256L * 1024L * 1024L

        fun tempDirectory(supportDirectory: String = defaultSupportDirectory()): String =
            File(supportDirectory, TEMP_DIRECTORY).path

        fun defaultSupportDirectory(
            osName: String = System.getProperty("os.name"),
            env: (String) -> String? = System::getenv,
            home: String = System.getProperty("user.home"),
        ): String = if (osName.startsWith("Windows")) {
            val base = env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(home, "AppData", "Local").toString()
            Path.of(base, DesktopCache.VENDOR_FOLDER, DesktopCache.APP_FOLDER, "Downloads").toString()
        } else {
            DesktopCache.dataDirectory(osName, env, home).resolve("downloads").toString()
        }
    }
}
