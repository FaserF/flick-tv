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

object DesktopColors {
    val Backdrop = Color(0xFF0B0E14)
    val SurfaceGlass = Color(0xCC161D2B)
    val SurfaceElevated = Color(0xFF1A2232)
    val Border = Color(0x287094FF)
    val Accent = Color(0xFF38BDF8)
    val AccentSecondary = Color(0xFF34D399)
    val TextPrimary = Color(0xFFF4F7FB)
    val TextMuted = Color(0xB3D0D9E8)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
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
                glassSurface = Color(p.surfaceContainer).copy(alpha = if (isDark) 0.86f else 0.92f),
                hairline = Color(p.outlineVariant).copy(alpha = 0.55f),
                text = Color(p.onBackground),
                textMuted = Color(p.onSurfaceVariant),
                accent = Color(p.primary),
                onAccent = Color(p.onPrimary),
                error = DesktopColors.Danger,
                success = DesktopColors.AccentSecondary,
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
