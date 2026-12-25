// SPDX-License-Identifier: MIT
package de.faserf.desktop.style

import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouConfig
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.WallpaperCatalogRegistry
import de.faserf.wallpaperstyle.WallpaperStyleJsonCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

data class DesktopWallpaperStyleState(
    val style: MaterialYouConfig = MaterialYouConfig(
        themeMode = MaterialYouThemeMode.DARK,
        colorSource = MaterialYouColorSource.BASIC_COLOR,
    ),
    val selectedWallpaperId: String = WallpaperCatalogRegistry.entries.first().id,
    val customWallpaperPath: String = "",
    val dimAmount: Float = 0.18f,
    val blurAmount: Float = 0f,
    val dynamicEnabled: Boolean = true,
    val spatialDepthMode: String = "subtle",
)

/**
 * Persists unified Wallpaper & Material You preferences for Windows/Linux/macOS Desktop
 * using the exact same `de.faserf:wallpaper-style-core` engine as Android Phone & TV.
 */
object DesktopWallpaperStyleStore {
    private val defaultFile: File by lazy {
        File(System.getProperty("user.home"), ".faserf/wallpaper_style.json")
    }
    private val _state = MutableStateFlow(loadFrom(defaultFile))
    val state: StateFlow<DesktopWallpaperStyleState> = _state.asStateFlow()

    val current: DesktopWallpaperStyleState get() = _state.value

    fun update(transform: (DesktopWallpaperStyleState) -> DesktopWallpaperStyleState) {
        val next = transform(_state.value).let { s ->
            s.copy(
                dimAmount = s.dimAmount.coerceIn(0f, 0.7f),
                blurAmount = s.blurAmount.coerceIn(0f, 1f),
            )
        }
        _state.value = next
        saveTo(defaultFile, next)
    }

    fun selectWallpaper(id: String) = update { cur ->
        val entry = WallpaperCatalogRegistry.findById(id)
        cur.copy(
            selectedWallpaperId = id,
            style = if (entry != null) cur.style.copy(extractedSeeds = listOf(entry.accentHintArgb)) else cur.style,
        )
    }

    fun setThemeMode(mode: MaterialYouThemeMode) = update { it.copy(style = it.style.copy(themeMode = mode)) }
    fun setPaletteStyle(style: MaterialYouPaletteStyle) = update { it.copy(style = it.style.copy(paletteStyle = style)) }
    fun setContrast(contrast: MaterialYouContrast) = update { it.copy(style = it.style.copy(contrast = contrast)) }
    fun selectBasicSeed(argb: Int) = update {
        it.copy(style = it.style.copy(colorSource = MaterialYouColorSource.BASIC_COLOR, selectedSeedArgb = argb))
    }

    fun encode(state: DesktopWallpaperStyleState): JSONObject = JSONObject()
        .put("style", WallpaperStyleJsonCodec.encodeConfig(state.style))
        .put("selectedWallpaperId", state.selectedWallpaperId)
        .put("customWallpaperPath", state.customWallpaperPath)
        .put("dimAmount", state.dimAmount.toDouble())
        .put("blurAmount", state.blurAmount.toDouble())
        .put("dynamicEnabled", state.dynamicEnabled)
        .put("spatialDepthMode", normalizeSpatialDepthMode(state.spatialDepthMode))

    fun decode(json: JSONObject): DesktopWallpaperStyleState {
        val styleJson = json.optJSONObject("style")
        val style = if (styleJson != null) {
            WallpaperStyleJsonCodec.decodeConfig(styleJson)
        } else {
            MaterialYouConfig(themeMode = MaterialYouThemeMode.DARK, colorSource = MaterialYouColorSource.BASIC_COLOR)
        }
        return DesktopWallpaperStyleState(
            style = style,
            selectedWallpaperId = json.optString("selectedWallpaperId", WallpaperCatalogRegistry.entries.first().id),
            customWallpaperPath = json.optString("customWallpaperPath", ""),
            dimAmount = json.optDouble("dimAmount", 0.18).toFloat().coerceIn(0f, 0.7f),
            blurAmount = json.optDouble("blurAmount", 0.0).toFloat().coerceIn(0f, 1f),
            dynamicEnabled = json.optBoolean("dynamicEnabled", true),
            spatialDepthMode = normalizeSpatialDepthMode(json.optString("spatialDepthMode", "subtle")),
        )
    }

    private fun normalizeSpatialDepthMode(raw: String): String = when (raw.trim().lowercase()) {
        "off", "subtle", "expressive" -> raw.trim().lowercase()
        else -> "subtle"
    }

    internal fun loadFrom(file: File): DesktopWallpaperStyleState = runCatching {
        if (!file.exists()) return DesktopWallpaperStyleState()
        decode(JSONObject(file.readText(Charsets.UTF_8)))
    }.getOrDefault(DesktopWallpaperStyleState())

    internal fun saveTo(file: File, state: DesktopWallpaperStyleState) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(encode(state).toString(2), Charsets.UTF_8)
        }
    }

    fun resolveSeedArgb(state: DesktopWallpaperStyleState = current): Int =
        MaterialYouTonalEngine.resolveSeedArgb(state.style)
}
