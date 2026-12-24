// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController

/**
 * Windows-exclusive hub uniting Spatial Room Ambilight & HA Lights with the full OmniDesk suite:
 * Monitor Adalight WS2812B & Desk Glow, Keyboard RGB/TFT/Hall-Effect, Logitech HID++, and Windows PC.
 */
@Composable
fun OmniDeskAndLightsView(controller: DesktopAppController) {
    val state by controller.state.collectAsState()
    val omni by controller.omnideskStatus.collectAsState()
    val sidecarOnline by controller.omnideskSidecar.running.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Raum-Lichter", "Monitor & Case", "Tastatur", "Maus", "Windows PC")

    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(tr("desk_omni_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    if (sidecarOnline || omni.daemonOnline) "OmniDesk Daemon verbunden (:17890)" else "Fallback-Modus (Daemon nicht aktiv)",
                    color = if (sidecarOnline || omni.daemonOnline) DesktopColors.Accent else DesktopColors.TextMuted,
                )
            }
            OutlinedButton(onClick = controller::refreshOmniDeskStatus) { Text(tr("desk_omni_refresh")) }
        }

        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(selected = selectedTab == idx, onClick = { selectedTab = idx }, text = { Text(title) })
            }
        }

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (selectedTab) {
                0 -> DesktopSpatialLightsPanel(state, controller)
                1 -> OmniDeskMonitorAndCasePanel(omni, controller)
                2 -> OmniDeskKeyboardPanel(omni, controller)
                3 -> OmniDeskLogitechPanel(omni, controller)
                4 -> OmniDeskPcPanel(omni, controller)
            }
        }
    }
}
