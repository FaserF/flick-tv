// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Monitor Adalight / WS2812B & Desk Glow", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightPower(!ambi.power); controller.refreshOmniDeskStatus() } }) {
                    Text(if (ambi.power) "Strip ausschalten" else "Strip einschalten")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMonitorDeskGlow(!ambi.deskGlow); controller.refreshOmniDeskStatus() } }) {
                    Text("Desk Glow: ${if (ambi.deskGlow) "AN" else "AUS"}")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMonitorAmbilightTuning(blackBarRemoval = !ambi.blackBarRemoval); controller.refreshOmniDeskStatus() } }) {
                    Text("Black-Bar Removal: ${if (ambi.blackBarRemoval) "AN" else "AUS"}")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.identifyMonitorStrip() } }) { Text("Identifizieren") }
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
                    Text("Solar-Zeitplan: ${if (ambi.daylightAutoSchedule) "AN" else "AUS"}")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.notifyMonitorStrip("#FF5500", 3, false) } }) {
                    Text("Alert-Flash")
                }
            }
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PC Case LEDs", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(!ambi.casePower, sync = ambi.caseSync); controller.refreshOmniDeskStatus() } }) {
                    Text(if (ambi.casePower) "Case LED Aus" else "Case LED An")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(ambi.casePower, sync = !ambi.caseSync); controller.refreshOmniDeskStatus() } }) {
                    Text("Sync mit Monitor: ${if (ambi.caseSync) "AN" else "AUS"}")
                }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(true, colorHex = "#38BDF8") } }) { Text("Blau") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPcCaseLight(true, colorHex = "#FF8C28") } }) { Text("Warm") }
            }
        }
    }
}

@Composable
fun OmniDeskKeyboardPanel(status: OmniDeskStatus, controller: DesktopAppController) {
    val scope = rememberCoroutineScope()
    var cardText by remember { mutableStateOf("Hallo von Smart Home Launcher") }
    var actuationMm by remember { mutableFloatStateOf(1.6f) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Tastaturen (${status.keyboards.size} erkannt) · Profil ${status.activeProfile + 1} · ${status.pollingHz} Hz", fontWeight = FontWeight.SemiBold)
            status.keyboards.forEach { kb ->
                Text("• ${kb.modelName} (${kb.layout}) · ${if (kb.online) "Online" else "Offline"} ${kb.batteryPct?.let { "· $it%" }.orEmpty()}")
            }
            Text("RGB-Quelle", color = DesktopColors.TextMuted)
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
                    OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setProfile(p); controller.refreshOmniDeskStatus() } }) { Text("Profil ${p + 1}") }
                }
                listOf(1000, 4000, 8000).forEach { hz ->
                    OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setPollingRate(hz); controller.refreshOmniDeskStatus() } }) { Text("${hz}Hz") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = cardText, onValueChange = { cardText = it }, label = { Text("TFT Text / Notification") }, modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.pushScreenCard("Launcher", cardText) } }) { Text("Senden") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setScreenLiveCard("pc") } }) { Text("Live PC") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.syncScreenClock() } }) { Text("Uhr Sync") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hall-Effect Auslösepunkt: ${"%.1f".format(actuationMm)} mm")
                Slider(value = actuationMm, onValueChange = { actuationMm = it }, valueRange = 0.2f..3.8f, modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.setHallEffectConfig(HallEffectConfig(actuationMm, rapidTriggerEnabled = true)) } }) {
                    Text("Übernehmen")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setMainLight("static", "#38BDF8", 80) } }) { Text("Main Cyan") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setSideLight("breathing", "#FF8C28", 75) } }) { Text("Side Warm") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setZoneOverlay(1, "wasd", "#FF3333", "pulse", 8) } }) { Text("HA Alert WASD") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.toggleAllLights(false) } }) { Text("Alle LEDs Aus") }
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
            Text("${logi.name} · Akku ${logi.batteryPct}% ${if (logi.isCharging) "(lädt)" else ""}", fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DPI: ${dpi.toInt()}")
                Slider(value = dpi, onValueChange = { dpi = it }, valueRange = logi.minDpi.toFloat()..logi.maxDpi.toFloat(), modifier = Modifier.weight(1f))
                Button(onClick = { scope.launch { controller.omnideskClient.setLogitechDpi(dpi.toInt()); controller.refreshOmniDeskStatus() } }) { Text("Setzen") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechSmartShift("Ratchet"); controller.refreshOmniDeskStatus() } }) { Text("Ratchet") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechSmartShift("Free"); controller.refreshOmniDeskStatus() } }) { Text("Free-Spin") }
                OutlinedButton(onClick = { scope.launch { controller.omnideskClient.setLogitechScrollInversion(!logi.scrollInverted); controller.refreshOmniDeskStatus() } }) {
                    Text("Scroll Invert: ${if (logi.scrollInverted) "AN" else "AUS"}")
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
            Text("Windows PC Telemetrie & Steuerung", fontWeight = FontWeight.SemiBold)
            Text("CPU: ${pc.cpuUsagePct.toInt()}% · RAM: ${pc.ramUsagePct.toInt()}% · Disk C frei: ${pc.diskFreeGb.toInt()} GB")
            Text("GPU: ${pc.gpuTempC?.let { "${it.toInt()}°C" } ?: "-"} · ${pc.gpuPowerW?.let { "${it.toInt()} W" } ?: "-"} · Fenster: ${pc.activeWindow.ifBlank { "-" }}", color = DesktopColors.TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "lock")) }) { Text("Sperren") }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "monitor_off")) }) { Text("Monitor Aus") }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "sleep")) }) { Text("Ruhezustand") }
                OutlinedButton(onClick = { controller.dispatchOmniDeskCommand("pc_action", JSONObject().put("command", "media_play_pause")) }) { Text("Play/Pause") }
            }
        }
    }
}
