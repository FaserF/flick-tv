// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.phone.SmartSpaceSurfaceStyle

@Immutable
data class SmartSpacePalette(
    val useDarkText: Boolean,
    val primaryText: Color,
    val secondaryText: Color,
    val iconTint: Color,
    val urgentTint: Color,
    val chipBg: Color,
    val chipFg: Color,
    val containerColor: Color,
    val borderColor: Color,
    val textShadow: Shadow?,
)

/**
 * Live wallpaper-luminance aware palette for Universal SmartSpace (At a Glance).
 * Evaluates `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` (`HINT_SUPPORTS_DARK_TEXT`)
 * on API 27+ with a live change listener so typography stays crisp on both light and dark wallpapers.
 */
@Composable
fun rememberSmartSpacePalette(surfaceStyle: SmartSpaceSurfaceStyle): SmartSpacePalette {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var supportsDarkText by remember { mutableStateOf(readSupportsDarkText(context)) }

    DisposableEffect(context) {
        if (Build.VERSION.SDK_INT < 27) return@DisposableEffect onDispose {}
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return@DisposableEffect onDispose {}
        val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
            if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                supportsDarkText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    colors?.let { (it.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0 } ?: false
                } else {
                    false
                }
            }
        }
        runCatching { wm.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper())) }
        onDispose { runCatching { wm.removeOnColorsChangedListener(listener) } }
    }

    return remember(supportsDarkText, surfaceStyle, cs) {
        when (surfaceStyle) {
            SmartSpaceSurfaceStyle.ADAPTIVE_BORDERLESS, SmartSpaceSurfaceStyle.ULTRA_COMPACT -> {
                if (supportsDarkText) {
                    SmartSpacePalette(
                        useDarkText = true,
                        primaryText = Color(0xFF0F172A),
                        secondaryText = Color(0xFF1E293B).copy(alpha = 0.84f),
                        iconTint = Color(0xFF0F172A).copy(alpha = 0.85f),
                        urgentTint = Color(0xFFC2410C),
                        chipBg = Color(0xFF0F172A).copy(alpha = 0.14f),
                        chipFg = Color(0xFF0F172A),
                        containerColor = Color.Transparent,
                        borderColor = Color.Transparent,
                        textShadow = null,
                    )
                } else {
                    SmartSpacePalette(
                        useDarkText = false,
                        primaryText = Color.White,
                        secondaryText = Color.White.copy(alpha = 0.84f),
                        iconTint = cs.primary,
                        urgentTint = Color(0xFFFDBA74),
                        chipBg = cs.primary,
                        chipFg = cs.onPrimary,
                        containerColor = Color.Transparent,
                        borderColor = Color.Transparent,
                        textShadow = Shadow(color = Color(0xAA000000), offset = Offset(0f, 1.5f), blurRadius = 6f),
                    )
                }
            }
            SmartSpaceSurfaceStyle.LIQUID_GLASS_PILL -> SmartSpacePalette(
                useDarkText = false,
                primaryText = Color.White,
                secondaryText = Color(0xFFE2E8F0),
                iconTint = cs.primary,
                urgentTint = Color(0xFFFDBA74),
                chipBg = cs.primary,
                chipFg = cs.onPrimary,
                containerColor = Color(0xFF0B1120).copy(alpha = 0.56f),
                borderColor = Color.White.copy(alpha = 0.18f),
                textShadow = null,
            )
            SmartSpaceSurfaceStyle.RICH_SMART_CARD -> SmartSpacePalette(
                useDarkText = false,
                primaryText = Color.White,
                secondaryText = Color.White.copy(alpha = 0.80f),
                iconTint = cs.primary,
                urgentTint = Color(0xFFFB923C),
                chipBg = Color.White.copy(alpha = 0.14f),
                chipFg = Color.White,
                containerColor = Color(0xFF0E1525).copy(alpha = 0.44f),
                borderColor = Color.White.copy(alpha = 0.14f),
                textShadow = null,
            )
        }
    }
}

private fun readSupportsDarkText(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    return runCatching {
        val wm = WallpaperManager.getInstance(context)
        val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return false
        (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
    }.getOrDefault(false)
}
