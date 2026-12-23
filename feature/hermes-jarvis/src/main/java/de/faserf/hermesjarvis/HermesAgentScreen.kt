package de.faserf.hermesjarvis

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.SmartFeedEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class HermesQuickCommand(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val accent: Color,
)

/**
 * TV-first AI & Fleet Command Center:
 * 1. Quick 1-click D-Pad prompt chips
 * 2. Large TV-readable AI response glass panel (HA live data + Hermes Hub + OmniRoute)
 * 3. Compact live vitals & ecosystem connection strip at bottom
 */
@Composable
fun HermesAgentScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    val entryFocus = remember { FocusRequester() }
    var vitals by remember { mutableStateOf(JSONObject()) }
    var activeTitle by remember { mutableStateOf("Ready") }
    var showFullSuite by remember { mutableStateOf(false) }
    var responseText by remember {
        mutableStateOf("Select a quick command above to get a live Home Assistant briefing, fleet status, or AI suggestion right on your TV.")
    }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vitals = withContext(Dispatchers.IO) { HermesSystemInspector.getVitals(context) }
    }
    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    val commands = remember {
        listOf(
            HermesQuickCommand("briefing", "Evening Briefing", Icons.Default.AutoAwesome, Color(0xFF38BDF8)),
            HermesQuickCommand("lights", "Lights Status", Icons.Default.Lightbulb, Color(0xFFFBBF24)),
            HermesQuickCommand("fleet", "Fleet Health", Icons.Default.SmartToy, Color(0xFF2DD4BF)),
            HermesQuickCommand("movie", "Movie Pick", Icons.Default.Movie, Color(0xFF818CF8)),
            HermesQuickCommand("dream", "Start Screensaver", Icons.Default.Slideshow, Color(0xFFFB7185)),
        )
    }

    fun runCommand(cmd: HermesQuickCommand) {
        if (cmd.id == "dream") {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        activeTitle = cmd.label
        busy = true
        scope.launch {
            val answer = when (cmd.id) {
                "briefing" -> {
                    val haCards = SmartFeedEngine.fetchHaBriefingCards(cfg)
                    val hub = SmartFeedEngine.fetchHermesHubTip(cfg, isPhone = false)
                    val omni = SmartFeedEngine.fetchOmniRouteTip(cfg, isPhone = false)
                    buildString {
                        if (haCards.isNotEmpty()) {
                            appendLine("Home Assistant:")
                            haCards.forEach { appendLine("• ${it.title} — ${it.subtitle}") }
                        }
                        if (hub != null) appendLine("\nHermes Hub: ${hub.title} (${hub.subtitle})")
                        if (!omni.isNullOrBlank()) appendLine("\nAI Suggestion: $omni")
                        if (isBlank()) append("No live briefing sources responded yet. Pair Home Assistant or Hermes Hub in Settings.")
                    }.trim()
                }
                "lights" -> {
                    val haCards = SmartFeedEngine.fetchHaBriefingCards(cfg)
                    val lights = haCards.firstOrNull { it.id == "ha_lights" }
                    val weather = haCards.firstOrNull { it.id == "ha_weather" }
                    buildString {
                        appendLine(lights?.title ?: "No active lights reported (or HA unavailable).")
                        weather?.let { appendLine("Outside: ${it.title} (${it.subtitle})") }
                    }.trim()
                }
                "fleet" -> {
                    val fresh = withContext(Dispatchers.IO) { HermesSystemInspector.getVitals(context) }
                    vitals = fresh
                    val ramPct = fresh.optInt("ram_used_pct", 0)
                    val freeGb = "%.1f".format(fresh.optDouble("storage_free_gb", 0.0))
                    buildString {
                        appendLine("Device: ${fresh.optString("manufacturer")} ${fresh.optString("model")} (Android ${fresh.optString("android_version")})")
                        appendLine("CPU: ${fresh.optInt("cpu_percent")}%  ·  RAM: $ramPct%  ·  Storage Free: $freeGb GB")
                        appendLine("HA: ${if (cfg.haConfigured) "Connected" else "Offline"}  ·  MQTT: ${if (cfg.mqttConfigured) cfg.mqttHost else "Pending"}  ·  Local ADB: ${if (cfg.localAdbEnabled) "Enabled" else "Off"}")
                    }.trim()
                }
                "movie" -> {
                    val omni = SmartFeedEngine.fetchOmniRouteTip(cfg, isPhone = false)
                    omni ?: "Open the Movies & TV tab to browse Jellyfin Continue Watching, Seerr trending titles, and Live TV."
                }
                else -> "Done."
            }
            responseText = answer
            busy = false
        }
    }

    val cpuPct = vitals.optInt("cpu_percent", 0).coerceIn(0, 100)
    val ramPct = vitals.optInt("ram_used_pct", 0).coerceIn(0, 100)
    val storageFree = vitals.optDouble("storage_free_gb", 0.0)
    val storageTotal = vitals.optDouble("storage_total_gb", 1.0).coerceAtLeast(0.1)
    val storageUsedPct = (((storageTotal - storageFree) / storageTotal) * 100.0).toInt().coerceIn(0, 100)
    val netKbps = vitals.optDouble("net_kbps", 0.0)

    if (showFullSuite) {
        de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
            configStore = configStore,
            onOpenSettings = onOpenSettings,
            onBindFocusAction = onBindFocusAction,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = 80.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).background(if (cfg.haConfigured || cfg.hermesConfigured) Color(0xFF22C55E) else Color(0xFFF59E0B), CircleShape))
                    Text("Hermes AI", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                Text("Live Home Assistant briefing, fleet diagnostics & TV assistant.", color = Color(0xCCCBD5E1), fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = { showFullSuite = true },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
                ) {
                    Text("Suite (15)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
                Surface(
                    onClick = onOpenSettings,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x440F172A), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
                    border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp))),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Settings, null, modifier = Modifier.size(16.dp))
                        Text("Configure", fontSize = 13.sp)
                    }
                }
            }
        }

        // 1. Quick TV Command Chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
            itemsIndexed(commands, key = { _, c -> c.id }) { idx, cmd ->
                Surface(
                    onClick = { runCommand(cmd) },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x660F172A),
                        contentColor = Color.White,
                        focusedContainerColor = cmd.accent,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, cmd.accent.copy(alpha = 0.45f)), shape = RoundedCornerShape(999.dp)),
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(cmd.icon, null, modifier = Modifier.size(18.dp))
                        Text(cmd.label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 2. Large TV-Readable Response Panel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0x660F172A))
                .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(22.dp))
                .padding(26.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (busy) "$activeTitle · thinking…" else activeTitle,
                    color = Color(0xFF38BDF8),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    responseText,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 25.sp,
                )
            }
        }

        // 3. Compact Live Vitals Strip
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CompactVitalCard(Icons.Default.Speed, "CPU", "$cpuPct%", cpuPct / 100f, Color(0xFF38BDF8), Modifier.weight(1f))
            CompactVitalCard(Icons.Default.Memory, "RAM", "$ramPct%", ramPct / 100f, if (ramPct > 85) Color(0xFFFB7185) else Color(0xFF2DD4BF), Modifier.weight(1f))
            CompactVitalCard(Icons.Default.Storage, "Free", "${"%.1f".format(storageFree)} GB", storageUsedPct / 100f, Color(0xFF818CF8), Modifier.weight(1f))
            CompactVitalCard(Icons.Default.NetworkCheck, "Network", "${"%.0f".format(netKbps)} kB/s", (netKbps / 2048.0).toFloat().coerceIn(0.05f, 1f), Color(0xFFFBBF24), Modifier.weight(1f))
        }
    }
}

@Composable
private fun CompactVitalCard(icon: ImageVector, label: String, value: String, progress: Float, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x550F172A))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
                Text(label, color = Color(0xFFCBD5E1), fontSize = 12.sp)
            }
            Text(value, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.14f), CircleShape)) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(accent, CircleShape))
        }
    }
}
