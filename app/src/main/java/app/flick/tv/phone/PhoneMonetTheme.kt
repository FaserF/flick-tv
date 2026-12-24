// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.flick.tv.style.MaterialYouPrefsStore
import app.flick.tv.style.toM3ColorScheme
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouConfig
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTypography

private val FallbackDark = darkColorScheme(
    primary = Color(0xFF93C5FD),
    onPrimary = Color(0xFF0A192F),
    secondaryContainer = Color(0xFF1E3A5F),
    onSecondaryContainer = Color(0xFFE0F2FE),
    surface = Color(0xFF0B1220),
    surfaceContainerHigh = Color(0xFF162033),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = M3ExpressiveTokens.OnSurfaceMuted,
)

private val FallbackLight = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    surface = Color(0xFFF8FAFC),
    surfaceContainerHigh = FaserfDarkColors.Text,
    onSurface = M3ExpressiveTokens.SurfaceContainer,
    onSurfaceVariant = Color(0xFF475569),
)

val LocalMaterialYouConfig = compositionLocalOf { MaterialYouConfig() }
val LocalMaterialYouIsDark = compositionLocalOf { true }

/**
 * Resolves the active Material 3 [ColorScheme] from the unified [MaterialYouConfig]
 * (System Dynamic on API 31+, Wallpaper Extraction, or Basic Colors + Style/Contrast).
 */
@Composable
fun rememberResolvedMaterialYouScheme(
    useDynamicColor: Boolean,
    systemDark: Boolean = isSystemInDarkTheme(),
): Pair<ColorScheme, Boolean> {
    val context = LocalContext.current
    val store = remember(context) { MaterialYouPrefsStore.get(context) }
    val styleCfg by store.state.collectAsState()
    val darkTheme = when (styleCfg.themeMode) {
        MaterialYouThemeMode.SYSTEM -> systemDark
        MaterialYouThemeMode.DARK -> true
        MaterialYouThemeMode.LIGHT -> false
    }
    val scheme: ColorScheme = remember(useDynamicColor, darkTheme, styleCfg, context) {
        when {
            !useDynamicColor -> if (darkTheme) FallbackDark else FallbackLight
            styleCfg.colorSource == MaterialYouColorSource.SYSTEM_DYNAMIC &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            else -> {
                val seed = MaterialYouTonalEngine.resolveSeedArgb(styleCfg)
                MaterialYouTonalEngine.generate(
                    seedArgb = seed,
                    darkTheme = darkTheme,
                    style = styleCfg.paletteStyle,
                    contrast = styleCfg.contrast,
                ).toM3ColorScheme(darkTheme)
            }
        }
    }
    return scheme to darkTheme
}

/**
 * Android 12-17+ Material You Monet wrapper for the Smartphone Launcher shell & overlays.
 */
@Composable
fun PhoneMonetTheme(
    useDynamicColor: Boolean,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { MaterialYouPrefsStore.get(context) }
    val styleCfg by store.state.collectAsState()
    val (scheme, resolvedDark) = rememberResolvedMaterialYouScheme(useDynamicColor, darkTheme)
    CompositionLocalProvider(
        LocalMaterialYouConfig provides styleCfg,
        LocalMaterialYouIsDark provides resolvedDark,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = FaserfTypography,
            shapes = FaserfShapes,
            content = content,
        )
    }
}

/**
 * Applies real GPU `RenderEffect` blur on API 31+ high/mid glass tiers and
 * falls back cleanly to zero-cost translucent rendering on low-tier hardware.
 */
fun Modifier.phoneTieredBlur(tier: FaserfGlassTier, radius: Dp = 18.dp): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return when (tier) {
        FaserfGlassTier.ULTRA_LENS -> this.blur(radius)
        FaserfGlassTier.FROST_BLUR -> this.blur(radius * 0.65f)
        else -> this
    }
}
