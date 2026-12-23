package de.faserf.desktop

import java.nio.file.Files
import java.nio.file.Path

/** Choice of storage location presented in Settings → Downloads. */
data class StorageVolumeChoice(val label: String, val path: String, val availableBytes: Long, val totalBytes: Long)

/** Picked folder result from a desktop directory chooser. */
data class PickedFolder(val path: String, val scheme: String = FILE) {
    companion object {
        const val FILE = "file"
    }
}

/** Platform folder picker contract for desktop download locations. */
interface FolderPicker {
    val available: Boolean
    suspend fun pick(title: String): PickedFolder?
    fun volumes(): List<StorageVolumeChoice>
}

/** High-level desktop offline downloads facade coordinating [DesktopDownloads] and folder selection. */
class DesktopPlatformDownloads(
    private val supportDirectory: String = DesktopDownloads.defaultSupportDirectory(),
    private val chooser: (title: String) -> String? = { null },
) {
    val platform: DesktopDownloads = DesktopDownloads(supportDirectory)

    val rootDirectory: Path = Path.of(supportDirectory)

    val folderPicker: FolderPicker = object : FolderPicker {
        override val available: Boolean = true

        override suspend fun pick(title: String): PickedFolder? = chooser(title)?.let { PickedFolder(it) }

        override fun volumes(): List<StorageVolumeChoice> = buildList {
            for (root in java.io.File.listRoots().orEmpty()) {
                val total = root.totalSpace
                if (total > 0L) {
                    add(StorageVolumeChoice(label = root.path, path = root.path, availableBytes = root.usableSpace, totalBytes = total))
                }
            }
        }
    }

    /** Ensures both the downloads root and staging temp directory exist. */
    fun ensureDirectories() {
        Files.createDirectories(rootDirectory)
        Files.createDirectories(Path.of(platform.tempDirectory))
    }
}
