package de.faserf.cinema.engine.mpv

import android.content.Context
import java.io.File

/**
 * Extracts bundled Go Noto subtitle fallback fonts from `assets/cinema-engine/subtitle-fonts/`
 * into the app cache directory so libass/fontconfig can load Unicode glyphs offline.
 */
object CinemaSubtitleFontAssets {
    private const val TAG = "CinemaSubtitleFonts"
    private const val ASSET_DIR = "cinema-engine/subtitle-fonts"
    private const val CACHE_DIR_NAME = "cinema-subtitle-fonts"

    fun extract(context: Context, fallbackFamily: String? = null, log: EngineLog = EngineLog()): AndroidSubtitleFonts? {
        val appContext = context.applicationContext
        val entries = runCatching { appContext.assets.list(ASSET_DIR).orEmpty().toList() }
            .onFailure { log.w(TAG, "Failed listing subtitle font assets", it) }
            .getOrDefault(emptyList())
        if (entries.isEmpty()) return null

        val targetDir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        var extractedCount = 0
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
                    extractedCount++
                }
            }.onFailure {
                log.w(TAG, "Skipped subtitle font asset '$name'", it)
            }
        }
        if (extractedCount == 0) return null
        return AndroidSubtitleFonts(directoryPath = targetDir.absolutePath, fallbackFamily = fallbackFamily)
    }
}
