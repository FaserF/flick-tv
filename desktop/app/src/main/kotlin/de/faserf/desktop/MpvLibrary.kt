package de.faserf.desktop

import java.nio.file.Files
import java.nio.file.Path

/**
 * Resolves the bundled `libmpv` native library (`libmpv-2.dll` + `vulkan-1.dll` on Windows,
 * `libmpv.so.2` on Linux) and GLSL shader directory for this process.
 *
 * Resolution order:
 * 1. `-Dsmarthomelauncher.mpv.dir` system property
 * 2. `SMARTHOMELAUNCHER_MPV_DIR` environment variable
 * 3. `<compose.application.resources.dir>/mpv`
 * 4. `<launcher dir>/app/resources/mpv` or `<launcher dir>/resources/mpv`
 */
object MpvLibrary {
    const val DIR_PROPERTY = "smarthomelauncher.mpv.dir"
    const val DIR_ENV = "SMARTHOMELAUNCHER_MPV_DIR"
    const val SHADERS_PROPERTY = "smarthomelauncher.shaders.dir"
    const val WINDOWS_LIBRARY = "libmpv-2.dll"
    const val WINDOWS_VULKAN_LOADER = "vulkan-1.dll"
    const val LINUX_LIBRARY = "libmpv.so.2"

    data class ResolvedPaths(
        val mpvDirectory: Path,
        val libraryFile: Path,
        val vulkanLoader: Path? = null,
        val shadersDirectory: Path? = null,
    )

    fun resolve(
        isWindows: Boolean = System.getProperty("os.name").startsWith("Windows"),
        propertyGetter: (String) -> String? = System::getProperty,
        envGetter: (String) -> String? = System::getenv,
    ): ResolvedPaths? {
        val libName = if (isWindows) WINDOWS_LIBRARY else LINUX_LIBRARY
        val candidates = buildList {
            propertyGetter(DIR_PROPERTY)?.takeIf { it.isNotBlank() }?.let { add(Path.of(it)) }
            envGetter(DIR_ENV)?.takeIf { it.isNotBlank() }?.let { add(Path.of(it)) }
            propertyGetter("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let {
                add(Path.of(it, "mpv"))
            }
            propertyGetter("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { appPath ->
                val root = Path.of(appPath).parent
                if (root != null) {
                    add(root.resolve("app").resolve("resources").resolve("mpv"))
                    add(root.resolve("resources").resolve("mpv"))
                }
            }
        }
        val libraryFile = candidates.firstNotNullOfOrNull { dir -> findLibrary(dir, libName) } ?: return null
        val libDir = libraryFile.parent ?: return null
        val vulkan = if (isWindows) libDir.resolve(WINDOWS_VULKAN_LOADER).takeIf(Files::isRegularFile) else null
        val shaders = resolveShadersDir(propertyGetter)
        return ResolvedPaths(mpvDirectory = libDir, libraryFile = libraryFile, vulkanLoader = vulkan, shadersDirectory = shaders)
    }

    /** Resolves the GLSL shader folder containing Anime4K / ArtCNN / NVScaler chains. */
    fun resolveShadersDir(propertyGetter: (String) -> String? = System::getProperty): Path? {
        val candidates = buildList {
            propertyGetter(SHADERS_PROPERTY)?.takeIf { it.isNotBlank() }?.let { add(Path.of(it)) }
            propertyGetter("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let {
                add(Path.of(it, "shaders"))
            }
            propertyGetter("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { appPath ->
                val root = Path.of(appPath).parent
                if (root != null) {
                    add(root.resolve("app").resolve("resources").resolve("shaders"))
                    add(root.resolve("resources").resolve("shaders"))
                }
            }
        }
        return candidates.firstOrNull { Files.isDirectory(it) }
    }

    private fun findLibrary(dir: Path, libName: String): Path? {
        if (!Files.isDirectory(dir)) return null
        val direct = dir.resolve(libName)
        if (Files.isRegularFile(direct)) return direct
        return Files.walk(dir, 3).use { stream ->
            stream.filter { it.fileName.toString().equals(libName, ignoreCase = true) && Files.isRegularFile(it) }
                .findFirst().orElse(null)
        }
    }
}
