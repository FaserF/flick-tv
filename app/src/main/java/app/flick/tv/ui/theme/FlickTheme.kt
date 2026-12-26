package app.flick.tv.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.flick.tv.phone.LocalMaterialYouConfig
import app.flick.tv.phone.LocalMaterialYouIsDark
import app.flick.tv.style.MaterialYouPrefsStore
import app.flick.tv.style.toTvColorScheme
import de.faserf.designsystem.tokens.LocalFaserfEco
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LocalContentColor as M3LocalContentColor
import androidx.compose.material3.MaterialTheme as M3MaterialTheme
import androidx.compose.material3.darkColorScheme as m3DarkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import app.flick.tv.style.toM3ColorScheme
import app.flick.tv.themes.AppearanceSettings
import app.flick.tv.themes.ThemeCatalog
import app.flick.tv.themes.ThemePalette
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.faserfTypography

object FlickColors {
    val Background: Color @Composable get() = MaterialTheme.colorScheme.background
    val Surface: Color @Composable get() = MaterialTheme.colorScheme.surface
    val SurfaceRaised: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
    val Foreground: Color @Composable get() = MaterialTheme.colorScheme.onBackground
    val Secondary: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val FocusBackground: Color @Composable get() = MaterialTheme.colorScheme.inverseSurface
    val FocusForeground: Color @Composable get() = MaterialTheme.colorScheme.inverseOnSurface
}

private fun ThemePalette.colorScheme() = darkColorScheme(
    primary = Color(focusBackground),
    onPrimary = Color(focusForeground),
    secondary = Color(secondary),
    onSecondary = Color(focusForeground),
    background = Color(background),
    onBackground = Color(foreground),
    surface = Color(surface),
    onSurface = Color(foreground),
    surfaceVariant = Color(surfaceRaised),
    onSurfaceVariant = Color(secondary),
    inverseSurface = Color(focusBackground),
    inverseOnSurface = Color(focusForeground),
    surfaceTint = Color.Transparent,
)

private fun ThemePalette.m3ColorScheme(): androidx.compose.material3.ColorScheme {
    val bg = Color(background)
    val srf = Color(surface)
    val raised = Color(surfaceRaised)
    val fg = Color(foreground)
    val sec = Color(secondary)
    val prim = Color(focusBackground)
    val onPrim = Color(focusForeground)
    return m3DarkColorScheme(
        primary = prim,
        onPrimary = onPrim,
        primaryContainer = lerp(srf, prim, 0.2f),
        onPrimaryContainer = fg,
        secondary = sec,
        onSecondary = onPrim,
        secondaryContainer = lerp(srf, sec, 0.22f),
        onSecondaryContainer = fg,
        background = bg,
        onBackground = fg,
        surface = srf,
        onSurface = fg,
        surfaceVariant = raised,
        onSurfaceVariant = sec,
        surfaceContainerLowest = bg,
        surfaceContainerLow = lerp(bg, srf, 0.6f),
        surfaceContainer = srf,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = lerp(raised, fg, 0.08f),
        inverseSurface = prim,
        inverseOnSurface = onPrim,
        outline = sec.copy(alpha = 0.45f),
        outlineVariant = fg.copy(alpha = 0.14f),
        surfaceTint = Color.Transparent,
    )
}

private fun androidx.compose.material3.Typography.toTvTypography(): Typography = Typography(
    displayLarge = displayLarge,
    displayMedium = displayMedium,
    displaySmall = displaySmall,
    headlineLarge = headlineLarge,
    headlineMedium = headlineMedium,
    headlineSmall = headlineSmall,
    titleLarge = titleLarge,
    titleMedium = titleMedium,
    titleSmall = titleSmall,
    bodyLarge = bodyLarge,
    bodyMedium = bodyMedium,
    bodySmall = bodySmall,
    labelLarge = labelLarge,
    labelMedium = labelMedium,
    labelSmall = labelSmall,
)

