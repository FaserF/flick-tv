package de.faserf.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.tokens.FaserfBrandPresets
import de.faserf.tokens.FaserfDarkColors
import de.faserf.tokens.FaserfEcoAccents

/**
 * Cross-platform Material You (M3 Expressive) + Glassmorphism design tokens.
 * Backed directly by `FaserfDarkColors` from `de.faserf:design-tokens` v11.
 *
 * Designed for Android 11+ TV (tonal dark glass, zero heavy blur overhead) and
 * Android 12-17+ Phones (layered over dynamic Monet color schemes).
 */
object M3ExpressiveTokens {
    // Expressive shape radii
    val RadiusPill = 999.dp
    val RadiusXl = 28.dp
    val RadiusLg = 20.dp
    val RadiusMd = 16.dp
    val RadiusSm = 12.dp

    // Core dark tonal Material You fallback palette (v11 FaserfDarkColors tokens)
    val SurfaceBase = Color(FaserfDarkColors.Bg)
    val SurfaceContainerLow = Color(FaserfDarkColors.Surface)
    val SurfaceContainer = Color(FaserfDarkColors.Surface2)
    val SurfaceContainerHigh = Color(FaserfDarkColors.Surface3)

    // Glassmorphism surface & hairline tokens (fast alpha-composited, zero RenderEffect lag on TV)
    val GlassFill = SurfaceContainer.copy(alpha = 0.32f)
    val GlassFillSubtle = SurfaceContainer.copy(alpha = 0.22f)
    val GlassFillStrong = SurfaceContainer.copy(alpha = 0.53f)
    val GlassHairline = Color(FaserfDarkColors.Border).copy(alpha = 0.28f)
    val GlassHairlineStrong = Color(FaserfDarkColors.Border).copy(alpha = 0.44f)

    // Directional scrim stops preserving open top wallpaper area
    val ScrimTop = SurfaceBase.copy(alpha = 0.32f)
    val ScrimMid = SurfaceBase.copy(alpha = 0.40f)
    val ScrimBottom = SurfaceBase.copy(alpha = 0.76f)

    // Accent palette (overridden dynamically on Android 12+ via Monet when enabled)
    val AccentPrimary = Color(FaserfDarkColors.Info)
    val AccentSecondary = Color(FaserfEcoAccents.Infra.accentTextDark)
    val AccentTertiary = Color(FaserfBrandPresets.IndigoEmerald.accentTextDark)
    val AccentWarning = Color(FaserfDarkColors.Warn)
    val AccentPositive = Color(FaserfDarkColors.Ok)
    val AccentDanger = Color(FaserfDarkColors.Err)

    // Text hierarchy
    val OnSurface = Color(FaserfDarkColors.Text)
    val OnSurfaceMuted = Color(FaserfDarkColors.TextMuted)
    val OnSurfaceSubtle = Color(FaserfDarkColors.TextSubtle)

    // Motion & timing budgets (snappy on low-RAM TVs)
    const val TvTabFadeMs = 0
    const val PhoneTransitionMs = 180
}
