// SPDX-License-Identifier: MIT
package de.faserf.desktop.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.ProviderPill
import de.faserf.wallpaperstyle.MaterialYouContrast
import de.faserf.wallpaperstyle.MaterialYouPaletteStyle
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import de.faserf.wallpaperstyle.MaterialYouTonalEngine
import de.faserf.wallpaperstyle.WallpaperCatalogRegistry
import de.faserf.wallpaperstyle.WallpaperCollectionId
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * Unified Compose Desktop "Wallpaper & Style" settings card powered by the exact same
 * `de.faserf:wallpaper-style-core` engine as Android Phone & TV, with Windows wallpaper apply.
 */
@Composable
fun DesktopWallpaperStylePanel() {
    val state by DesktopWallpaperStyleStore.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    var pathText by remember(state.customWallpaperPath) { mutableStateOf(state.customWallpaperPath) }
    var statusMsg by remember { mutableStateOf("") }
    val activeEntry = remember(state.selectedWallpaperId) {
        WallpaperCatalogRegistry.findById(state.selectedWallpaperId) ?: WallpaperCatalogRegistry.entries.first()
    }

    GlassCard(modifier = Modifier.fillMaxWidth(), enableHoverTilt = true) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(de.faserf.desktop.i18n.tr("desk_style_title"), fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                    Text(
                        "Shared palette engine across Phone, Android TV & Windows",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.dynamicEnabled,
                    onCheckedChange = { enabled -> DesktopWallpaperStyleStore.update { it.copy(dynamicEnabled = enabled) } },
                )
            }

            // Live gradient preview mirroring active wallpaper seed + dimming
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(activeEntry.accentHintArgb),
                                scheme.primaryContainer,
                                scheme.surfaceContainerHighest,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = state.dimAmount)),
                )
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(activeEntry.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(activeEntry.collection.label, color = Color(0xCCFFFFFF), style = MaterialTheme.typography.labelSmall)
                }
            }

            // Basic Color Swatches
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MaterialYouTonalEngine.CURATED_BASIC_SEEDS.forEach { basic ->
                    val selected = state.style.selectedSeedArgb == basic.argb
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(basic.argb))
                            .then(
                                if (selected) Modifier.border(3.dp, scheme.onSurface, CircleShape)
                                else Modifier.border(1.dp, scheme.outlineVariant, CircleShape),
                            )
                            .clickable { DesktopWallpaperStyleStore.selectBasicSeed(basic.argb) },
                    )
                }
            }

            // Palette Style
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                MaterialYouPaletteStyle.entries.forEach { style ->
                    ProviderPill(style.label, selected = state.style.paletteStyle == style) {
                        DesktopWallpaperStyleStore.setPaletteStyle(style)
                    }
                }
            }

            // Contrast & Theme Mode
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                MaterialYouContrast.entries.forEach { contrast ->
                    ProviderPill(contrast.label, selected = state.style.contrast == contrast) {
                        DesktopWallpaperStyleStore.setContrast(contrast)
                    }
                }
                MaterialYouThemeMode.entries.forEach { mode ->
                    ProviderPill(mode.label, selected = state.style.themeMode == mode) {
                        DesktopWallpaperStyleStore.setThemeMode(mode)
                    }
                }
            }

            // Curated Collections
            WallpaperCollectionId.entries.forEach { collection ->
                Text(collection.label, style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    WallpaperCatalogRegistry.byCollection(collection).forEach { entry ->
                        ProviderPill(entry.title, selected = state.selectedWallpaperId == entry.id) {
                            DesktopWallpaperStyleStore.selectWallpaper(entry.id)
                        }
                    }
                }
            }

            // Dim & Blur
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(de.faserf.desktop.i18n.tr("desk_style_dimming"), color = scheme.onSurface)
                Text("${(state.dimAmount * 100).toInt()}%", color = scheme.primary)
            }
            Slider(
                value = state.dimAmount,
                onValueChange = { v -> DesktopWallpaperStyleStore.update { it.copy(dimAmount = v) } },
                valueRange = 0f..0.7f,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(de.faserf.desktop.i18n.tr("desk_style_blur"), color = scheme.onSurface)
                Text("${(state.blurAmount * 100).toInt()}%", color = scheme.primary)
            }
            Slider(
                value = state.blurAmount,
                onValueChange = { v -> DesktopWallpaperStyleStore.update { it.copy(blurAmount = v) } },
                valueRange = 0f..1f,
            )

            // 3D Spatial Depth selector
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("3D Depth", color = scheme.onSurface, modifier = Modifier.weight(1f))
                listOf("off" to "Off", "subtle" to "Subtle", "cinema" to "Cinema").forEach { (id, label) ->
                    ProviderPill(
                        label = label,
                        selected = state.spatialDepthMode == id,
                        onClick = { DesktopWallpaperStyleStore.update { it.copy(spatialDepthMode = id) } },
                    )
                }
            }

            // Custom local image & Windows SystemParametersInfoW apply
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pathText,
                    onValueChange = { pathText = it; DesktopWallpaperStyleStore.update { s -> s.copy(customWallpaperPath = it) } },
                    label = { Text(de.faserf.desktop.i18n.tr("desk_style_local_path")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = {
                    val dialog = FileDialog(null as Frame?, "Choose Wallpaper", FileDialog.LOAD)
                    dialog.isVisible = true
                    if (dialog.file != null && dialog.directory != null) {
                        val chosen = File(dialog.directory, dialog.file).absolutePath
                        pathText = chosen
                        DesktopWallpaperStyleStore.update { s -> s.copy(customWallpaperPath = chosen) }
                    }
                }) { Text(de.faserf.desktop.i18n.tr("desk_style_browse")) }
                Button(onClick = {
                    val res = WindowsWallpaperApplier.applyDesktopWallpaper(pathText)
                    statusMsg = res.fold({ it }, { "Error: ${it.message}" })
                }) { Text(de.faserf.desktop.i18n.tr("desk_style_set_os_wallpaper")) }
            }
            if (statusMsg.isNotBlank()) {
                Text(statusMsg, style = MaterialTheme.typography.bodySmall, color = scheme.primary)
            }
        }
    }
}
