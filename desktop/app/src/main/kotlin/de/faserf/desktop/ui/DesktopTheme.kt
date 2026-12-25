// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfDesktopPalette
import de.faserf.desktop.shell.FaserfDesktopTheme
import de.faserf.desktop.shell.FaserfGlassCard
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine

/**
 * FaserF v10 `oklch`-derived desktop color tokens matching `FaserfColorTokens` from
 * `compose-designsystem` (zero ad-hoc hex sprawl across media, music, and shell surfaces).
 */
object FaserfV10Tokens {
    // Dark tokens
    val DarkBg = Color(0xFF09090B)
    val DarkSurface = Color(0xFF111114)
    val DarkSurface2 = Color(0xFF18181B)
    val DarkSurface3 = Color(0xFF232327)
    val DarkOverlay = Color(0xB8000000)
    val DarkText = Color(0xFFFAFAFA)
    val DarkTextMuted = Color(0xFFA1A1A9)
    val DarkTextSubtle = Color(0xFF8B8B93)
    val DarkBorder = Color(0x14FFFFFF)
    val DarkBorderStrong = Color(0x61FFFFFF)

    // Light tokens
    val LightBg = Color(0xFFFAFAFA)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurface2 = Color(0xFFF4F4F5)
    val LightSurface3 = Color(0xFFE4E4E7)
    val LightText = Color(0xFF09090B)
    val LightTextMuted = Color(0xFF52525B)
    val LightBorder = Color(0x1409090B)

    // Semantic & Ecosystem Accents (v10 oklch-derived)
    val AccentApp = Color(0xFF4873DE)
    val AccentAppTextDark = Color(0xFF88AFFF)
    val AccentHa = Color(0xFF0089D0)
    val AccentJellyfin = Color(0xFF864AD2)
    val AccentJellyfinTextDark = Color(0xFFC099FF)
    val AccentInfra = Color(0xFF00958F)
    val Ok = Color(0xFF4AC06C)
    val OnOk = Color(0xFF030704)
    val Warn = Color(0xFFF5A91F)
    val Err = Color(0xFFF75D59)
    val Info = Color(0xFF3FAFF3)
}

/** Semantic desktop palette backed by [FaserfV10Tokens]. */
object DesktopColors {
    val Backdrop = FaserfV10Tokens.DarkBg
    val SurfaceGlass = FaserfV10Tokens.DarkSurface.copy(alpha = 0.88f)
    val SurfaceElevated = FaserfV10Tokens.DarkSurface2
    val SurfaceHighlight = FaserfV10Tokens.DarkSurface3
    val Border = FaserfV10Tokens.DarkBorder
    val BorderStrong = FaserfV10Tokens.DarkBorderStrong
    val Accent = FaserfV10Tokens.Info
    val AccentApp = FaserfV10Tokens.AccentApp
    val AccentCinema = FaserfV10Tokens.AccentJellyfin
    val AccentSecondary = FaserfV10Tokens.Ok
    val OnSuccess = FaserfV10Tokens.OnOk
    val TextPrimary = FaserfV10Tokens.DarkText
    val TextMuted = FaserfV10Tokens.DarkTextMuted
    val TextSubtle = FaserfV10Tokens.DarkTextSubtle
    val Warning = FaserfV10Tokens.Warn
    val Danger = FaserfV10Tokens.Err
    val Overlay = FaserfV10Tokens.DarkOverlay
}

@Composable
fun DesktopSuperAppTheme(
    tvMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val styleState by DesktopWallpaperStyleStore.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (styleState.style.themeMode) {
        MaterialYouThemeMode.SYSTEM -> systemDark
        MaterialYouThemeMode.DARK -> true
        MaterialYouThemeMode.LIGHT -> false
    }
    val palette = remember(styleState, isDark) {
        if (!styleState.dynamicEnabled) {
            if (isDark) {
                FaserfDesktopPalette(
                    background = FaserfV10Tokens.DarkBg,
                    surface = FaserfV10Tokens.DarkSurface,
                    surfaceElevated = FaserfV10Tokens.DarkSurface2,
                    glassSurface = FaserfV10Tokens.DarkSurface.copy(alpha = 0.88f),
                    hairline = FaserfV10Tokens.DarkBorderStrong.copy(alpha = 0.45f),
                    text = FaserfV10Tokens.DarkText,
                    textMuted = FaserfV10Tokens.DarkTextMuted,
                    accent = FaserfV10Tokens.Info,
                    onAccent = FaserfV10Tokens.DarkBg,
                    error = FaserfV10Tokens.Err,
                    success = FaserfV10Tokens.Ok,
                    isDark = true,
                )
            } else {
                FaserfDesktopPalette(
                    background = FaserfV10Tokens.LightBg,
                    surface = FaserfV10Tokens.LightSurface,
                    surfaceElevated = FaserfV10Tokens.LightSurface2,
                    glassSurface = FaserfV10Tokens.LightSurface.copy(alpha = 0.92f),
                    hairline = FaserfV10Tokens.LightBorder,
                    text = FaserfV10Tokens.LightText,
                    textMuted = FaserfV10Tokens.LightTextMuted,
                    accent = FaserfV10Tokens.AccentApp,
                    onAccent = FaserfV10Tokens.LightSurface,
                    error = FaserfV10Tokens.Err,
                    success = FaserfV10Tokens.Ok,
                    isDark = false,
                )
            }
        } else {
            val seed = MaterialYouTonalEngine.resolveSeedArgb(styleState.style)
            val p = MaterialYouTonalEngine.generate(
                seed,
                isDark,
                styleState.style.paletteStyle,
                styleState.style.contrast,
            )
            FaserfDesktopPalette(
                background = Color(p.background),
                surface = Color(p.surfaceContainerLow),
                surfaceElevated = Color(p.surfaceContainerHigh),
                glassSurface = Color(p.surfaceContainer).copy(alpha = if (isDark) 0.86f else 0.92f),
                hairline = Color(p.outlineVariant).copy(alpha = 0.55f),
                text = Color(p.onBackground),
                textMuted = Color(p.onSurfaceVariant),
                accent = Color(p.primary),
                onAccent = Color(p.onPrimary),
                error = FaserfV10Tokens.Err,
                success = FaserfV10Tokens.Ok,
                isDark = isDark,
            )
        }
    }
    FaserfDesktopTheme(palette = palette, tvMode = tvMode, content = content)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    FaserfGlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
    ) {
        content()
    }
}

@Composable
fun SectionHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    val palette = LocalFaserfPalette.current
    Column(modifier = modifier.padding(bottom = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.text,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )
        }
    }
}

@Composable
fun ProviderPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalFaserfPalette.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surfaceElevated,
            labelColor = palette.textMuted,
            selectedContainerColor = palette.accent.copy(alpha = 0.22f),
            selectedLabelColor = palette.accent,
        ),
    )
}
