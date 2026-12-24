// SPDX-License-Identifier: MIT
package de.faserf.desktop.style

import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DesktopWallpaperStyleStoreTest {
    @Test
    fun roundTripsDesktopStyleStateToJsonFile() {
        val temp = File.createTempFile("wallpaper_style_test", ".json")
        try {
            val sample = DesktopWallpaperStyleState(
                style = DesktopWallpaperStyleStore.current.style.copy(
                    themeMode = MaterialYouThemeMode.LIGHT,
                    paletteStyle = MaterialYouPaletteStyle.VIBRANT,
                    contrast = MaterialYouContrast.HIGH,
                    selectedSeedArgb = 0xFF5FA777.toInt(),
                ),
                selectedWallpaperId = "fern-after-rain",
                customWallpaperPath = "/tmp/sample.png",
                dimAmount = 0.35f,
                blurAmount = 0.45f,
                dynamicEnabled = true,
            )
            DesktopWallpaperStyleStore.saveTo(temp, sample)
            val restored = DesktopWallpaperStyleStore.loadFrom(temp)
            assertEquals(sample.style.themeMode, restored.style.themeMode)
            assertEquals(sample.style.paletteStyle, restored.style.paletteStyle)
            assertEquals(sample.style.contrast, restored.style.contrast)
            assertEquals(sample.selectedWallpaperId, restored.selectedWallpaperId)
            assertEquals(sample.dimAmount, restored.dimAmount, 0.001f)
            assertEquals(sample.blurAmount, restored.blurAmount, 0.001f)
        } finally {
            temp.delete()
        }
    }
}
