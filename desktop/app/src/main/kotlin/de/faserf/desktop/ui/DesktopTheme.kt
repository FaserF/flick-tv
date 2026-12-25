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
import androidx.compose.runtime.CompositionLocalProvider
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
import de.faserf.desktop.shell.LocalFaserfDesktopSpatialDepthMode
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.tokens.FaserfDarkColors
import de.faserf.tokens.FaserfEcoAccents
import de.faserf.tokens.FaserfLightColors
import de.faserf.tokens.SpatialDepthMode
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine

/**
 * FaserF v11 `oklch`-derived desktop color tokens backed directly by `de.faserf:design-tokens`.
 * Preserves the [FaserfV10Tokens] symbol name for binary/source compatibility.
 */
object FaserfV10Tokens {
    // Dark tokens
    val DarkBg = Color(FaserfDarkColors.Bg)
    val DarkSurface = Color(FaserfDarkColors.Surface)
    val DarkSurface2 = Color(FaserfDarkColors.Surface2)
    val DarkSurface3 = Color(FaserfDarkColors.Surface3)
    val DarkOverlay = Color(FaserfDarkColors.Overlay)
    val DarkText = Color(FaserfDarkColors.Text)
    val DarkTextMuted = Color(FaserfDarkColors.TextMuted)
    val DarkTextSubtle = Color(FaserfDarkColors.TextSubtle)
    val DarkBorder = Color(FaserfDarkColors.Border)
    val DarkBorderStrong = Color(FaserfDarkColors.BorderStrong)

    // Light tokens
    val LightBg = Color(FaserfLightColors.Bg)
    val LightSurface = Color(FaserfLightColors.Surface)
    val LightSurface2 = Color(FaserfLightColors.Surface2)
    val LightSurface3 = Color(FaserfLightColors.Surface3)
    val LightText = Color(FaserfLightColors.Text)
    val LightTextMuted = Color(FaserfLightColors.TextMuted)
    val LightBorder = Color(FaserfLightColors.Border)

    // Semantic & Ecosystem Accents (v11 design-tokens SSoT)
    val AccentApp = Color(FaserfEcoAccents.App.accent)
    val AccentAppTextDark = Color(FaserfEcoAccents.App.accentTextDark)
    val AccentHa = Color(FaserfEcoAccents.Ha.accent)
    val AccentJellyfin = Color(FaserfEcoAccents.Jellyfin.accent)
    val AccentJellyfinTextDark = Color(FaserfEcoAccents.Jellyfin.accentTextDark)
    val AccentInfra = Color(FaserfEcoAccents.Infra.accent)
    val Ok = Color(FaserfDarkColors.Ok)
    val OnOk = Color(FaserfDarkColors.OnOk)
    val Warn = Color(FaserfDarkColors.Warn)
    val Err = Color(FaserfDarkColors.Err)
    val Info = Color(FaserfDarkColors.Info)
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
    CompositionLocalProvider(
        LocalFaserfDesktopSpatialDepthMode provides SpatialDepthMode.fromWire(styleState.spatialDepthMode),
    ) {
        FaserfDesktopTheme(palette = palette, tvMode = tvMode, content = content)
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enableHoverTilt: Boolean = false,
    content: @Composable () -> Unit,
) {
    FaserfGlassCard(
        modifier = modifier,
        onClick = onClick,
        enableHoverTilt = enableHoverTilt,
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
