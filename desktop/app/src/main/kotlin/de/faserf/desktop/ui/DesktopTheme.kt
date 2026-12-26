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
import androidx.compose.runtime.compositionLocalOf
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
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.tokens.FaserfDarkColors
import de.faserf.tokens.FaserfEcoAccents
import de.faserf.tokens.FaserfEcosystemLook
import de.faserf.tokens.FaserfLightColors
import de.faserf.tokens.FaserfOledColors
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine

val LocalDesktopEcosystemLook = compositionLocalOf { FaserfEcosystemLook.LIQUID_GLASS }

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

/** Theme-aware semantic desktop palette backed by the active Material 3 [ColorScheme]. */
object DesktopColors {
    val Backdrop: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.background
    val SurfaceGlass: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.90f)
    val SurfaceElevated: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
    val SurfaceHighlight: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHighest
    val Border: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant
    val BorderStrong: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.outline
    val Accent: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val AccentApp: Color = FaserfV10Tokens.AccentApp
    val AccentCinema: Color = FaserfV10Tokens.AccentJellyfin
    val AccentSecondary: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.tertiary
    val OnSuccess: Color = FaserfV10Tokens.OnOk
    val TextPrimary: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    val TextMuted: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
    val TextSubtle: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    val Warning: Color = FaserfV10Tokens.Warn
    val Danger: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.error
    val Overlay: Color @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)
}

@Composable
fun DesktopSuperAppTheme(
    tvMode: Boolean = false,
    look: FaserfEcosystemLook = FaserfEcosystemLook.LIQUID_GLASS,
    content: @Composable () -> Unit,
) {
    val styleState by DesktopWallpaperStyleStore.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = look.isOledPure || when (styleState.style.themeMode) {
        MaterialYouThemeMode.SYSTEM -> systemDark
        MaterialYouThemeMode.DARK -> true
        MaterialYouThemeMode.LIGHT -> false
    }
    val palette = remember(styleState, isDark, look) {
        val basePalette = if (!styleState.dynamicEnabled) {
            if (isDark) FaserfDesktopPalette.MidnightDark else FaserfDesktopPalette.Daylight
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
                glassSurface = Color(p.surfaceContainer).copy(alpha = if (isDark) look.defaultTintAlpha else 0.92f),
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
        when (look) {
            FaserfEcosystemLook.OLED_BLACKOUT -> basePalette.copy(
                background = Color(FaserfOledColors.Bg),
                surface = Color(FaserfOledColors.Surface),
                surfaceElevated = Color(FaserfOledColors.Surface2),
                glassSurface = Color(FaserfOledColors.Surface),
                hairline = Color(FaserfOledColors.Border),
            )
            FaserfEcosystemLook.CLASSIC_EXPRESSIVE -> basePalette.copy(
                glassSurface = basePalette.surfaceElevated.copy(alpha = 0.96f),
            )
            FaserfEcosystemLook.IMMERSIVE_MESH -> basePalette.copy(
                glassSurface = basePalette.surface.copy(alpha = if (isDark) 0.64f else 0.84f),
            )
            FaserfEcosystemLook.LIQUID_GLASS -> basePalette
        }
    }
    CompositionLocalProvider(LocalDesktopEcosystemLook provides look) {
        FaserfDesktopTheme(palette = palette, tvMode = tvMode, content = content)
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") enableHoverTilt: Boolean = false,
    content: @Composable () -> Unit,
) {
    FaserfGlassCard(
        modifier = if (onClick != null) modifier.faserfPointerHand() else modifier,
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
        modifier = Modifier.faserfPointerHand(),
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surfaceElevated,
            labelColor = palette.textMuted,
            selectedContainerColor = palette.accent.copy(alpha = 0.22f),
            selectedLabelColor = palette.accent,
        ),
    )
}
