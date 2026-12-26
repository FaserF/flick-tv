// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * Android 17 QPR3 / 18 Beta frosted Home Screen long-press menu featuring a
 * Recent Wallpapers quick-switcher carousel + clean tonal action rows.
 */
@Composable
fun PhoneHomeLongPressMenu(
    recentWallpaperModels: List<Any>,
    activeWallpaperIndex: Int,
    onSelectWallpaper: (Int) -> Unit,
    onOpenWallpaperAndStyle: () -> Unit,
    onOpenWidgets: () -> Unit,
    onOpenAppsList: () -> Unit,
    onOpenHomeSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.90f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "home_menu_scale",
    )
    val scheme = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.24f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = scale
                }
                .clip(cardShape)
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.92f))
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.30f), cardShape)
                .clickable(enabled = false) {}
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (recentWallpaperModels.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    recentWallpaperModels.take(6).forEachIndexed { idx, model ->
                        val active = idx == activeWallpaperIndex
                        val tileShape = RoundedCornerShape(if (active) 20.dp else 26.dp)
                        Box(
                            modifier = Modifier
                                .width(if (active) 108.dp else 60.dp)
                                .height(68.dp)
                                .clip(tileShape)
                                .border(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) scheme.primary else scheme.outlineVariant.copy(alpha = 0.3f),
                                    shape = tileShape,
                                )
                                .clickable {
                                    onSelectWallpaper(idx)
                                    onDismiss()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = model,
                                contentDescription = "Wallpaper preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (active) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(scheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Active wallpaper",
                                        tint = scheme.onPrimaryContainer,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HomeMenuActionRow(Icons.Rounded.Palette, "Wallpaper & style") {
                onDismiss(); onOpenWallpaperAndStyle()
            }
            HomeMenuActionRow(Icons.Rounded.Widgets, "Widgets") {
                onDismiss(); onOpenWidgets()
            }
            HomeMenuActionRow(Icons.Rounded.Apps, "Apps list") {
                onDismiss(); onOpenAppsList()
            }
            HomeMenuActionRow(Icons.Rounded.Settings, "Home settings") {
                onDismiss(); onOpenHomeSettings()
            }
        }
    }
}

@Composable
private fun HomeMenuActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
        )
    }
}
