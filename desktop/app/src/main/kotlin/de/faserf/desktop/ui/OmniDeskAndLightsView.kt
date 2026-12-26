// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController

/**
 * Windows-exclusive hub uniting Spatial Room Ambilight & HA Lights with the full OmniDesk suite.
 */
@Composable
fun OmniDeskAndLightsView(controller: DesktopAppController) {
    val state by controller.state.collectAsState()
    val omni by controller.omnideskStatus.collectAsState()
    val sidecarOnline by controller.omnideskSidecar.running.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        tr("desk_omni_tab_lights"),
        tr("desk_omni_tab_monitor"),
        tr("desk_omni_tab_keyboard"),
        tr("desk_omni_tab_mouse"),
        tr("desk_omni_tab_pc"),
    )

    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(tr("desk_omni_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    if (sidecarOnline || omni.daemonOnline) tr("desk_omni_daemon_online") else tr("desk_omni_daemon_offline"),
                    color = if (sidecarOnline || omni.daemonOnline) DesktopColors.Accent else DesktopColors.TextMuted,
                )
            }
            val refreshLabel = tr("desk_omni_refresh")
            FaserfContextMenuArea(
                items = { desktopContextMenuItems(refreshLabel = refreshLabel, onRefresh = controller::refreshOmniDeskStatus) },
            ) {
                OutlinedButton(
                    modifier = Modifier.faserfPointerHand(),
                    onClick = controller::refreshOmniDeskStatus,
                ) { Text(refreshLabel) }
            }
        }

        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    modifier = Modifier.faserfPointerHand(),
                    text = { Text(title) },
                )
            }
        }

        FaserfScrollableColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
