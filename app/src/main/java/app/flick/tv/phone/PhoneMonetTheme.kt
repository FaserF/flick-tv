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
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTypography
import de.faserf.designsystem.tokens.LocalFaserfEco
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled

private val FallbackDark = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF283A5A),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondaryContainer = Color(0xFF333842),
    onSecondaryContainer = Color(0xFFE0E3EB),
    background = Color(0xFF121316),
    onBackground = Color(0xFFE6E8EE),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFE6E8EE),
    surfaceContainerLowest = Color(0xFF121316),
    surfaceContainerLow = Color(0xFF181A1F),
    surfaceContainer = Color(0xFF1D2025),
    surfaceContainerHigh = Color(0xFF252830),
    surfaceContainerHighest = Color(0xFF2D313B),
    onSurfaceVariant = Color(0xFFA7AEBC),
    outline = Color(0xFF474C59),
    outlineVariant = Color(0xFF353944),
)

private val FallbackLight = lightColorScheme(
    primary = Color(0xFF1A56DB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF062E6F),
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    background = Color(0xFFF4F5F8),
    onBackground = Color(0xFF191C21),
    surface = Color(0xFFF4F5F8),
    onSurface = Color(0xFF191C21),
    surfaceContainerLowest = Color(0xFFF4F5F8),
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFECEFF4),
    surfaceContainerHighest = Color(0xFFE2E6EE),
    onSurfaceVariant = Color(0xFF565D6B),
    outline = Color(0xFF7B8291),
    outlineVariant = Color(0xFFD2D7E2),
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
    val isOled = resolvedDark && scheme.background == Color.Black
    CompositionLocalProvider(
        LocalMaterialYouConfig provides styleCfg,
        LocalMaterialYouIsDark provides resolvedDark,
        LocalFaserfIsDark provides resolvedDark,
        LocalFaserfIsOled provides isOled,
        LocalFaserfEco provides FaserfEco.APP,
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
