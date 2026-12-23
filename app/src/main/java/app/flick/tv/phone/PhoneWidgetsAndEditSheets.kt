// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.ceil

/**
 * Zoomed-out Home Edit Overview bar (entered via empty long-press or pinch-in).
 */
@Composable
fun PhoneHomeEditBar(
    onWallpapers: () -> Unit,
    onWidgets: () -> Unit,
    onHomeSettings: () -> Unit,
    onAddPage: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0xE6111827))
            .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(26.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditBarButton(Icons.Rounded.Wallpaper, "Wallpaper", onWallpapers)
        EditBarButton(Icons.Rounded.Widgets, "Widgets", onWidgets)
        EditBarButton(Icons.Rounded.Tune, "Settings", onHomeSettings)
        EditBarButton(Icons.Rounded.Add, "Page", onAddPage)
        EditBarButton(Icons.Rounded.Close, "Done", onDone)
    }
}

@Composable
private fun EditBarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
        Text(label, color = Color(0xE6FFFFFF), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * Searchable bottom-sheet Android AppWidget Picker grouped by provider package.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneWidgetPickerSheet(
    initialFilterPackage: String?,
    gridColumns: Int,
    gridRows: Int,
    onPickWidget: (AppWidgetProviderInfo, spanX: Int, spanY: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember(initialFilterPackage) { mutableStateOf(initialFilterPackage.orEmpty()) }
    val providers = remember {
        runCatching { AppWidgetManager.getInstance(context).installedProviders.orEmpty() }
            .getOrDefault(emptyList())
            .sortedBy { it.loadLabel(context.packageManager).lowercase() }
    }
    val filtered = remember(providers, query) {
        val q = query.trim()
        if (q.isBlank()) providers
        else providers.filter {
            it.loadLabel(context.packageManager).contains(q, ignoreCase = true) ||
                it.provider.packageName.contains(q, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_widgets_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF1E293B))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.phone_widgets_filter_hint), color = Color(0xFF94A3B8), fontSize = 14.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.provider.flattenToShortString() }) { info ->
                    val label = remember(info) { info.loadLabel(context.packageManager) }
                    val appName = remember(info) {
                        runCatching {
                            val ai = context.packageManager.getApplicationInfo(info.provider.packageName, 0)
                            context.packageManager.getApplicationLabel(ai).toString()
                        }.getOrDefault(info.provider.packageName)
                    }
                    val spanX = remember(info, gridColumns) {
                        ceil((info.minWidth / 72f)).toInt().coerceIn(1, gridColumns)
                    }
                    val spanY = remember(info, gridRows) {
                        ceil((info.minHeight / 86f)).toInt().coerceIn(1, gridRows)
                    }
                    val previewBmp = remember(info) {
                        runCatching {
                            info.loadPreviewImage(context, context.resources.displayMetrics.densityDpi)
                                ?.toBitmap(120, 72)?.asImageBitmap()
                        }.getOrNull()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF1E293B))
                            .clickable { onPickWidget(info, spanX, spanY); onDismiss() }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (previewBmp != null) {
                            Image(bitmap = previewBmp, contentDescription = label, modifier = Modifier.size(64.dp, 42.dp).clip(RoundedCornerShape(10.dp)))
                        } else {
                            Box(Modifier.size(64.dp, 42.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF334155)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Widgets, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$appName · ${spanX}×${spanY}", color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) // i18n-ignore
                        }
                        Icon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
