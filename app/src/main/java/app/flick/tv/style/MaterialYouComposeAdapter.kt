// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.common.FaserfLogger
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.MonetPaletteArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Adapts pure-JVM [MonetPaletteArgb] palettes from `de.faserf:wallpaper-style-core`
 * into Compose Material 3 (Phone/Overlays) and Android TV Material 3 color schemes.
 */
fun MonetPaletteArgb.toM3ColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) {
    darkColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(onTertiaryContainer),
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceContainerLowest = Color(surfaceContainerLowest),
        surfaceContainerLow = Color(surfaceContainerLow),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh),
        surfaceContainerHighest = Color(surfaceContainerHighest),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        scrim = Color(scrim),
    )
} else {
    lightColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(onTertiaryContainer),
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceContainerLowest = Color(surfaceContainerLowest),
        surfaceContainerLow = Color(surfaceContainerLow),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh),
        surfaceContainerHighest = Color(surfaceContainerHighest),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        scrim = Color(scrim),
    )
}

fun MonetPaletteArgb.toTvColorScheme(): androidx.tv.material3.ColorScheme =
    androidx.tv.material3.darkColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        surfaceTint = Color.Transparent,
    )

/**
 * Extracts up to 4 harmonious seed colors from any active wallpaper URI (built-in
 * resource, gallery content URI, or HTTP URL) using Coil + `androidx.palette`.
 */
object WallpaperPaletteExtractor {
    suspend fun extractSeeds(context: Context, model: Any?): List<Int> = withContext(Dispatchers.IO) {
        if (model == null || (model is String && model.isBlank())) return@withContext emptyList()
        val loader = ImageLoader(context.applicationContext)
        val req = ImageRequest.Builder(context.applicationContext)
            .data(model)
            .size(128, 128)
            .allowHardware(false)
            .build()
        val bitmap: Bitmap = runCatching {
            val res = loader.execute(req)
            if (res is SuccessResult) (res.drawable as? BitmapDrawable)?.bitmap else null
        }.onFailure { err ->
            FaserfLogger.d("WallpaperPalette", "Palette load skipped: ${err.message}")
        }.getOrNull() ?: return@withContext emptyList()

        withContext(Dispatchers.Default) {
            runCatching {
                val palette = Palette.from(bitmap).maximumColorCount(16).generate()
                val candidates = listOfNotNull(
                    palette.vibrantSwatch?.rgb,
                    palette.dominantSwatch?.rgb,
                    palette.mutedSwatch?.rgb,
                    palette.lightVibrantSwatch?.rgb,
                    palette.darkVibrantSwatch?.rgb,
                    palette.lightMutedSwatch?.rgb,
                )
                val distinct = mutableListOf<Int>()
                for (argb in candidates) {
                    val opaque = argb or 0xFF000000.toInt()
                    val tooClose = distinct.any { existing -> colorDistance(existing, opaque) < 42 }
                    if (!tooClose) distinct.add(opaque)
                    if (distinct.size >= 4) break
                }
                if (distinct.isNotEmpty()) distinct else listOf(MaterialYouTonalEngine.DEFAULT_SEED_ARGB)
            }.onFailure { err ->
                FaserfLogger.w("WallpaperPalette", "Palette extraction failed", err)
            }.getOrDefault(emptyList())
        }
    }

    private fun colorDistance(a: Int, b: Int): Int {
        val dr = ((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF)
        val dg = ((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble()).toInt()
    }
}
