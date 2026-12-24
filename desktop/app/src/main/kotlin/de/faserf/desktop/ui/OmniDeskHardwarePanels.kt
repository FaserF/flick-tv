// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.omnidesk.HallEffectConfig
import de.faserf.desktop.omnidesk.OmniDeskLightingMode
import de.faserf.desktop.omnidesk.OmniDeskStatus
import de.faserf.desktop.state.DesktopAppController
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun OmniDeskMonitorAndCasePanel(status: OmniDeskStatus, controller: DesktopAppController) {
    val scope = rememberCoroutineScope()
    val ambi = status.ambilight
    val i18nBundle = LocalDesktopI18n.current
    val onOff = { b: Boolean -> if (b) i18nBundle.get("desk_on") else i18nBundle.get("desk_off") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("desk_omni_monitor_strip"), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightPower(!ambi.power); controller.refreshOmniDeskStatus() } }) {
                    Text(if (ambi.power) tr("desk_omni_strip_off") else tr("desk_omni_strip_on"))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMonitorDeskGlow(!ambi.deskGlow); controller.refreshOmniDeskStatus() } }) {
                    Text(tr("desk_omni_desk_glow", onOff(ambi.deskGlow)))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightTuning(blackBarRemoval = !ambi.blackBarRemoval); controller.refreshOmniDeskStatus() } }) {
                    Text(tr("desk_omni_black_bar", onOff(ambi.blackBarRemoval)))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.identifyMonitorStrip() } }) { Text(tr("desk_omni_identify")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ambilight", "rainbow", "audio_rhythm", "moodlight", "win_accent").forEach { mode ->
                    FilterChip(
                        selected = ambi.mode.equals(mode, true),
                        onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightMode(mode); controller.refreshOmniDeskStatus() } },
                        label = { Text(mode) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightSchedule(!ambi.daylightAutoSchedule); controller.refreshOmniDeskStatus() } }) {
                    Text(tr("desk_omni_solar_schedule", onOff(ambi.daylightAutoSchedule)))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.notifyMonitorStrip("#FF5500", 3, false) } }) {
                    Text(tr("desk_omni_alert_flash"))
                }
            }
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("desk_omni_case_leds"), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(!ambi.casePower, sync = ambi.caseSync); controller.refreshOmniDeskStatus() } }) {
                    Text(if (ambi.casePower) tr("desk_omni_case_off") else tr("desk_omni_case_on"))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(ambi.casePower, sync = !ambi.caseSync); controller.refreshOmniDeskStatus() } }) {
                    Text(tr("desk_omni_sync_monitor", onOff(ambi.caseSync)))
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(true, colorHex = "#38BDF8") } }) { Text(tr("desk_omni_blue")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(true, colorHex = "#FF8C28") } }) { Text(tr("desk_omni_warm")) }
            }
        }
    }
}

