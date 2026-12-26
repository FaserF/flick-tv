// SPDX-License-Identifier: MIT
package app.flick.tv.style

import androidx.compose.runtime.Immutable
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode

/**
 * Curated Android 17 QPR3 / 18 Beta Material 3 Expressive theme packs
 * for the visual "Wallpaper & style" hub.
 */
@Immutable
data class WallpaperThemePack(
    val id: String,
    val label: String,
    val subtitle: String,
    val previewHex: Long,
    val secondaryHex: Long,
    val colorSource: MaterialYouColorSource,
    val paletteStyle: MaterialYouPaletteStyle,
    val themeMode: MaterialYouThemeMode,
    val contrast: MaterialYouContrast = MaterialYouContrast.STANDARD,
    val seedArgb: Int = 0xFF6B8AE8.toInt(),
)

object WallpaperThemePacks {
    val all: List<WallpaperThemePack> = listOf(
        WallpaperThemePack(
            id = "monet_adaptive",
            label = "Monet Adaptive",
            subtitle = "Matches wallpaper colors",
            previewHex = 0xFFA8C7FA,
            secondaryHex = 0xFF283A5A,
            colorSource = MaterialYouColorSource.SYSTEM_DYNAMIC,
            paletteStyle = MaterialYouPaletteStyle.TONAL_SPOT,
            themeMode = MaterialYouThemeMode.SYSTEM,
        ),
        WallpaperThemePack(
            id = "midnight_slate",
            label = "Midnight Slate",
            subtitle = "Calm neutral charcoal",
            previewHex = 0xFF8AB4F8,
            secondaryHex = 0xFF1D2025,
            colorSource = MaterialYouColorSource.BASIC_COLOR,
            paletteStyle = MaterialYouPaletteStyle.MONOCHROME,
            themeMode = MaterialYouThemeMode.DARK,
            seedArgb = 0xFF8AB4F8.toInt(),
        ),
        WallpaperThemePack(
            id = "forest_calm",
            label = "Forest Calm",
            subtitle = "Soft botanical sage",
            previewHex = 0xFF8FD9A8,
            secondaryHex = 0xFF1B2E24,
            colorSource = MaterialYouColorSource.BASIC_COLOR,
            paletteStyle = MaterialYouPaletteStyle.TONAL_SPOT,
            themeMode = MaterialYouThemeMode.SYSTEM,
            seedArgb = 0xFF3F8F62.toInt(),
        ),
        WallpaperThemePack(
            id = "warm_terracotta",
            label = "Warm Terracotta",
            subtitle = "Soft clay & sand tones",
            previewHex = 0xFFF3C38B,
            secondaryHex = 0xFF3A281D,
            colorSource = MaterialYouColorSource.BASIC_COLOR,
            paletteStyle = MaterialYouPaletteStyle.VIBRANT,
            themeMode = MaterialYouThemeMode.SYSTEM,
            seedArgb = 0xFFC87D4B.toInt(),
        ),
        WallpaperThemePack(
            id = "iris_expressive",
            label = "Iris Expressive",
            subtitle = "Muted violet pastel",
            previewHex = 0xFFC5B3F2,
            secondaryHex = 0xFF2B243E,
            colorSource = MaterialYouColorSource.BASIC_COLOR,
            paletteStyle = MaterialYouPaletteStyle.EXPRESSIVE,
            themeMode = MaterialYouThemeMode.DARK,
            seedArgb = 0xFF7B61D4.toInt(),
        ),
    )
}
