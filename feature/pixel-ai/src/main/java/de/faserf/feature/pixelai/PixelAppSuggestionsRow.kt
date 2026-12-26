// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.content.Intent
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import de.faserf.pixelai.PredictedApp

private val AppIconCache = LruCache<String, ImageBitmap>(48)

/**
 * Dynamic on-device Pixel AI app suggestion strip powered by `AppPredictionManager`
 * with automatic `UsageStatsManager` fallback for non-Pixel phones and Android TV.
 */
@Composable
fun PixelAppSuggestionsRow(
    modifier: Modifier = Modifier,
    uiSurface: String = "home",
    maxCount: Int = 5,
    excludedPackages: Set<String> = emptySet(),
    onLaunchPackage: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val iconPx = with(density) { 40.dp.roundToPx().coerceAtLeast(48) }
    val bridge = remember { SafeAppPredictionBridge(context) }
    var items by remember { mutableStateOf<List<PredictedApp>>(emptyList()) }

    DisposableEffect(bridge) {
        onDispose { bridge.release() }
    }
    LaunchedEffect(uiSurface, maxCount, excludedPackages) {
        bridge.fetchSuggestions(uiSurface, maxCount, excludedPackages) { next ->
            items = next
        }
    }

    if (items.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.70f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.pai_suggestions_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            items.forEach { pred ->
                val label = remember(pred.packageName) {
                    runCatching {
                        val info = context.packageManager.getApplicationInfo(pred.packageName, 0)
                        context.packageManager.getApplicationLabel(info).toString()
                    }.getOrDefault(pred.packageName.substringAfterLast('.'))
                }
                val appIcon = remember(pred.packageName, iconPx) {
                    AppIconCache.get(pred.packageName) ?: runCatching {
                        val drawable = context.packageManager.getApplicationIcon(pred.packageName)
                        drawable.toBitmap(width = iconPx, height = iconPx).asImageBitmap().also { bmp ->
                            AppIconCache.put(pred.packageName, bmp)
                        }
                    }.getOrNull()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (onLaunchPackage != null) {
                                onLaunchPackage(pred.packageName)
                            } else {
                                context.packageManager.getLaunchIntentForPackage(pred.packageName)?.apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    runCatching { context.startActivity(this) }
                                }
                            }
                        }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (appIcon != null) {
                        Image(
                            bitmap = appIcon,
                            contentDescription = label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = label.take(1).uppercase(),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
