package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.apps.ContinueItem
import app.flick.tv.homeassistant.HaControl
import de.faserf.common.EcosystemConfigStore

enum class LauncherTab(val label: String) {
    ForYou("For you"),
    MoviesTv("Movies & TV"),
    HomeAssistant("Home Assistant"),
    Hermes("Hermes"),
    Apps("Apps"),
}

/**
 * Persistent Google TV-style top tab bar with crisp active pill highlight.
 */
@Composable
fun GoogleTvTopTabs(
    selected: LauncherTab,
    onSelect: (LauncherTab) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LauncherTab.entries.forEach { tab ->
            val isActive = tab == selected
            Button(
                onClick = { onSelect(tab) },
                colors = ButtonDefaults.colors(
                    containerColor = if (isActive) Color(0xFF38BDF8) else Color(0x661E293B),
                    contentColor = if (isActive) Color(0xFF020617) else Color(0xFFE2E8F0),
                ),
            ) {
                Text(tab.label, fontSize = 14.sp)
            }
        }
        Box(Modifier.weight(1f))
        Button(
            onClick = onOpenSettings,
            colors = ButtonDefaults.colors(
                containerColor = Color(0x661E293B),
                contentColor = Color.White,
            ),
        ) {
            Text("Settings", fontSize = 14.sp)
        }
    }
}

/**
 * Dedicated Home Assistant Interactions & Dashboards tab.
 */
@Composable
fun HomeAssistantTabScreen(
    configStore: EcosystemConfigStore,
    controls: List<HaControl>,
    onToggleControl: (HaControl) -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onBackHome: () -> Unit,
) {
    val cfg = configStore.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF07111F), Color(0xFF020617))))
            .padding(horizontal = 40.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Home Assistant & Dashboards", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0F172A), RoundedCornerShape(14.dp))
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text("MQTT: ${if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Pending config"}", color = Color(0xFF38BDF8))
            Text("Local ADB: ${if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Off"}", color = Color(0xFF94A3B8))
            Text("Media Hub: ${if (cfg.mediaHubConfigured) "Linked" else "Auto-discovering"}", color = Color(0xFF94A3B8))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onOpenDashboard) { Text("Open HA Kiosk Dashboard") }
            Button(onClick = onOpenSettings) { Text("Configure MQTT & HA") }
            Button(onClick = onBackHome) { Text("Back to For you") }
        }
        if (controls.isEmpty()) {
            Text("No Home Assistant entities pinned yet. Pair HA or configure MQTT Auto-Discovery in Settings.", color = Color(0xFF94A3B8))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                controls.take(8).forEach { ctrl ->
                    Button(onClick = { onToggleControl(ctrl) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${ctrl.name} (${ctrl.id}) — ${ctrl.state ?: "unknown"}")
                    }
                }
            }
        }
    }
}

/**
 * Compact Live Hero banner rendered at the top of the Google TV `For you` tab.
 */
@Composable
fun LiveHeroBanner(
    item: ContinueItem?,
    onResume: (ContinueItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (item == null) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(listOf(Color(0xCC020617), Color(0x330F172A))),
                RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1)
            val info = buildString {
                if (item.subtitle.isNotBlank()) append(item.subtitle)
                if (item.remainingMinutes > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${item.remainingMinutes} min remaining")
                }
            }
            if (info.isNotBlank()) Text(info, color = Color(0xFFCBD5E1), fontSize = 12.sp, maxLines = 1)
        }
        Button(onClick = { onResume(item) }) { Text("Resume") }
    }
}
