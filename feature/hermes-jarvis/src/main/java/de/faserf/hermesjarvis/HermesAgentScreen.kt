package de.faserf.hermesjarvis

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Modern glassmorphic TV dashboard for Hermes Agent & System Inspector,
 * matching the ambient Screensaver visual language.
 */
@Composable
fun HermesAgentScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    var refreshKey by remember { mutableIntStateOf(0) }
    var vitals by remember { mutableStateOf(JSONObject()) }
    var downloads by remember { mutableStateOf(JSONArray()) }
    var peripherals by remember { mutableStateOf(JSONArray()) }
    var apps by remember { mutableStateOf(JSONArray()) }
    LaunchedEffect(refreshKey) {
        val loaded = withContext(Dispatchers.IO) {
            val v = HermesSystemInspector.getVitals(context)
            val d = HermesSystemInspector.listDownloads()
            val a = HermesSystemInspector.listInstalledApps(context)
            Triple(v, d, a)
        }
        vitals = loaded.first
        downloads = loaded.second
        peripherals = loaded.first.optJSONArray("peripherals") ?: JSONArray()
        apps = loaded.third
    }

    val cpuPct = vitals.optInt("cpu_percent", 0).coerceIn(0, 100)
    val ramPct = vitals.optInt("ram_used_pct", 0).coerceIn(0, 100)
    val ramTotalGb = vitals.optLong("ram_total_mb", 0L) / 1024.0
    val storageFree = vitals.optDouble("storage_free_gb", 0.0)
    val storageTotal = vitals.optDouble("storage_total_gb", 1.0).coerceAtLeast(0.1)
    val storageUsedPct = (((storageTotal - storageFree) / storageTotal) * 100.0).toInt().coerceIn(0, 100)
    val netKbps = vitals.optDouble("net_kbps", 0.0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = 84.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Hero Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x550F172A))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(if (cfg.hermesConfigured) Color(0xFF22C55E) else Color(0xFFF59E0B), CircleShape),
                    )
                    Text(
                        "Hermes Agent & TV Inspector",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    "${vitals.optString("manufacturer")} ${vitals.optString("model")}  •  Android ${vitals.optString("android_version")}  •  ${
                        if (cfg.useHaWebViewDream) "HA WebView Kiosk Dream" else "4K Ambient Dream"
                    }",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassActionPill(Icons.Default.Slideshow, "Screensaver") {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                GlassActionPill(Icons.Default.Refresh, "Refresh") { refreshKey++ }
                GlassActionPill(Icons.Default.Settings, "Configure", onClick = onOpenSettings)
            }
        }

        // 4 KPI Gauge Cards
        HermesChatAndFleetStrip(configStore = configStore)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            KpiGaugeCard(
                icon = Icons.Default.Speed,
                label = "CPU Load",
                value = "$cpuPct%",
                detail = "Live sample",
                progress = cpuPct / 100f,
                accent = Color(0xFF38BDF8),
                modifier = Modifier.weight(1f),
            )
            KpiGaugeCard(
                icon = Icons.Default.Memory,
                label = "Memory (RAM)",
                value = "$ramPct%",
                detail = "${"%.1f".format(ramTotalGb)} GB total",
                progress = ramPct / 100f,
                accent = if (ramPct > 85) Color(0xFFFB7185) else Color(0xFF2DD4BF),
                modifier = Modifier.weight(1f),
            )
            KpiGaugeCard(
                icon = Icons.Default.Storage,
                label = "Storage Free",
                value = "${"%.1f".format(storageFree)} GB",
                detail = "of ${"%.1f".format(storageTotal)} GB",
                progress = storageUsedPct / 100f,
                accent = Color(0xFF818CF8),
                modifier = Modifier.weight(1f),
            )
            KpiGaugeCard(
                icon = Icons.Default.NetworkCheck,
                label = "Network I/O",
                value = "${"%.1f".format(netKbps)} kB/s",
                detail = "${apps.length()} TV apps",
                progress = (netKbps / 2048.0).toFloat().coerceIn(0.05f, 1f),
                accent = Color(0xFFFBBF24),
                modifier = Modifier.weight(1f),
            )
        }

        // Lower Two-Column Details
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GlassPanelCard(
                title = "Peripherals & Ecosystem Links",
                icon = Icons.Default.Devices,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                StatusLine("Hermes Endpoint", if (cfg.hermesConfigured) cfg.hermesUrl else "Auto-discovering…", if (cfg.hermesConfigured) Color(0xFF22C55E) else Color(0xFFF59E0B))
                StatusLine("Local ADB Loopback", if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Disabled", if (cfg.localAdbEnabled) Color(0xFF38BDF8) else Color(0xFF64748B))
                StatusLine("Media Hub Broker", if (cfg.mediaHubConfigured) cfg.mediaHubUrl else "Discovering…", if (cfg.mediaHubConfigured) Color(0xFF22C55E) else Color(0xFF94A3B8))
                Spacer(Modifier.height(6.dp))
                Text("Connected Input Devices (${peripherals.length()})", color = Color(0xFF7DD3FC), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    val itemsList = (0 until peripherals.length()).mapNotNull { peripherals.optJSONObject(it) }
                    if (itemsList.isEmpty()) {
                        item { Text("No external HID devices reported.", color = Color(0xFF64748B), fontSize = 12.sp) }
                    } else {
                        items(itemsList) { dev ->
                            Row(
                                Modifier.fillMaxWidth().background(Color(0x331E293B), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(dev.optString("name", "Device"), color = Color(0xFFE2E8F0), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("#${dev.optInt("id")}", color = Color(0xFF64748B), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            GlassPanelCard(
                title = "Downloads & APK Inspector (${downloads.length()})",
                icon = Icons.Default.Download,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                val dlList = remember(downloads) {
                    (0 until downloads.length()).mapNotNull { downloads.optJSONObject(it) }
                }
                if (dlList.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No files in Downloads folder.", color = Color(0xFF64748B), fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                        items(dlList) { f ->
                            DownloadRowCard(f)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiGaugeCard(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    progress: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val animProgress by animateFloatAsState(progress.coerceIn(0f, 1f), tween(550), label = label)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x520F172A))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp)
        }
        Text(value, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Color(0xFF64748B), fontSize = 11.sp)
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0x33FFFFFF))) {
            Box(Modifier.fillMaxWidth(animProgress).fillMaxHeight().clip(CircleShape).background(accent))
        }
    }
}

@Composable
private fun GlassPanelCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x520F172A))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        content()
    }
}

@Composable
private fun StatusLine(label: String, value: String, dot: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0x331E293B), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp, modifier = Modifier.width(136.dp))
        Text(value, color = Color(0xFFE2E8F0), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DownloadRowCard(file: JSONObject) {
    val isApk = file.optBoolean("is_apk", false)
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0x331E293B), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (isApk) Icons.Default.Android else Icons.Default.Download, null, tint = if (isApk) Color(0xFF4ADE80) else Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
        Text(file.optString("name"), color = Color(0xFFE2E8F0), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("${file.optDouble("size_mb", 0.0)} MB", color = Color(0xFF94A3B8), fontSize = 11.sp)
    }
}

@Composable
private fun GlassActionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x551E293B),
            contentColor = Color(0xFFE2E8F0),
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}
