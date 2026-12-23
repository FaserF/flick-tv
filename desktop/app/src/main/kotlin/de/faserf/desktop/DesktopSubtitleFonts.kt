package de.faserf.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Prepares bundled Noto CJK/Hangul subtitle fonts and user-imported fonts for libmpv (`--sub-fonts-dir`).
 *
 * Bundled resources live under `subtitle-fonts/`:
 * - `go-noto-current-regular.ttf` (living scripts + CJK ideographs)
 * - `go-noto-kurrent-hangul.ttf` (Hangul companion face)
 */
class DesktopSubtitleFonts(val importedDirectory: Path) {
    /** Copies bundled and user-imported font files into a private cache directory for libmpv/libass. */
    fun mpvDirectory(cacheDir: Path = DesktopCache.cacheDirectory().resolve("subtitle-fonts")): Path? = try {
        DesktopCache.createPrivateDirectories(cacheDir)
        for (name in APP_FONTS) {
            val stream = DesktopSubtitleFonts::class.java.getResourceAsStream("/subtitle-fonts/$name")
                ?: throw IOException("Missing bundled subtitle font resource: $name")
            stream.use { input ->
                Files.copy(input, cacheDir.resolve(name), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        if (Files.isDirectory(importedDirectory)) {
            Files.list(importedDirectory).use { stream ->
                stream.filter { it.isFontFile() }.forEach { font ->
                    Files.copy(font, cacheDir.resolve(font.fileName), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
        cacheDir
    } catch (e: IOException) {
        DesktopLog.w(TAG, e) { "Subtitle fonts setup failed; falling back to system fonts" }
        null
    }

    /** Lists user-imported font files available for subtitle rendering. */
    fun importedFonts(): List<Path> {
        if (!Files.isDirectory(importedDirectory)) return emptyList()
        return Files.list(importedDirectory).use { stream ->
            stream.filter { it.isFontFile() }.sorted().toList()
        }
    }

    private fun Path.isFontFile(): Boolean {
        if (!Files.isRegularFile(this)) return false
        val lower = fileName.toString().lowercase()
        return SUPPORTED_EXTENSIONS.any { lower.endsWith(it) }
    }

    companion object {
        private const val TAG = "SubtitleFonts"
        const val BUNDLED_FAMILY = "Go Noto Current-Regular"
        val APP_FONTS: List<String> = listOf("go-noto-current-regular.ttf", "go-noto-kurrent-hangul.ttf")
        private val SUPPORTED_EXTENSIONS = listOf(".ttf", ".otf", ".ttc")
    }
}
