// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.automation.ActionSpec
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AutomationRule
import de.faserf.automation.ConditionSpec
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.SmartAutomationPresetsExtra
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.DistinctChimePlayer
import de.faserf.hamqtt.HomePresenceMonitor
import kotlinx.coroutines.launch

/**
 * Pixel 18 Material 3 Expressive Quick-Setup sheet for presets with 1-tap Current Wi-Fi SSID,
 * live Home Assistant entity picker (`cover.*`, `light.*`, `input_boolean.*`, `person.*`,
 * `binary_sensor.*`, `scene.*`), custom doorbell chime preview & Android ringtone picker.
 */
@Composable
fun AutomationPresetWizardContent(
    rule: AutomationRule,
    onSave: (AutomationRule) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entities by remember { mutableStateOf<List<HaEntityOption>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var homeSsid by remember { mutableStateOf(HomePresenceMonitor.getHomeSsidPattern(context)) }
    var personEntity by remember { mutableStateOf(HomePresenceMonitor.getPersonEntityId(context)) }
    var homeMode by remember { mutableStateOf("silent") }
    var awayMode by remember { mutableStateOf("vibrate") }
    var selectedMonitoring by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.HaServiceCall>().firstOrNull()?.targetDevice.orEmpty()) }
    var doorbellEntity by remember { mutableStateOf(rule.triggers.filterIsInstance<TriggerSpec.HaEntityStateTrigger>().firstOrNull()?.entityId.orEmpty()) }
    var soundPreset by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.PlayCustomSound>().firstOrNull()?.soundPreset ?: "doorbell_chime") }
    var customUri by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.PlayCustomSound>().firstOrNull()?.customUri.orEmpty()) }
    var bypassSilent by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.PlayCustomSound>().firstOrNull()?.bypassSilent ?: true) }
    var soundVolume by remember { mutableFloatStateOf((rule.actions.filterIsInstance<ActionSpec.PlayCustomSound>().firstOrNull()?.volumePercent ?: 85).toFloat()) }
    var alarmOnRinging by remember { mutableStateOf(rule.triggers.filterIsInstance<TriggerSpec.AlarmClockEvent>().firstOrNull()?.event != AlarmEventKind.DISMISSED) }
    var disableAirplane by remember { mutableStateOf(true) }
    var waitSec by remember { mutableFloatStateOf(20f) }
    var selectedCovers by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.HaServiceCall>().firstOrNull { it.domain == "cover" }?.targetDevice.orEmpty()) }
    var coverPos by remember { mutableFloatStateOf(30f) }
    var selectedLights by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.HaServiceCall>().firstOrNull { it.domain == "light" }?.targetDevice.orEmpty()) }
    var lightPct by remember { mutableFloatStateOf(35f) }
    var selectedScene by remember { mutableStateOf(rule.actions.filterIsInstance<ActionSpec.HaServiceCall>().firstOrNull { it.domain == "scene" || it.domain == "script" }?.targetDevice.orEmpty()) }

    val ringtonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (uri != null) {
                customUri = uri.toString()
                soundPreset = "custom_uri"
            }
        }
    }

    LaunchedEffect(rule.id) {
        val filter = when (rule.id) {
            SmartAutomationPresetsExtra.PRESET_HOME_AWAY_RINGER_HA -> setOf("input_boolean", "switch", "person")
            SmartAutomationPresetsExtra.PRESET_DOORBELL_DISTINCT_CHIME -> setOf("binary_sensor", "sensor", "input_boolean")
            SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP -> setOf("cover", "light", "scene", "script")
            else -> emptySet()
        }
        entities = HaEntityPickerClient.fetchEntities(context, filter)
    }

    Column(modifier = modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(rule.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(rule.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (rule.id) {
                SmartAutomationPresetsExtra.PRESET_HOME_AWAY_RINGER_HA -> {
                    item {
                        OutlinedTextField(
                            value = homeSsid,
                            onValueChange = { homeSsid = it },
                            label = { Text(stringResource(R.string.auto_wizard_home_ssid)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        TextButton(onClick = {
                            val live = HomePresenceMonitor.currentWifiSsid(context)
                            if (live.isNotBlank()) homeSsid = live
                        }) {
                            Text(stringResource(R.string.auto_wizard_use_current_wifi))
                        }
                    }
                    item {
                        Text(stringResource(R.string.auto_wizard_ringer_home), style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("silent", "vibrate", "normal")) { m ->
                                FilterChip(selected = homeMode == m, onClick = { homeMode = m }, label = { Text(m.replaceFirstChar(Char::uppercase)) })
                            }
                        }
                        Text(stringResource(R.string.auto_wizard_ringer_away), style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("vibrate", "normal", "silent")) { m ->
                                FilterChip(selected = awayMode == m, onClick = { awayMode = m }, label = { Text(m.replaceFirstChar(Char::uppercase)) })
                            }
                        }
                    }
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_ha_monitoring),
                            value = selectedMonitoring,
                            onValueChange = { selectedMonitoring = it },
                            options = entities.filter { it.domain in setOf("input_boolean", "switch") },
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = true,
                        )
                    }
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_ha_person),
                            value = personEntity,
                            onValueChange = { personEntity = it },
                            options = entities.filter { it.domain == "person" },
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = false,
                        )
                    }
                }
                SmartAutomationPresetsExtra.PRESET_DOORBELL_DISTINCT_CHIME -> {
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_doorbell_entity),
                            value = doorbellEntity,
                            onValueChange = { doorbellEntity = it },
                            options = entities,
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = false,
                        )
                    }
                    item {
                        Text(stringResource(R.string.auto_wizard_sound_preset), style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("doorbell_chime", "doorbell_westminster", "soft_chime", "alert_pulse")) { p ->
                                FilterChip(
                                    selected = soundPreset == p,
                                    onClick = { soundPreset = p; customUri = "" },
                                    label = { Text(p.replace("_", " ")) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    DistinctChimePlayer.play(context, ActionSpec.PlayCustomSound(soundPreset, customUri, bypassSilent, soundVolume.toInt(), 1))
                                }
                            }) { Text(stringResource(R.string.auto_wizard_preview_sound)) }
                            OutlinedButton(onClick = {
                                val pick = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                }
                                ringtonePicker.launch(pick)
                            }) { Text(stringResource(R.string.auto_wizard_pick_ringtone)) }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.auto_wizard_bypass_silent), modifier = Modifier.weight(1f))
                            Switch(checked = bypassSilent, onCheckedChange = { bypassSilent = it })
                        }
                        Text("${stringResource(R.string.auto_wizard_volume)}: ${soundVolume.toInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(value = soundVolume, onValueChange = { soundVolume = it }, valueRange = 10f..100f)
                    }
                }
                SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP -> {
                    item {
                        Text(stringResource(R.string.auto_wizard_alarm_timing), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = alarmOnRinging, onClick = { alarmOnRinging = true }, label = { Text(stringResource(R.string.auto_wizard_on_ringing)) })
                            FilterChip(selected = !alarmOnRinging, onClick = { alarmOnRinging = false }, label = { Text(stringResource(R.string.auto_wizard_on_dismissed)) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.auto_wizard_disable_airplane), modifier = Modifier.weight(1f))
                            Switch(checked = disableAirplane, onCheckedChange = { disableAirplane = it })
                        }
                        Text("${stringResource(R.string.auto_wizard_wait_net)}: ${waitSec.toInt()}s", style = MaterialTheme.typography.labelMedium)
                        Slider(value = waitSec, onValueChange = { waitSec = it }, valueRange = 5f..35f)
                    }
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_covers),
                            value = selectedCovers,
                            onValueChange = { selectedCovers = it },
                            options = entities.filter { it.domain == "cover" },
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = true,
                        )
                        Text("${stringResource(R.string.auto_wizard_cover_pos)}: ${coverPos.toInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(value = coverPos, onValueChange = { coverPos = it }, valueRange = 0f..100f)
                    }
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_lights),
                            value = selectedLights,
                            onValueChange = { selectedLights = it },
                            options = entities.filter { it.domain == "light" },
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = true,
                        )
                        Text("${stringResource(R.string.auto_wizard_light_pct)}: ${lightPct.toInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(value = lightPct, onValueChange = { lightPct = it }, valueRange = 10f..100f)
                    }
                    item {
                        EntityPickerBlock(
                            label = stringResource(R.string.auto_wizard_scene),
                            value = selectedScene,
                            onValueChange = { selectedScene = it },
                            options = entities.filter { it.domain in setOf("scene", "script") },
                            search = search,
                            onSearchChange = { search = it },
                            multiSelect = false,
                        )
                    }
                }
                else -> {
                    item {
                        OutlinedTextField(
                            value = homeSsid,
                            onValueChange = { homeSsid = it },
                            label = { Text(stringResource(R.string.auto_wizard_home_ssid)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.routine_cancel))
            }
            Button(
                onClick = {
                    val saved = when (rule.id) {
                        SmartAutomationPresetsExtra.PRESET_HOME_AWAY_RINGER_HA -> {
                            HomePresenceMonitor.saveConfig(context, homeSsid, personEntity)
                            rule.copy(
                                enabled = true,
                                triggers = listOf(TriggerSpec.WifiSsidState(homeSsid.ifBlank { "HOME_WIFI" }, inverted = false)),
                                actions = buildList {
                                    add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, homeMode))
                                    if (selectedMonitoring.isNotBlank()) add(ActionSpec.HaServiceCall("input_boolean", "turn_on", selectedMonitoring))
                                    add(ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "home")))
                                },
                                exitActions = buildList {
                                    add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, awayMode))
                                    if (selectedMonitoring.isNotBlank()) add(ActionSpec.HaServiceCall("input_boolean", "turn_off", selectedMonitoring))
                                    add(ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "away")))
                                },
                            )
                        }
                        SmartAutomationPresetsExtra.PRESET_DOORBELL_DISTINCT_CHIME -> rule.copy(
                            enabled = true,
                            triggers = if (doorbellEntity.isNotBlank()) {
                                listOf(TriggerSpec.HaEntityStateTrigger(doorbellEntity, "on"))
                            } else listOf(TriggerSpec.NotificationMatch(titleOrTextContains = "doorbell")),
                            conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = true)),
                            actions = listOf(
                                ActionSpec.PlayCustomSound(soundPreset, customUri, bypassSilent, soundVolume.toInt(), 2),
                                ActionSpec.LocalOrTvNotice("Doorbell ringing", targetTv = true),
                            ),
                        )
                        SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP -> {
                            val evKind = if (alarmOnRinging) AlarmEventKind.RINGING else AlarmEventKind.DISMISSED
                            rule.copy(
                                enabled = true,
                                triggers = listOf(TriggerSpec.AlarmClockEvent(evKind, "com.google.android.deskclock*")),
                                actions = buildList {
                                    if (disableAirplane) add(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off"))
                                    add(ActionSpec.WaitForNetwork(waitSec.toInt(), requireWifi = false))
                                    if (selectedCovers.isNotBlank()) add(ActionSpec.HaServiceCall("cover", "set_cover_position", selectedCovers, mapOf("position" to coverPos.toInt().toString())))
                                    if (selectedLights.isNotBlank()) add(ActionSpec.HaServiceCall("light", "turn_on", selectedLights, mapOf("brightness_pct" to lightPct.toInt().toString())))
                                    if (selectedScene.isNotBlank()) add(ActionSpec.HaServiceCall(selectedScene.substringBefore("."), "turn_on", selectedScene))
                                    add(ActionSpec.HaEventFire("smarthome_launcher_alarm_wakeup", mapOf("source" to "google_clock", "phase" to evKind.name.lowercase())))
                                },
                            )
                        }
                        else -> rule.copy(enabled = true)
                    }
                    onSave(saved)
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.routine_save))
            }
        }
    }
}

@Composable
private fun EntityPickerBlock(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    options: List<HaEntityOption>,
    search: String,
    onSearchChange: (String) -> Unit,
    multiSelect: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        if (options.isNotEmpty()) {
            val filtered = remember(options, search) {
                if (search.isBlank()) options.take(12)
                else options.filter { it.entityId.contains(search, true) || it.friendlyName.contains(search, true) }.take(12)
            }
            OutlinedTextField(
                value = search,
                onValueChange = onSearchChange,
                label = { Text(stringResource(R.string.auto_wizard_filter_ha)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered, key = { it.entityId }) { opt ->
                    val currentSet = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    val selected = opt.entityId in currentSet
                    FilterChip(
                        selected = selected,
                        onClick = {
                            if (multiSelect) {
                                val next = if (selected) currentSet - opt.entityId else currentSet + opt.entityId
                                onValueChange(next.joinToString(", "))
                            } else {
                                onValueChange(opt.entityId)
                            }
                        },
                        label = { Text(opt.friendlyName.take(22)) },
                    )
                }
            }
        }
    }
}
