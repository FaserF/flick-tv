package de.faserf.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Cross-platform Material You (M3 Expressive) + Glassmorphism design tokens.
 * Backed directly by `FaserfDarkColors` from `de.faserf:compose-designsystem` v10.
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

    // Core dark tonal Material You fallback palette (v10 FaserfDarkColors tokens)
    val SurfaceBase = FaserfDarkColors.Bg
    val SurfaceContainerLow = FaserfDarkColors.Surface
    val SurfaceContainer = FaserfDarkColors.Surface2
    val SurfaceContainerHigh = FaserfDarkColors.Surface3

    // Glassmorphism surface & hairline tokens (fast alpha-composited, zero RenderEffect lag on TV)
    val GlassFill = FaserfDarkColors.Surface2.copy(alpha = 0.32f)
    val GlassFillSubtle = FaserfDarkColors.Surface2.copy(alpha = 0.22f)
    val GlassFillStrong = FaserfDarkColors.Surface2.copy(alpha = 0.53f)
    val GlassHairline = FaserfDarkColors.Border.copy(alpha = 0.28f)
    val GlassHairlineStrong = FaserfDarkColors.Border.copy(alpha = 0.44f)

    // Directional scrim stops preserving open top wallpaper area
    val ScrimTop = FaserfDarkColors.Bg.copy(alpha = 0.32f)
    val ScrimMid = FaserfDarkColors.Bg.copy(alpha = 0.40f)
    val ScrimBottom = FaserfDarkColors.Bg.copy(alpha = 0.76f)

    // Accent palette (overridden dynamically on Android 12+ via Monet when enabled)
    val AccentPrimary = FaserfDarkColors.Info
    val AccentSecondary = Color(0xFF2DD4BF)
    val AccentTertiary = Color(0xFF818CF8)
    val AccentWarning = FaserfDarkColors.Warn
    val AccentPositive = FaserfDarkColors.Ok
    val AccentDanger = FaserfDarkColors.Err

    // Text hierarchy
    val OnSurface = FaserfDarkColors.Text
    val OnSurfaceMuted = FaserfDarkColors.TextMuted
    val OnSurfaceSubtle = FaserfDarkColors.TextSubtle

    // Motion & timing budgets (snappy on low-RAM TVs)
    const val TvTabFadeMs = 0
    const val PhoneTransitionMs = 180
}
