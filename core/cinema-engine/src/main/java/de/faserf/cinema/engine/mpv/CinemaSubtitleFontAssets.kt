// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Manages imported user custom `.ttf` / `.otf` subtitle font files alongside bundled
 * fallback fonts so libass/fontconfig can load them from the engine's `sub-fonts-dir`.
 */
class MpvSubtitleFontStore(private val fontsDir: File) {

    fun ensureDir(): File = fontsDir.apply { mkdirs() }

    fun listFonts(): List<File> =
        fontsDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase(Locale.ROOT) in ALLOWED_EXTENSIONS }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            .orEmpty()

    /** Imports raw font bytes into the store after sanitizing the filename and validating size/extension. */
    fun importFont(fileName: String, bytes: ByteArray): Result<File> = runCatching {
        val cleanName = sanitizeFontFileName(fileName)
        require(bytes.isNotEmpty() && bytes.size <= MAX_FONT_BYTES) {
            "Invalid font size (${bytes.size} bytes)"
        }
        val target = File(ensureDir(), cleanName)
        target.writeBytes(bytes)
        target
    }

    /** Imports a local `.ttf`/`.otf` font file into the store. */
    fun importFontFile(source: File, targetName: String? = null): Result<File> = runCatching {
        require(source.isFile) { "Font file does not exist: ${source.name}" }
        val size = source.length()
        require(size in 1L..MAX_FONT_BYTES.toLong()) { "Invalid font size ($size bytes)" }
        val cleanName = sanitizeFontFileName(targetName ?: source.name)
        val target = File(ensureDir(), cleanName)
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        target
    }

    /**
     * Copies all imported user fonts into the engine's active `sub-fonts-dir`
     * so libass resolves both bundled fallback and custom user fonts seamlessly.
     */
    fun syncInto(subFontsDir: File): Int {
        val fonts = listFonts()
        if (fonts.isEmpty()) return 0
        subFontsDir.mkdirs()
        var synced = 0
        for (font in fonts) {
            val dest = File(subFontsDir, font.name)
            if (dest.canonicalPath == font.canonicalPath) {
                synced++
                continue
            }
            if (!dest.isFile || dest.length() != font.length() || dest.lastModified() < font.lastModified()) {
                font.copyTo(dest, overwrite = true)
            }
            synced++
        }
        return synced
    }

    fun deleteFont(fileName: String): Boolean {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
            trimmed.contains("..") || trimmed.contains('/') || trimmed.contains('\\')
        ) {
            return false
        }
        val target = File(fontsDir, trimmed)
        return target.isFile && target.delete()
    }

    companion object {
        const val MAX_FONT_BYTES: Int = 25 * 1024 * 1024
        val ALLOWED_EXTENSIONS: Set<String> = setOf("ttf", "otf", "ttc", "woff", "woff2")

        internal fun sanitizeFontFileName(fileName: String): String {
            val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
            require(cleanName.isNotEmpty() && cleanName != "." && cleanName != ".." && !cleanName.contains("..")) {
                "Font file name must be a valid leaf filename"
            }
            val ext = cleanName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            require(ext in ALLOWED_EXTENSIONS) { "Unsupported font extension: .$ext" }
            return cleanName
        }
    }
}

/**
 * Extracts bundled Go Noto subtitle fallback fonts from `assets/cinema-engine/subtitle-fonts/`
 * into the app cache `sub-fonts-dir` and merges any user-imported custom `.ttf`/`.otf` fonts.
 */
object CinemaSubtitleFontAssets {
    private const val TAG = "CinemaSubtitleFonts"
    private const val ASSET_DIR = "cinema-engine/subtitle-fonts"
    private const val CACHE_DIR_NAME = "cinema-subtitle-fonts"
    private const val USER_DIR_NAME = "cinema-subtitle-fonts"

    fun userFontStore(context: Context): MpvSubtitleFontStore =
        MpvSubtitleFontStore(File(context.applicationContext.filesDir, USER_DIR_NAME))

    fun defaultSubFontsDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

    /**
     * Imports a user custom `.ttf`/`.otf` font into persistent storage and mirrors it
     * into [subFontsDir] (defaulting to the engine's `sub-fonts-dir`) so libass can use it immediately.
     */
    fun importUserFont(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        subFontsDir: File = defaultSubFontsDir(context),
        log: EngineLog = EngineLog(),
    ): Result<File> = userFontStore(context).importFont(fileName, bytes).onSuccess {
        runCatching { userFontStore(context).syncInto(subFontsDir) }
            .onFailure { log.w(TAG, "Failed syncing user subtitle font into sub-fonts-dir", it) }
    }

    /** Imports a local `.ttf`/`.otf` file into persistent storage and mirrors it into [subFontsDir]. */
    fun importUserFont(
        context: Context,
        source: File,
        subFontsDir: File = defaultSubFontsDir(context),
        log: EngineLog = EngineLog(),
    ): Result<File> = userFontStore(context).importFontFile(source).onSuccess {
        runCatching { userFontStore(context).syncInto(subFontsDir) }
            .onFailure { log.w(TAG, "Failed syncing user subtitle font into sub-fonts-dir", it) }
    }

    fun extract(context: Context, fallbackFamily: String? = null, log: EngineLog = EngineLog()): AndroidSubtitleFonts? {
        val appContext = context.applicationContext
        val entries = runCatching { appContext.assets.list(ASSET_DIR).orEmpty().toList() }
            .onFailure { log.w(TAG, "Failed listing subtitle font assets", it) }
            .getOrDefault(emptyList())

        val targetDir = defaultSubFontsDir(appContext).apply { mkdirs() }
        var availableCount = 0
        for (name in entries) {
            if (name.isBlank()) continue
            val outFile = File(targetDir, name)
            runCatching {
                val assetPath = "$ASSET_DIR/$name"
                appContext.assets.open(assetPath).use { input ->
                    val bytes = input.readBytes()
                    if (!outFile.isFile || outFile.length() != bytes.size.toLong()) {
                        outFile.writeBytes(bytes)
                    }
                    availableCount++
                }
            }.onFailure {
                log.w(TAG, "Skipped subtitle font asset '$name'", it)
            }
        }
        availableCount += runCatching { userFontStore(appContext).syncInto(targetDir) }
            .onFailure { log.w(TAG, "Failed syncing user subtitle fonts", it) }
            .getOrDefault(0)

        if (availableCount == 0) return null
        return AndroidSubtitleFonts(directoryPath = targetDir.absolutePath, fallbackFamily = fallbackFamily)
    }
}