@Composable
internal fun homeMetadataStyle(scale: Float): TextStyle = MaterialTheme.typography.bodySmall.copy(
    fontSize = 14.sp * scale, lineHeight = 20.sp * scale,
)

private fun dynamicMonetColorScheme(context: android.content.Context) = darkColorScheme(
    primary = Color(context.getColor(android.R.color.system_accent1_200)),
    onPrimary = Color(context.getColor(android.R.color.system_accent1_800)),
    secondary = Color(context.getColor(android.R.color.system_accent2_200)),
    onSecondary = Color(context.getColor(android.R.color.system_accent2_800)),
    background = Color(context.getColor(android.R.color.system_neutral1_900)),
    onBackground = Color(context.getColor(android.R.color.system_neutral1_50)),
    surface = Color(context.getColor(android.R.color.system_neutral1_800)),
    onSurface = Color(context.getColor(android.R.color.system_neutral1_50)),
    surfaceVariant = Color(context.getColor(android.R.color.system_neutral2_800)),
    onSurfaceVariant = Color(context.getColor(android.R.color.system_neutral2_200)),
    inverseSurface = Color(context.getColor(android.R.color.system_accent1_100)),
    inverseOnSurface = Color(context.getColor(android.R.color.system_accent1_900)),
    surfaceTint = Color.Transparent,
)

@Composable
fun FlickTheme(
    largeText: Boolean = false,
    appearance: AppearanceSettings = AppearanceSettings(),
    useDynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val styleStore = remember(context) { MaterialYouPrefsStore.get(context) }
    val styleCfg by styleStore.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (styleCfg.themeMode) {
        MaterialYouThemeMode.SYSTEM -> systemDark
        MaterialYouThemeMode.DARK -> true
        MaterialYouThemeMode.LIGHT -> false
    }
    val (colors, m3Colors) = remember(appearance, useDynamicColor, styleCfg, context, isDark) {
        if (!useDynamicColor) {
            val palette = ThemeCatalog.resolve(appearance).colors
            palette.colorScheme() to palette.m3ColorScheme()
        } else if (styleCfg.colorSource == MaterialYouColorSource.SYSTEM_DYNAMIC &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            runCatching {
                val m3 = (if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).copy(
                    surfaceTint = Color.Transparent,
                )
                dynamicMonetColorScheme(context) to m3
            }.getOrElse {
                val seed = MaterialYouTonalEngine.resolveSeedArgb(styleCfg)
                val monet = MaterialYouTonalEngine.generate(seed, isDark, styleCfg.paletteStyle, styleCfg.contrast)
                monet.toTvColorScheme() to monet.toM3ColorScheme(darkTheme = isDark)
            }
        } else {
            val seed = MaterialYouTonalEngine.resolveSeedArgb(styleCfg)
            val monet = MaterialYouTonalEngine.generate(seed, isDark, styleCfg.paletteStyle, styleCfg.contrast)
            monet.toTvColorScheme() to monet.toM3ColorScheme(darkTheme = isDark)
        }
    }
    val isOled = isDark && m3Colors.background == Color.Black
    val m3Typography = remember(largeText) { faserfTypography(largeText = largeText) }
    val tvTypography = remember(m3Typography) { m3Typography.toTvTypography() }
    MaterialTheme(colorScheme = colors, typography = tvTypography) {
        M3MaterialTheme(
            colorScheme = m3Colors,
            typography = m3Typography,
            shapes = FaserfShapes,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides m3Colors.onBackground,
                M3LocalContentColor provides m3Colors.onBackground,
                LocalFaserfIsDark provides isDark,
                LocalFaserfIsOled provides isOled,
                LocalFaserfEco provides FaserfEco.APP,
                LocalMaterialYouConfig provides styleCfg,
                LocalMaterialYouIsDark provides isDark,
                content = content,
            )
        }
    }
}

/** Shared TV overlay theme inheriting the centralized [FaserfTypography] scale verbatim. */
@Composable
internal fun TvOverlayTheme(content: @Composable () -> Unit) {
    content()
}
