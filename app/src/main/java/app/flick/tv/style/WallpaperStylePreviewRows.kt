// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.phone.PhoneIconShape
import de.faserf.common.EcosystemConfigStore
import de.faserf.wallpaperstyle.MaterialYouColorSource
import de.faserf.wallpaperstyle.MaterialYouConfig
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine

/**
 * Android 17 QPR3 / 18 Beta segmented category row with a 48dp trailing preview badge
 * and inline expandable M3 Expressive controls.
 */
@Composable
internal fun StylePreviewCategoryRow(
    title: String,
    subtitle: String,
    expanded: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    badge: @Composable () -> Unit,
    expandedContent: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val topRadius = if (isFirst) 24.dp else 4.dp
    val bottomRadius = if (isLast) 24.dp else 4.dp
    val shape = RoundedCornerShape(
        topStart = topRadius,
        topEnd = topRadius,
        bottomEnd = bottomRadius,
        bottomStart = bottomRadius,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = scheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = scheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                badge()
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                expandedContent()
            }
        }
    }
}

@Composable
internal fun ThemePackBadge48(pack: WallpaperThemePack) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(pack.secondaryHex), Color(pack.previewHex)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Color(pack.previewHex)),
        )
    }
}

@Composable
internal fun ColorsBadge48(
    seedArgb: Int,
    style: MaterialYouPaletteStyle,
    contrast: MaterialYouContrast,
    darkTheme: Boolean,
) {
    val palette = MaterialYouTonalEngine.generate(seedArgb, darkTheme, style, contrast)
    Box(
        modifier = Modifier.size(34.dp).clip(CircleShape),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxSize().background(Color(palette.primary)))
                Box(Modifier.weight(1f).fillMaxSize().background(Color(palette.secondary)))
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxSize().background(Color(palette.tertiary)))
                Box(Modifier.weight(1f).fillMaxSize().background(Color(palette.primaryContainer)))
            }
        }
    }
}

@Composable
internal fun ContrastBadge48() {
    Icon(
        Icons.Rounded.Visibility,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
    )
}

@Composable
internal fun IconsBadge48(
    iconShape: PhoneIconShape,
    themed: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val shape: Shape = when (iconShape) {
        PhoneIconShape.CIRCLE -> CircleShape
        PhoneIconShape.SQUIRCLE -> RoundedCornerShape(34)
        PhoneIconShape.ROUNDED_SQUARE -> RoundedCornerShape(24)
        PhoneIconShape.TEARDROP -> RoundedCornerShape(
            topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 50, bottomStartPercent = 14,
        )
    }
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(shape)
            .background(if (themed) scheme.primaryContainer else scheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Home,
            contentDescription = null,
            tint = if (themed) scheme.onPrimaryContainer else scheme.onPrimary,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
internal fun LayoutBadge48() {
    Icon(
        Icons.Rounded.Apps,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
    )
}

@Composable
internal fun BackdropBadge48() {
    Icon(
        Icons.Rounded.Tune,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
    )
}

@Composable
internal fun StyleColorsExpandedContent(
    dynamicColorEnabled: Boolean,
    styleCfg: MaterialYouConfig,
    isDark: Boolean,
    configStore: EcosystemConfigStore,
    styleStore: MaterialYouPrefsStore,
) {
    val scheme = MaterialTheme.colorScheme
    StyleToggleRow(
        title = "Material You Dynamic Color",
        subtitle = "Tint launcher surfaces & accents from colors below",
        checked = dynamicColorEnabled,
        onCheckedChange = { enabled -> configStore.update { it.copy(dynamicColorEnabled = enabled) } },
    )
    if (dynamicColorEnabled) {
        StylePillRow(
            items = buildList {
                add(MaterialYouColorSource.WALLPAPER_EXTRACT)
                add(MaterialYouColorSource.BASIC_COLOR)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(MaterialYouColorSource.SYSTEM_DYNAMIC)
            },
            selected = styleCfg.colorSource,
            labelOf = { it.label },
            onSelect = { styleStore.setColorSource(it) },
        )
        when (styleCfg.colorSource) {
            MaterialYouColorSource.WALLPAPER_EXTRACT -> {
                val swatches = styleCfg.extractedSeeds.ifEmpty { listOf(MaterialYouTonalEngine.DEFAULT_SEED_ARGB) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    swatches.forEachIndexed { idx, seed ->
                        MonetColorSwatchCircle(
                            seedArgb = seed,
                            style = styleCfg.paletteStyle,
                            contrast = styleCfg.contrast,
                            darkTheme = isDark,
                            selected = styleCfg.selectedWallpaperSwatchIndex == idx,
                            contentDescription = "Wallpaper color ${idx + 1}",
                            onClick = { styleStore.selectWallpaperSwatch(idx) },
                        )
                    }
                }
            }
            MaterialYouColorSource.BASIC_COLOR -> {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MaterialYouTonalEngine.CURATED_BASIC_SEEDS.forEach { basic ->
                        MonetColorSwatchCircle(
                            seedArgb = basic.argb,
                            style = styleCfg.paletteStyle,
                            contrast = styleCfg.contrast,
                            darkTheme = isDark,
                            selected = styleCfg.selectedSeedArgb == basic.argb,
                            contentDescription = basic.name,
                            onClick = { styleStore.selectBasicSeed(basic.argb) },
                        )
                    }
                }
            }
            MaterialYouColorSource.SYSTEM_DYNAMIC -> Text(
                "Following Android system Monet palette automatically.",
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
            )
        }
        if (styleCfg.colorSource != MaterialYouColorSource.SYSTEM_DYNAMIC) {
            Text(stringResource(R.string.style_palette_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
            StylePillRow(MaterialYouPaletteStyle.entries, styleCfg.paletteStyle, { it.label }) { styleStore.setPaletteStyle(it) }
        }
    }
    Text(stringResource(R.string.style_theme_mode), color = scheme.onSurfaceVariant, fontSize = 12.sp)
    StylePillRow(MaterialYouThemeMode.entries, styleCfg.themeMode, { it.label }) { styleStore.setThemeMode(it) }
}
