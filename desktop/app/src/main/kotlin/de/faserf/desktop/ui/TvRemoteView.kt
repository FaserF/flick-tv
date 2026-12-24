// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.phonelink.PhoneFilesTab
import de.faserf.desktop.ui.phonelink.PhoneLinkView
import de.faserf.desktop.ui.phonelink.PhoneScreenStreamTab
import de.faserf.desktop.ui.remote.TvAppsPanel
import de.faserf.desktop.ui.remote.TvTweaksPanel
import de.faserf.desktop.ui.remote.TvVitalsPanel

private enum class TvRemoteTab(val label: String) {
    DISPLAY("Display"),
    DPAD("D-Pad"),
    VITALS("Vitals"),
    APPS("Apps"),
    FILES("Files"),
    TWEAKS("Tweaks"),
    PHONE_LINK("Phone Link"),
}

/** Complete 7-tab TV & Device Remote matching Jarvis parity. */
@Composable
fun TvRemoteView(state: DesktopUiState, controller: DesktopAppController) {
    var activeTab by remember { mutableStateOf(TvRemoteTab.DPAD) }
    var hostInput by remember(state.preferences.tvCompanionHost) { mutableStateOf(state.preferences.tvCompanionHost) }
    var textInput by remember { mutableStateOf("") }
    val plState by controller.phoneLink.state.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("TV & Device Remote", "7-tab control via Companion :8765 & Phone Link :8766")

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (tab in TvRemoteTab.entries) {
                ProviderPill(label = tab.label, selected = activeTab == tab, onClick = { activeTab = tab })
            }
        }

        when (activeTab) {
            TvRemoteTab.DISPLAY -> PhoneScreenStreamTab(plState, controller.phoneLink)
            TvRemoteTab.DPAD -> {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = { Text(tr("desk_tv_host_ip")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { controller.updatePreferences { it.copy(tvCompanionHost = hostInput.trim()) } }) {
                            Text(tr("desk_save_tv"))
                        }
                    }
                }
                GlassCard {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(onClick = { controller.sendRemoteKey("DPAD_UP") }) { Text(tr("desk_up")) }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { controller.sendRemoteKey("DPAD_LEFT") }) { Text(tr("desk_left")) }
                            Button(onClick = { controller.sendRemoteKey("DPAD_CENTER") }) { Text("OK") }
                            OutlinedButton(onClick = { controller.sendRemoteKey("DPAD_RIGHT") }) { Text(tr("desk_right")) }
                        }
                        OutlinedButton(onClick = { controller.sendRemoteKey("DPAD_DOWN") }) { Text(tr("desk_down")) }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedButton(onClick = { controller.sendRemoteKey("BACK") }) { Text(tr("desk_back")) }
                            OutlinedButton(onClick = { controller.sendRemoteKey("HOME") }) { Text(tr("desk_home")) }
                            OutlinedButton(onClick = { controller.sendRemoteKey("MEDIA_PLAY_PAUSE") }) { Text(tr("desk_play_pause")) }
                            OutlinedButton(onClick = { controller.sendRemoteKey("VOLUME_DOWN") }) { Text(tr("desk_vol_minus")) }
                            OutlinedButton(onClick = { controller.sendRemoteKey("VOLUME_UP") }) { Text(tr("desk_vol_plus")) }
                        }
                    }
                }
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = textInput,
                            onValueChange = { textInput = it },
                            label = { Text(tr("desk_send_text_tv")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            val value = textInput.trim()
                            if (value.isNotEmpty()) {
                                controller.sendRemoteText(value)
                                textInput = ""
                            }
                        }) { Text(tr("desk_send")) }
                    }
                }
            }
            TvRemoteTab.VITALS -> TvVitalsPanel(controller.phoneLink)
            TvRemoteTab.APPS -> TvAppsPanel(controller.phoneLink)
            TvRemoteTab.FILES -> PhoneFilesTab(plState, controller.phoneLink)
            TvRemoteTab.TWEAKS -> TvTweaksPanel(controller.phoneLink)
            TvRemoteTab.PHONE_LINK -> PhoneLinkView(controller.phoneLink)
        }
    }
}
