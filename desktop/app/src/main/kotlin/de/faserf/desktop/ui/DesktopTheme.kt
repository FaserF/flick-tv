package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

object DesktopColors {
    val Backdrop = Color(0xFF0A0F1A)
    val SurfaceGlass = Color(0xCC131B2E)
    val SurfaceElevated = Color(0xFF1A243B)
    val Border = Color(0x337094FF)
    val Accent = Color(0xFF5DA9FF)
    val AccentSecondary = Color(0xFF34D399)
    val TextPrimary = Color(0xFFF3F6FC)
    val TextMuted = Color(0xFF94A3B8)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
}

private val DarkScheme = darkColorScheme(
    primary = DesktopColors.Accent,
    secondary = DesktopColors.AccentSecondary,
    background = DesktopColors.Backdrop,
    surface = DesktopColors.SurfaceGlass,
    surfaceVariant = DesktopColors.SurfaceElevated,
    onPrimary = Color(0xFF06111F),
    onBackground = DesktopColors.TextPrimary,
    onSurface = DesktopColors.TextPrimary,
    onSurfaceVariant = DesktopColors.TextMuted,
    error = DesktopColors.Danger,
)

@Composable
fun DesktopSuperAppTheme(content: @Composable () -> Unit) {
    val styleState by DesktopWallpaperStyleStore.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (styleState.style.themeMode) {
        MaterialYouThemeMode.SYSTEM -> systemDark
        MaterialYouThemeMode.DARK -> true
        MaterialYouThemeMode.LIGHT -> false
    }
    val scheme = remember(styleState, isDark) {
        if (!styleState.dynamicEnabled) {
            DarkScheme
        } else {
            val seed = MaterialYouTonalEngine.resolveSeedArgb(styleState.style)
            val p = MaterialYouTonalEngine.generate(seed, isDark, styleState.style.paletteStyle, styleState.style.contrast)
            if (isDark) darkColorScheme(
                primary = Color(p.primary),
                onPrimary = Color(p.onPrimary),
                primaryContainer = Color(p.primaryContainer),
                onPrimaryContainer = Color(p.onPrimaryContainer),
                secondary = Color(p.secondary),
                onSecondary = Color(p.onSecondary),
                secondaryContainer = Color(p.secondaryContainer),
                onSecondaryContainer = Color(p.onSecondaryContainer),
                tertiary = Color(p.tertiary),
                background = Color(p.background),
                onBackground = Color(p.onBackground),
                surface = Color(p.surface),
                onSurface = Color(p.onSurface),
                surfaceVariant = Color(p.surfaceVariant),
                onSurfaceVariant = Color(p.onSurfaceVariant),
                surfaceContainerLowest = Color(p.surfaceContainerLowest),
                surfaceContainerLow = Color(p.surfaceContainerLow),
                surfaceContainer = Color(p.surfaceContainer),
                surfaceContainerHigh = Color(p.surfaceContainerHigh),
                surfaceContainerHighest = Color(p.surfaceContainerHighest),
                outline = Color(p.outline),
                outlineVariant = Color(p.outlineVariant),
                error = DesktopColors.Danger,
            ) else lightColorScheme(
                primary = Color(p.primary),
                onPrimary = Color(p.onPrimary),
                primaryContainer = Color(p.primaryContainer),
                onPrimaryContainer = Color(p.onPrimaryContainer),
                secondary = Color(p.secondary),
                onSecondary = Color(p.onSecondary),
                secondaryContainer = Color(p.secondaryContainer),
                onSecondaryContainer = Color(p.onSecondaryContainer),
                tertiary = Color(p.tertiary),
                background = Color(p.background),
                onBackground = Color(p.onBackground),
                surface = Color(p.surface),
                onSurface = Color(p.onSurface),
                surfaceVariant = Color(p.surfaceVariant),
                onSurfaceVariant = Color(p.onSurfaceVariant),
                surfaceContainerLowest = Color(p.surfaceContainerLowest),
                surfaceContainerLow = Color(p.surfaceContainerLow),
                surfaceContainer = Color(p.surfaceContainer),
                surfaceContainerHigh = Color(p.surfaceContainerHigh),
                surfaceContainerHighest = Color(p.surfaceContainerHighest),
                outline = Color(p.outline),
                outlineVariant = Color(p.outlineVariant),
            )
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val border = BorderStroke(1.dp, DesktopColors.Border)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = DesktopColors.SurfaceGlass,
            border = border,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = DesktopColors.SurfaceGlass,
            border = border,
            content = content,
        )
    }
}

@Composable
fun SectionHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Column(modifier = modifier.padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }
    }
}

@Composable
fun ProviderPill(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = DesktopColors.Accent.copy(alpha = 0.22f),
            selectedLabelColor = DesktopColors.Accent,
        ),
    )
}
