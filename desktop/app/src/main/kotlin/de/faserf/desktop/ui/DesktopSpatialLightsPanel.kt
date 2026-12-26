// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.ambilight.LampDistance
import de.faserf.ambilight.LampZone
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.desktop.ambilight.DesktopCaptureMode
import de.faserf.desktop.ambilight.WindowsScreenCapture
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState

/** Desktop Spatial Room Ambilight & configurable HA lamp editor (defaults to Living Room). */
@Composable
fun DesktopSpatialLightsPanel(state: DesktopUiState, controller: DesktopAppController) {
    val ambCfg by controller.roomAmbilight.config.collectAsState()
    val ambActive by controller.roomAmbilight.active.collectAsState()
    val monitors = remember { WindowsScreenCapture.listMonitors() }
    val lamps = remember(ambCfg.roomProfile, ambCfg.lampsJson) { ambCfg.resolvedLamps() }
    val activeRoomProfile = de.faserf.desktop.state.DesktopPreferences.normalizeRoomProfile(ambCfg.roomProfile)

    fun applyConfig(next: de.faserf.desktop.ambilight.DesktopAmbilightConfig) {
        controller.roomAmbilight.updateConfig(next)
        controller.updatePreferences {
            it.copy(
                lightingRoomProfile = next.roomProfile,
                lightingLampsJson = next.lampsJson,
                lightingMonitorIndex = next.monitorIndex,
                lightingCaptureMode = next.captureMode.id,
                lightingDynamicBrightness = next.dynamicBrightness,
                lightingNightMaxBrightness = next.nightMaxBrightness,
                lightingAutoTurnOnDark = next.autoTurnOnDark,
            )
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(tr("desk_ambilight_title"), fontWeight = FontWeight.SemiBold)
                    Text(
                        "Active: ${if (ambActive) "YES" else "NO"} · Profile: $activeRoomProfile · Mode: ${ambCfg.captureMode.label}",
                        color = DesktopColors.TextMuted,
                    )
                }
                Switch(checked = ambCfg.enabled, onCheckedChange = { applyConfig(ambCfg.copy(enabled = it)) })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("living_room" to "Living Room", "bedroom" to "Bedroom", "custom" to "Custom").forEach { (id, label) ->
                    FilterChip(
                        selected = activeRoomProfile.equals(id, true),
                        onClick = { applyConfig(ambCfg.copy(roomProfile = id, lampsJson = if (id == "custom") RoomPresets.encodeLamps(lamps) else "")) },
                        label = { Text(label) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopCaptureMode.entries.forEach { mode ->
                    FilterChip(
                        selected = ambCfg.captureMode == mode,
                        onClick = { applyConfig(ambCfg.copy(captureMode = mode)) },
                        label = { Text(mode.label) },
                    )
                }
            }

            if (monitors.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("desk_ambilight_monitor"), color = DesktopColors.TextMuted)
                    monitors.forEach { m ->
                        FilterChip(
                            selected = ambCfg.monitorIndex == m.index,
                            onClick = { applyConfig(ambCfg.copy(monitorIndex = m.index)) },
                            label = { Text(m.label) },
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = ambCfg.dynamicBrightness, onCheckedChange = { applyConfig(ambCfg.copy(dynamicBrightness = it)) })
                    Text(tr("desk_ambilight_dynamic_brightness"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = ambCfg.autoTurnOnDark, onCheckedChange = { applyConfig(ambCfg.copy(autoTurnOnDark = it)) })
                    Text(tr("desk_ambilight_auto_dark"))
                }
                Text("Nacht-Limit: ${ambCfg.nightMaxBrightness}%")
                OutlinedButton(onClick = {
                    val next = if (ambCfg.nightMaxBrightness >= 80) 30 else ambCfg.nightMaxBrightness + 5
                    applyConfig(ambCfg.copy(nightMaxBrightness = next.coerceIn(15, 100)))
                }) { Text("+5%") }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("desk_ambilight_lamps"), fontWeight = FontWeight.SemiBold)
            lamps.forEachIndexed { idx, lamp ->
                fun updateLamp(next: SpatialLampSpec) {
                    val list = lamps.toMutableList().apply { set(idx, next.normalized()) }
                    applyConfig(ambCfg.copy(lampsJson = RoomPresets.encodeLamps(list)))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = lamp.enabled, onCheckedChange = { updateLamp(lamp.copy(enabled = it)) })
                    Column(Modifier.weight(1f)) {
                        Text(lamp.label, fontWeight = FontWeight.Medium)
                        Text(lamp.entityId, color = DesktopColors.TextMuted)
                    }
                    OutlinedButton(onClick = {
                        val next = LampZone.entries[(LampZone.entries.indexOf(lamp.zone) + 1) % LampZone.entries.size]
                        updateLamp(lamp.copy(zone = next))
                    }) { Text(lamp.zone.label) }
                    OutlinedButton(onClick = {
                        val next = LampDistance.entries[(LampDistance.entries.indexOf(lamp.distance) + 1) % LampDistance.entries.size]
                        updateLamp(lamp.copy(distance = next))
                    }) { Text(lamp.distance.label) }
                    OutlinedButton(onClick = {
                        val nextMin = if (lamp.minBrightnessPct >= 50) 5 else lamp.minBrightnessPct + 5
                        updateLamp(lamp.copy(minBrightnessPct = nextMin))
                    }) { Text("Min ${lamp.minBrightnessPct}%") }
                    OutlinedButton(onClick = {
                        val nextMax = if (lamp.maxBrightnessPct >= 100) lamp.minBrightnessPct else (lamp.maxBrightnessPct + 5).coerceAtMost(100)
                        updateLamp(lamp.copy(maxBrightnessPct = nextMax))
                    }) { Text("Max ${lamp.maxBrightnessPct}%") }
                }
            }
        }
    }
}
