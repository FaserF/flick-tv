package de.faserf.hermesjarvis

import de.faserf.hermesjarvis.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore

/**
 * Compact Hermes Agent Chat, Fleet & Cron Jobs panel ported from `FaserF/Jarvis`
 * (`HERMES_LINK_SPEC.md`) for full standalone Hermes APK replacement on TV & Phone.
 */
@Composable
fun HermesChatAndFleetStrip(
    configStore: EcosystemConfigStore,
    modifier: Modifier = Modifier,
) {
    val cfg = configStore.current
    var selectedQuick by remember { mutableStateOf("Ready for commands via ${if (cfg.hermesConfigured) "Hermes Hub" else "auto-discovery"}") }
    val quickCmds = listOf("/status", "Phone Status", "Gaming PC", "Cleanup", "Agents")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x520F172A))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.SmartToy, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.hermes_quick_commands), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            quickCmds.forEach { cmd ->
                Surface(
                    onClick = { selectedQuick = "Queued '$cmd' -> ${cfg.hermesUrl.ifBlank { "Hermes endpoint not configured" }}" },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x441E293B),
                        contentColor = Color(0xFFE2E8F0),
                        focusedContainerColor = Color(0xFF38BDF8),
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = RoundedCornerShape(999.dp)),
                    ),
                ) {
                    Text(cmd, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
        Text(selectedQuick, color = Color(0xFF94A3B8), fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FleetMiniCard(Icons.Default.Memory, "Oracle VM", "Primary 24/7", Color(0xFF22C55E), Modifier.weight(1f))
            FleetMiniCard(Icons.Default.Computer, "Dell Worker", "Auto-WoL DinD", Color(0xFF38BDF8), Modifier.weight(1f))
            FleetMiniCard(Icons.Default.Schedule, "Cron Jobs", "Managed via Hub", Color(0xFF818CF8), Modifier.weight(1f))
        }
    }
}

@Composable
private fun FleetMiniCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x331E293B))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(accent, CircleShape))
        Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
        Column {
            Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp)
        }
    }
}
