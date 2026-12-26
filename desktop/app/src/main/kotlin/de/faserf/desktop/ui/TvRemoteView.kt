// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.phonelink.PhoneFilesTab
import de.faserf.desktop.ui.phonelink.PhoneLinkView
import de.faserf.desktop.ui.phonelink.PhoneMediaControlsTab
import de.faserf.desktop.ui.phonelink.PhoneScreenStreamTab
import de.faserf.desktop.ui.phonelink.PhoneShellRunnerTab
import de.faserf.desktop.ui.remote.DesktopTvRemoteView
import de.faserf.desktop.ui.remote.TvAppsPanel
import de.faserf.desktop.ui.remote.TvTweaksPanel
import de.faserf.desktop.ui.remote.TvVitalsPanel

private enum class TvRemoteTab(val label: String) {
    DISPLAY("Display"),
    DPAD("D-Pad"),
    COMPANION("TV Companion"),
    MEDIA("Volume & Media"),
    VITALS("Vitals"),
    APPS("Apps"),
    FILES("Files"),
    TWEAKS("Tweaks"),
    SHELL("Shell"),
    PHONE_LINK("Phone Link"),
}

/** Complete TV & Device Remote via Companion :8765 & Phone Link :8766 with 1366x768-friendly layout. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvRemoteView(state: DesktopUiState, controller: DesktopAppController) {
    var activeTab by remember { mutableStateOf(TvRemoteTab.DPAD) }
    var hostInput by remember(state.preferences.tvCompanionHost) { mutableStateOf(state.preferences.tvCompanionHost) }
    var textInput by remember { mutableStateOf("") }
    val plState by controller.phoneLink.state.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader("TV & Device Remote", "Full control via Companion :8765 & Phone Link :8766")

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (tab in TvRemoteTab.entries) {
                ProviderPill(label = tab.label, selected = activeTab == tab, onClick = { activeTab = tab })
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                TvRemoteTab.DISPLAY -> PhoneScreenStreamTab(plState, controller.phoneLink)
                TvRemoteTab.DPAD -> {
                    FaserfScrollableColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FaserfContextMenuArea(
                            items = { desktopContextMenuItems(copyLabel = "Copy Host IP", copyText = hostInput) },
                        ) {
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
                                    Button(
                                        modifier = Modifier.faserfPointerHand(),
                                        onClick = { controller.updatePreferences { it.copy(tvCompanionHost = hostInput.trim()) } },
                                    ) {
                                        Text(tr("desk_save_tv"))
                                    }
                                }
                            }
                        }
                        GlassCard {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("DPAD_UP") }) { Text(tr("desk_up")) }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("DPAD_LEFT") }) { Text(tr("desk_left")) }
                                    Button(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("DPAD_CENTER") }) { Text("OK") }
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("DPAD_RIGHT") }) { Text(tr("desk_right")) }
                                }
                                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("DPAD_DOWN") }) { Text(tr("desk_down")) }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 8.dp),
                                ) {
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("BACK") }) { Text(tr("desk_back")) }
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("HOME") }) { Text(tr("desk_home")) }
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("MEDIA_PLAY_PAUSE") }) { Text(tr("desk_play_pause")) }
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("VOLUME_DOWN") }) { Text(tr("desk_vol_minus")) }
                                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { controller.sendRemoteKey("VOLUME_UP") }) { Text(tr("desk_vol_plus")) }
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
                                Button(
                                    modifier = Modifier.faserfPointerHand(),
                                    onClick = {
                                        val value = textInput.trim()
                                        if (value.isNotEmpty()) {
                                            controller.sendRemoteText(value)
                                            textInput = ""
                                        }
                                    },
                                ) { Text(tr("desk_send")) }
                            }
                        }
                    }
                }
                TvRemoteTab.COMPANION -> DesktopTvRemoteView(
                    initialHost = hostInput.trim(),
                )
                TvRemoteTab.MEDIA -> PhoneMediaControlsTab(controller.phoneLink, onSendKey = controller::sendRemoteKey)
                TvRemoteTab.VITALS -> TvVitalsPanel(controller.phoneLink)
                TvRemoteTab.APPS -> TvAppsPanel(controller.phoneLink)
                TvRemoteTab.FILES -> PhoneFilesTab(plState, controller.phoneLink)
                TvRemoteTab.TWEAKS -> TvTweaksPanel(controller.phoneLink)
                TvRemoteTab.SHELL -> PhoneShellRunnerTab(controller.phoneLink)
                TvRemoteTab.PHONE_LINK -> PhoneLinkView(controller.phoneLink)
            }
        }
    }
}
