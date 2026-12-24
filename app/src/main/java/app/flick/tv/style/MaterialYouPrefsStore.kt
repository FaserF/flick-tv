// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.content.Context
import android.content.SharedPreferences
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouConfig
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.WallpaperStyleJsonCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Android singleton persisting unified [MaterialYouConfig] preferences shared by
 * Phone ([PhoneMonetTheme]), Android TV ([FlickTheme]), and Wallpaper & Style hub.
 */
class MaterialYouPrefsStore private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<MaterialYouConfig> = _state.asStateFlow()

    val current: MaterialYouConfig get() = _state.value

    private fun load(): MaterialYouConfig {
        val raw = prefs.getString(KEY_JSON, null) ?: return MaterialYouConfig()
        return runCatching { WallpaperStyleJsonCodec.decodeConfig(JSONObject(raw)) }
            .getOrDefault(MaterialYouConfig())
    }

    fun update(transform: (MaterialYouConfig) -> MaterialYouConfig) {
        val next = transform(_state.value)
        if (next == _state.value) return
        prefs.edit().putString(KEY_JSON, WallpaperStyleJsonCodec.encodeConfig(next).toString()).apply()
        _state.value = next
    }

    fun setExtractedSeeds(seeds: List<Int>) {
        val cleaned = seeds.distinct().take(4)
        if (cleaned.isEmpty()) return
        update { cur ->
            val clampedIdx = cur.selectedWallpaperSwatchIndex.coerceIn(0, cleaned.lastIndex)
            cur.copy(extractedSeeds = cleaned, selectedWallpaperSwatchIndex = clampedIdx)
        }
    }

    fun setThemeMode(mode: MaterialYouThemeMode) = update { it.copy(themeMode = mode) }
    fun setColorSource(source: MaterialYouColorSource) = update { it.copy(colorSource = source) }
    fun setPaletteStyle(style: MaterialYouPaletteStyle) = update { it.copy(paletteStyle = style) }
    fun setContrast(contrast: MaterialYouContrast) = update { it.copy(contrast = contrast) }
    fun selectBasicSeed(argb: Int) = update {
        it.copy(colorSource = MaterialYouColorSource.BASIC_COLOR, selectedSeedArgb = argb)
    }

    fun selectWallpaperSwatch(index: Int) = update { cur ->
        val safeIdx = if (cur.extractedSeeds.isEmpty()) 0 else index.coerceIn(0, cur.extractedSeeds.lastIndex)
        cur.copy(colorSource = MaterialYouColorSource.WALLPAPER_EXTRACT, selectedWallpaperSwatchIndex = safeIdx)
    }

    fun resolvedSeedArgb(): Int = MaterialYouTonalEngine.resolveSeedArgb(_state.value)

    companion object {
        private const val PREFS_NAME = "material_you_style_v1"
        private const val KEY_JSON = "config_json"

        @Volatile
        private var instance: MaterialYouPrefsStore? = null

        fun get(context: Context): MaterialYouPrefsStore =
            instance ?: synchronized(this) {
                instance ?: MaterialYouPrefsStore(context.applicationContext).also { instance = it }
            }
    }
}
