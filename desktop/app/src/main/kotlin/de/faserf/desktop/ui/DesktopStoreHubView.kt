// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController

/** Unified Store Hub hosting desktop Apps (WinGet + Fleet Push) and Plugins & Extensions. */
@Composable
fun DesktopStoreHubView(controller: DesktopAppController) {
    val store by controller.pluginHost.state.collectAsState()
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    var section by remember { mutableStateOf("apps") }
    val appStoreWingetEnabled = store.configs["app-store"]?.options?.get("enable_winget_desktop") as? Boolean ?: true

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(tr("desk_store_hub_title"), tr("desk_store_hub_subtitle"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderPill(tr("desk_store_tab_apps"), selected = section == "apps") { section = "apps" }
            ProviderPill(tr("desk_store_tab_plugins"), selected = section == "plugins") { section = "plugins" }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (section) {
                "apps" -> DesktopAppStorePanel(
                    enableWinget = appStoreWingetEnabled,
                    pairedDevices = pairedPeers.map { it.peerId to it.peerName },
                    onSendRemoteInstall = { target, payload -> controller.relayClient.sendRemoteInstall(target, payload) },
                    onHandoff = {
                        controller.openHandoff(
                            de.faserf.cast.handoff.UniversalHandoffPayload(
                                kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                                title = "App Store",
                                virtualAppId = "store",
                                virtualAppRoute = "store",
                            ),
                        )
                    },
                )
                "plugins" -> Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    PluginStoreView(controller = controller)
                }
            }
        }
    }
}
