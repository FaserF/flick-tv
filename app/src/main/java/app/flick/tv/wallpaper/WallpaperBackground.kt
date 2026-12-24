// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.wallpaper

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntSize
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier

/**
 * Hardware-backed wallpaper crossfade host powered by [SmoothBackdropLayer]:
 * - Caps decoded frames at 1080p (phone) / 720p (TV)
 * - Keeps the old wallpaper opaque until the new frame decodes (zero black dip)
 * - Uses GPU-drawn static readability scrim outside the image layer
 */
@Composable
fun WallpaperBackground(
    photo: WallpaperPhoto?,
    dimAmount: Float,
    modifier: Modifier = Modifier,
    browseDirection: Int = 1,
    cornerSpotlight: Boolean = false,
    prefetchUris: List<String> = emptyList(),
) {
    val dim = dimAmount.takeIf { it.isFinite() }?.coerceIn(0f, 0.7f) ?: 0.18f
    val filter = remember(dim) {
        val brightness = 1f - dim
        ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) })
    }
    val config = LocalConfiguration.current
    val isTv = (config.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    val glassTier = LocalFaserfGlassTier.current
    val driftEnabled = glassTier != FaserfGlassTier.OLED_ZERO_BLUR
    val fallbackBrush = remember {
        Brush.verticalGradient(listOf(Color(0xFF243448), Color(0xFF111720)))
    }
    val shadeBrush = remember {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.78f),
            0.16f to Color.Black.copy(alpha = 0.65f),
            0.46f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.86f),
        )
    }

    BoxWithConstraints(modifier.background(fallbackBrush)) {
        val target = capWallpaperDecodeSize(constraints.maxWidth, constraints.maxHeight, isTv)
        SmoothBackdropLayer(
            model = photo?.uri,
            targetSize = target,
            colorFilter = filter,
            browseDirection = browseDirection,
            driftEnabled = driftEnabled,
            cornerSpotlight = isTv && cornerSpotlight,
            fallbackColor = Color.Transparent,
            prefetchModels = prefetchUris,
        )
        Box(modifier = Modifier.fillMaxSize().drawBehind { drawRect(shadeBrush) })
    }
}

internal fun capWallpaperDecodeSize(widthPx: Int, heightPx: Int, isTv: Boolean): IntSize {
    val maxLong = if (isTv) 1280 else 1920
    val maxShort = if (isTv) 720 else 1080
    val w = widthPx.coerceAtLeast(1)
    val h = heightPx.coerceAtLeast(1)
    val isLandscape = w >= h
    val capW = if (isLandscape) maxLong else maxShort
    val capH = if (isLandscape) maxShort else maxLong
    return IntSize(w.coerceAtMost(capW), h.coerceAtMost(capH))
}