@Composable
fun OmniDeskKeyboardPanel(status: OmniDeskStatus, controller: DesktopAppController) {
    val scope = rememberCoroutineScope()
    val defaultCard = tr("desk_omni_default_card")
    var cardText by remember { mutableStateOf(defaultCard) }
    var actuationMm by remember { mutableFloatStateOf(1.6f) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("desk_omni_keyboards_header", status.keyboards.size, status.activeProfile + 1, status.pollingHz), fontWeight = FontWeight.SemiBold)
            status.keyboards.forEach { kb ->
                Text("• ${kb.modelName} (${kb.layout}) · ${if (kb.online) tr("desk_online") else tr("desk_offline")} ${kb.batteryPct?.let { "· $it%" }.orEmpty()}")
            }
            Text(tr("desk_omni_rgb_source"), color = DesktopColors.TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmniDeskLightingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = status.lightingMode == mode,
                        onClick = { scope.launch { controller.omnideskClient.setLightingSource(mode); controller.refreshOmniDeskStatus() } },
                        label = { Text(mode.label) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (0..3).forEach { p ->
                    OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setProfile(p); controller.refreshOmniDeskStatus() } }) {
                        Text(tr("desk_omni_profile", p + 1))
                    }
                }
                listOf(1000, 4000, 8000).forEach { hz ->
                    OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPollingRate(hz); controller.refreshOmniDeskStatus() } }) { Text("${hz}Hz") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = cardText, onValueChange = { cardText = it }, label = { Text(tr("desk_omni_tft_label")) }, modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.pushScreenCard("Launcher", cardText) } }) { Text(tr("desk_send")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setScreenLiveCard("pc") } }) { Text(tr("desk_omni_live_pc")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.syncScreenClock() } }) { Text(tr("desk_omni_clock_sync")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("desk_omni_hall_effect", "%.1f".format(actuationMm)))
                Slider(value = actuationMm, onValueChange = { actuationMm = it }, valueRange = 0.2f..3.8f, modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.setHallEffectConfig(HallEffectConfig(actuationMm, rapidTriggerEnabled = true)) } }) {
                    Text(tr("desk_omni_apply"))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMainLight("static", "#38BDF8", 80) } }) { Text(tr("desk_omni_main_cyan")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setSideLight("breathing", "#FF8C28", 75) } }) { Text(tr("desk_omni_side_warm")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setZoneOverlay(1, "wasd", "#FF3333", "pulse", 8) } }) { Text(tr("desk_omni_ha_alert_wasd")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.toggleAllLights(false) } }) { Text(tr("desk_omni_all_leds_off")) }
            }
        }
    }
}

@Composable
fun OmniDeskLogitechPanel(status: OmniDeskStatus, controller: DesktopAppController) {
    val scope = rememberCoroutineScope()
    val logi = status.logitech
    var dpi by remember(logi.currentDpi) { mutableFloatStateOf(logi.currentDpi.toFloat()) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("desk_omni_mouse_header", logi.name, logi.batteryPct, if (logi.isCharging) tr("desk_omni_charging") else ""), fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DPI: ${dpi.toInt()}")
                Slider(value = dpi, onValueChange = { dpi = it }, valueRange = logi.minDpi.toFloat()..logi.maxDpi.toFloat(), modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.setLogitechDpi(dpi.toInt()); controller.refreshOmniDeskStatus() } }) { Text(tr("desk_omni_set")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechSmartShift("Ratchet"); controller.refreshOmniDeskStatus() } }) { Text(tr("desk_omni_ratchet")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechSmartShift("Free"); controller.refreshOmniDeskStatus() } }) { Text(tr("desk_omni_free_spin")) }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechScrollInversion(!logi.scrollInverted); controller.refreshOmniDeskStatus() } }) {
                    Text(tr("desk_omni_scroll_invert", if (logi.scrollInverted) tr("desk_on") else tr("desk_off")))
                }
            }
        }
    }
}

@Composable
fun OmniDeskPcPanel(status: OmniDeskStatus, controller: DesktopAppController) {
    val pc = status.pc
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("desk_omni_pc_title"), fontWeight = FontWeight.SemiBold)
            Text(tr("desk_omni_pc_stats", pc.cpuUsagePct.toInt(), pc.ramUsagePct.toInt(), pc.diskFreeGb.toInt()))
            Text(
                tr("desk_omni_pc_gpu", pc.gpuTempC?.let { "${it.toInt()}°C" } ?: "-", pc.gpuPowerW?.let { "${it.toInt()} W" } ?: "-", pc.activeWindow.ifBlank { "-" }),
                color = DesktopColors.TextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "lock")) }) { Text(tr("desk_omni_lock")) }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "monitor_off")) }) { Text(tr("desk_omni_monitor_off")) }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "sleep")) }) { Text(tr("desk_omni_sleep")) }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "media_play_pause")) }) { Text(tr("desk_omni_play_pause")) }
            }
        }
    }
}
