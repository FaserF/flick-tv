package app.flick.tv.home

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens

private const val HOST_ID = 0xFA5E
private const val PREFS_NAME = "pixel_app_widgets"
private const val KEY_IDS = "widget_ids"

private fun loadWidgetIds(context: Context): List<Int> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_IDS, "").orEmpty()
    return raw.split(',').mapNotNull { it.trim().toIntOrNull() }
}

private fun saveWidgetIds(context: Context, ids: List<Int>) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_IDS, ids.joinToString(","))
        .apply()
}

/**
 * Native Android AppWidgetHost page for Pixel / Smartphone mode.
 * Supports Calendar, Weather, Battery, Gemini, Google Search, Home Assistant Media Player, etc.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelPhoneWidgetsPage(
    cards: List<de.faserf.common.SmartFeedCard> = emptyList(),
    onOpenHa: () -> Unit = {},
    onOpenMedia: () -> Unit = {},
    onOpenRemote: () -> Unit = {},
    onSnoozeAlert: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val manager = remember(context) { AppWidgetManager.getInstance(context) }
    val host = remember(context) { AppWidgetHost(context.applicationContext, HOST_ID) }
    val widgetIds = remember { mutableStateListOf<Int>().apply { addAll(loadWidgetIds(context)) } }
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingBindId by remember { mutableStateOf<Int?>(null) }

    val bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pendingBindId
        pendingBindId = null
        if (id != null && result.resultCode == android.app.Activity.RESULT_OK) {
            widgetIds.add(id)
            saveWidgetIds(context, widgetIds)
        } else if (id != null) {
            runCatching { host.deleteAppWidgetId(id) }
        }
    }

    DisposableEffect(host) {
        runCatching { host.startListening() }
        onDispose { runCatching { host.stopListening() } }
    }

    fun tryAddWidget(info: AppWidgetProviderInfo) {
        pickerOpen = false
        val id = host.allocateAppWidgetId()
        val bound = runCatching { manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
        if (bound) {
            widgetIds.add(id)
            saveWidgetIds(context, widgetIds)
        } else {
            pendingBindId = id
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            }
            bindLauncher.launch(intent)
        }
    }

    fun removeWidget(id: Int) {
        widgetIds.remove(id)
        saveWidgetIds(context, widgetIds)
        runCatching { host.deleteAppWidgetId(id) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Widgets, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("Widgets", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { pickerOpen = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.Add, "Add widget", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    Text("Add", color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (widgetIds.isEmpty()) {
                if (cards.isNotEmpty()) {
                    Box(modifier = Modifier.weight(1f)) {
                        UniversalWidgetsGrid(
                            cards = cards,
                            isPhone = true,
                            onOpenHa = onOpenHa,
                            onOpenMedia = onOpenMedia,
                            onOpenRemote = onOpenRemote,
                            onSnoozeAlert = onSnoozeAlert,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                            .background(M3ExpressiveTokens.GlassFill)
                            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                            .clickable { pickerOpen = true }
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Tap to add live Android widgets", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("Home Assistant, Weather, Calendar, Battery & Gemini", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(widgetIds, key = { it }) { id ->
                        val info = remember(id) { runCatching { manager.getAppWidgetInfo(id) }.getOrNull() }
                        if (info != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                                    .background(Color(0x440F172A))
                                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                                    .combinedClickable(onClick = {}, onLongClick = { removeWidget(id) })
                                    .padding(6.dp),
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        host.createView(ctx, id, info).apply {
                                            setAppWidget(id, info)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(info.minHeight.coerceIn(72, 220).dp),
                                )
                            }
                        }
                    }
                }
                Text("Long-press a widget to remove", color = Color(0x99CBD5E1), fontSize = 10.sp)
            }
        }

        if (pickerOpen) {
            val providers = remember(manager) {
                runCatching { manager.installedProviders }.getOrDefault(emptyList())
                    .sortedBy { it.loadLabel(context.packageManager).lowercase() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                    .background(Color(0xF50B1220))
                    .border(1.dp, M3ExpressiveTokens.GlassHairlineStrong, RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                    .padding(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Add Widget (${providers.size})", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Default.Close, "Close", tint = Color.White, modifier = Modifier.size(22.dp).clickable { pickerOpen = false })
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(providers, key = { it.provider.flattenToString() }) { info ->
                            val label = remember(info) { runCatching { info.loadLabel(context.packageManager) }.getOrDefault(info.provider.shortClassName) }
                            val pkg = info.provider.packageName
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusMd))
                                    .background(Color(0x33FFFFFF))
                                    .clickable { tryAddWidget(info) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(pkg, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
