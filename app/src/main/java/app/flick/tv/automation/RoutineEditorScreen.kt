// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import de.faserf.automation.AutoInputKind
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationXmlCodec
import de.faserf.automation.CompareOperator
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.ShellPrivilegeLevel
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.HomePresenceMonitor

/**
 * Dual-Mode Routine Editor:
 * - Standard mode: Google-Routines style When / Then / Exit cards with 1-tap actions.
 * - Pro / Automation mode: variables browser, control flow (`If/Else`, `Wait`), AutoInput,
 *   shell commands, and `.prf.xml` import/export.
 */
@Composable
fun RoutineEditorScreen(
    initialRule: AutomationRule,
    onSave: (AutomationRule) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initialRule.name) }
    var domain by remember { mutableStateOf(initialRule.domain) }
    var proMode by remember { mutableStateOf(false) }
    var triggers by remember { mutableStateOf(initialRule.triggers) }
    var actions by remember { mutableStateOf(initialRule.actions) }
    var exitActions by remember { mutableStateOf(initialRule.exitActions) }
    var confirmBeforeRun by remember { mutableStateOf(initialRule.confirmBeforeRun) }
    var confirmPrompt by remember { mutableStateOf(initialRule.confirmPrompt) }
    var xmlText by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    val varSnapshot = remember { AutomationRuntimeBridge.engine?.variables?.snapshot().orEmpty() }
    val homeSsid = remember { HomePresenceMonitor.getHomeSsidPattern(context).ifBlank { "HOME_WIFI" } }

    Column(modifier = modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.routine_back))
            }
            Text(stringResource(R.string.routine_edit_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.routine_pro_mode), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 6.dp))
            Switch(checked = proMode, onCheckedChange = { proMode = it })
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.routine_name_label)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AutomationDomain.entries) { d ->
                FilterChip(selected = domain == d, onClick = { domain = d }, label = { Text(d.name.replace("_", " ")) })
            }
        }

        if (feedback.isNotBlank()) {
            Text(feedback, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.routine_confirm_toggle), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Switch(checked = confirmBeforeRun, onCheckedChange = { confirmBeforeRun = it })
        }
        if (confirmBeforeRun) {
            OutlinedTextField(
                value = confirmPrompt,
                onValueChange = { confirmPrompt = it },
                label = { Text(stringResource(R.string.routine_confirm_prompt_label)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(stringResource(R.string.routine_when_section), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.TimeScheduleCron("07:30") }, label = { Text(stringResource(R.string.routine_chip_time)) }) }
                    item { FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.AlarmClockEvent(AlarmEventKind.RINGING) }, label = { Text(stringResource(R.string.routine_chip_alarm)) }) }
                    item { FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.WifiSsidState(homeSsid) }, label = { Text(stringResource(R.string.routine_chip_home_wifi)) }) }
                    item { FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f) }, label = { Text(stringResource(R.string.routine_chip_shake)) }) }
                    item { FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.QuickTileTapped(1) }, label = { Text(stringResource(R.string.routine_chip_tile)) }) }
                }
            }
            itemsIndexed(triggers) { idx, t ->
                RemovableItemRow(t.toString().take(90)) {
                    triggers = triggers.filterIndexed { i, _ -> i != idx }
                }
            }

            item {
                Text(stringResource(R.string.routine_then_section), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.LocalOrTvNotice("OK") }, label = { Text(stringResource(R.string.routine_chip_notice)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.PlayCustomSound("doorbell_chime", bypassSilent = true) }, label = { Text(stringResource(R.string.routine_chip_chime)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "silent") }, label = { Text(stringResource(R.string.routine_chip_silent)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "vibrate") }, label = { Text(stringResource(R.string.routine_chip_vibrate)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off") }, label = { Text(stringResource(R.string.routine_chip_airplane_off)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.WaitForNetwork(20) }, label = { Text(stringResource(R.string.routine_chip_wait_net)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.TorchToggle(true) }, label = { Text(stringResource(R.string.routine_chip_torch)) }) }
                    item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.TextToSpeechSpeak("Ready", "en-US") }, label = { Text(stringResource(R.string.routine_chip_tts)) }) }
                    if (proMode) {
                        item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.WaitDelay(2_000L) }, label = { Text(stringResource(R.string.routine_chip_wait)) }) }
                        item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.IfBranch("%BATT", CompareOperator.LESS_THAN, "25", listOf(ActionSpec.LocalOrTvNotice("Low battery"))) }, label = { Text(stringResource(R.string.routine_chip_if_batt)) }) }
                        item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.UiAutoInput(AutoInputKind.CLICK_TEXT, "OK") }, label = { Text(stringResource(R.string.routine_chip_autoinput)) }) }
                        item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "120") }, label = { Text(stringResource(R.string.routine_chip_brightness)) }) }
                        item { FilterChip(selected = false, onClick = { actions = actions + ActionSpec.ShellOrShizukuCommand("echo ok", ShellPrivilegeLevel.AUTO, "OUT") }, label = { Text(stringResource(R.string.routine_chip_shell)) }) }
                    }
                }
            }
            itemsIndexed(actions) { idx, a ->
                RemovableItemRow(a.toString().take(100)) {
                    actions = actions.filterIndexed { i, _ -> i != idx }
                }
            }

            if (exitActions.isNotEmpty() || proMode) {
                item {
                    Text(stringResource(R.string.routine_exit_section), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = false, onClick = { exitActions = exitActions + ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "vibrate") }, label = { Text(stringResource(R.string.routine_chip_vibrate)) }) }
                        item { FilterChip(selected = false, onClick = { exitActions = exitActions + ActionSpec.TorchToggle(false) }, label = { Text(stringResource(R.string.routine_chip_torch)) }) }
                    }
                }
                itemsIndexed(exitActions) { idx, a ->
                    RemovableItemRow(a.toString().take(100)) {
                        exitActions = exitActions.filterIndexed { i, _ -> i != idx }
                    }
                }
            }

            if (proMode) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.routine_vars_title), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            if (varSnapshot.isEmpty()) {
                                Text(stringResource(R.string.routine_vars_empty), style = MaterialTheme.typography.bodySmall)
                            } else {
                                varSnapshot.entries.take(10).forEach { (k, v) ->
                                    Text("%$k = $v", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.routine_xml_title), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = xmlText,
                                onValueChange = { xmlText = it },
                                label = { Text(stringResource(R.string.routine_xml_payload)) },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 4,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    xmlText = AutomationXmlCodec.exportXml(listOf(initialRule.copy(name = name, domain = domain, triggers = triggers, actions = actions, exitActions = exitActions)))
                                    feedback = "Exported (${xmlText.length} chars)"
                                }) { Text(stringResource(R.string.routine_xml_export)) }
                                OutlinedButton(onClick = {
                                    AutomationXmlCodec.importXml(xmlText).onSuccess { imported ->
                                        val first = imported.firstOrNull()
                                        if (first != null) {
                                            name = first.name
                                            triggers = first.triggers
                                            actions = first.actions
                                            exitActions = first.exitActions
                                            feedback = "Imported: ${first.name}"
                                        }
                                    }.onFailure { feedback = "XML error: ${it.message}" }
                                }) { Text(stringResource(R.string.routine_xml_import)) }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = {
                onSave(
                    initialRule.copy(
                        name = name.ifBlank { initialRule.name },
                        domain = domain,
                        triggers = triggers,
                        actions = actions,
                        exitActions = exitActions,
                        confirmBeforeRun = confirmBeforeRun,
                        confirmPrompt = confirmPrompt,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
        ) {
            Text(stringResource(R.string.routine_save))
        }
    }
}

@Composable
private fun RemovableItemRow(label: String, onRemove: () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onRemove) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.routine_delete))
            }
        }
    }
}
