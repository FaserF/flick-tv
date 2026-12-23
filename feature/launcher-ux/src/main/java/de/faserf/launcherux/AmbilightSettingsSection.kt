package de.faserf.launcherux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.TuningConfigStore

/**
 * Compact settings section for opt-in screen-to-HA Ambilight sync, live status,
 * segment placement calibration, and snapshot restoration.
 */
@Composable
fun AmbilightSettingsItems(
    tuningStore: TuningConfigStore?,
    statusSummary: String,
    onCalibrate: () -> Unit,
    onRestoreLights: () -> Unit,
    onNotice: (String) -> Unit,
) {
    if (tuningStore == null) return
    val tuning by tuningStore.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AmbilightRow(
            title = "Ambilight & light sync (opt-in)",
            detail = if (tuning.ambilightEnabled) "ON · $statusSummary" else "OFF · Sync screen colors to active HA lights",
            icon = Icons.Default.Lightbulb,
        ) {
            val next = !tuning.ambilightEnabled
            tuningStore.update { it.copy(ambilightEnabled = next) }
            onNotice("Ambilight: ${if (next) "ON" else "OFF"}")
        }
        AmbilightRow(
            title = "Calibrate segments",
            detail = "Cycle each segment red for 3 s to check placement",
            icon = Icons.Default.Tune,
        ) {
            onCalibrate()
            onNotice("Ambilight calibration started")
        }
        AmbilightRow(
            title = "Restore lights",
            detail = "Stop sync and restore previous colors/effects",
            icon = Icons.Default.Restore,
        ) {
            onRestoreLights()
            onNotice("Restoring saved light states")
        }
    }
}

@Composable
private fun AmbilightRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x441E293B),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = Color(0x99FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}
