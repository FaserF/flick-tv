package de.faserf.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Cross-platform Material You (M3 Expressive) + Glassmorphism design tokens.
 * Mirrors `FaserF/repo-template` `shared/design/m3-expressive-tokens.json`.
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

    // Core dark tonal Material You fallback palette
    val SurfaceBase = Color(0xFF020617)
    val SurfaceContainerLow = Color(0xFF07111F)
    val SurfaceContainer = Color(0xFF0F172A)
    val SurfaceContainerHigh = Color(0xFF1E293B)

    // Glassmorphism surface & hairline tokens (fast alpha-composited, zero RenderEffect lag on TV)
    val GlassFill = Color(0x520F172A)
    val GlassFillSubtle = Color(0x380F172A)
    val GlassFillStrong = Color(0x880F172A)
    val GlassHairline = Color(0x28FFFFFF)
    val GlassHairlineStrong = Color(0x3DFFFFFF)

    // Directional scrim stops preserving open top wallpaper area
    val ScrimTop = Color(0x52020617)
    val ScrimMid = Color(0x66020617)
    val ScrimBottom = Color(0xC2020617)

    // Accent palette (overridden dynamically on Android 12+ via Monet when enabled)
    val AccentPrimary = Color(0xFF38BDF8)
    val AccentSecondary = Color(0xFF2DD4BF)
    val AccentTertiary = Color(0xFF818CF8)
    val AccentWarning = Color(0xFFF59E0B)
    val AccentPositive = Color(0xFF22C55E)
    val AccentDanger = Color(0xFFFB7185)

    // Text hierarchy
    val OnSurface = Color(0xFFFFFFFF)
    val OnSurfaceMuted = Color(0xFFCBD5E1)
    val OnSurfaceSubtle = Color(0xFF94A3B8)

    // Motion & timing budgets (Projectivy-grade snappy on low-RAM TVs)
    const val TvTabFadeMs = 0
    const val PhoneTransitionMs = 180
}
