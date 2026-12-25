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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutoInputKind
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationXmlCodec
import de.faserf.automation.CompareOperator
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.ShellPrivilegeLevel
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.AutomationRuntimeBridge

/**
 * Dual-Mode Routine Editor:
 * - Standard mode: clean Google-Routines style When/Then cards.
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
    var name by remember { mutableStateOf(initialRule.name) }
    var proMode by remember { mutableStateOf(false) }
    var triggers by remember { mutableStateOf(initialRule.triggers) }
    var actions by remember { mutableStateOf(initialRule.actions) }
    var xmlText by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    val varSnapshot = remember { AutomationRuntimeBridge.engine?.variables?.snapshot().orEmpty() }

    Column(modifier = modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück")
            }
            Text("Routine bearbeiten", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("Pro / Automation", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 6.dp))
            Switch(checked = proMode, onCheckedChange = { proMode = it })
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        if (feedback.isNotBlank()) {
            Text(feedback, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("WENN (Auslöser)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.TimeScheduleCron("07:30") }, label = { Text("+ Zeit 07:30") })
                    }
                    item {
                        FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f) }, label = { Text("+ Schütteln") })
                    }
                    item {
                        FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.QuickTileTapped(1) }, label = { Text("+ Quick-Tile 1") })
                    }
                    item {
                        FilterChip(selected = false, onClick = { triggers = triggers + TriggerSpec.WifiSsidState("Home*") }, label = { Text("+ WLAN Home*") })
                    }
                }
            }
            items(triggers) { t ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(t.toString().take(90), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }

            item {
                Text("DANN (Aktionen)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = false, onClick = { actions = actions + ActionSpec.LocalOrTvNotice("Hallo %TIME") }, label = { Text("+ Hinweis") })
                    }
                    item {
                        FilterChip(selected = false, onClick = { actions = actions + ActionSpec.TorchToggle(true) }, label = { Text("+ Taschenlampe") })
                    }
                    item {
                        FilterChip(selected = false, onClick = { actions = actions + ActionSpec.TextToSpeechSpeak("Fertig", "de-DE") }, label = { Text("+ Vorlesen (TTS)") })
                    }
                    if (proMode) {
                        item {
                            FilterChip(selected = false, onClick = { actions = actions + ActionSpec.WaitDelay(2_000L) }, label = { Text("+ Wait 2s") })
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    actions = actions + ActionSpec.IfBranch("%BATT", CompareOperator.LESS_THAN, "25", listOf(ActionSpec.LocalOrTvNotice("Akku niedrig")))
                                },
                                label = { Text("+ If %BATT < 25") },
                            )
                        }
                        item {
                            FilterChip(selected = false, onClick = { actions = actions + ActionSpec.UiAutoInput(AutoInputKind.CLICK_TEXT, "OK") }, label = { Text("+ AutoInput Klick") })
                        }
                        item {
                            FilterChip(selected = false, onClick = { actions = actions + ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "120") }, label = { Text("+ Helligkeit") })
                        }
                        item {
                            FilterChip(selected = false, onClick = { actions = actions + ActionSpec.ShellOrShizukuCommand("echo ok", ShellPrivilegeLevel.AUTO, "OUT") }, label = { Text("+ Shell/Shizuku") })
                        }
                    }
                }
            }
            items(actions) { a ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(a.toString().take(100), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }

            if (proMode) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Variablen (%BATT, %WIFI_SSID, %FG_APP, %LAST_HTTP_CODE)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            if (varSnapshot.isEmpty()) {
                                Text("Noch keine Variablen gesetzt.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                varSnapshot.entries.take(8).forEach { (k, v) ->
                                    Text("%$k = $v", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Automation XML Import / Export (.prf.xml)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = xmlText,
                                onValueChange = { xmlText = it },
                                label = { Text("XML Payload") },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 4,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    xmlText = AutomationXmlCodec.exportXml(listOf(initialRule.copy(name = name, triggers = triggers, actions = actions)))
                                    feedback = "XML exportiert (${xmlText.length} Zeichen)"
                                }) {
                                    Text("Export")
                                }
                                OutlinedButton(onClick = {
                                    AutomationXmlCodec.importXml(xmlText).onSuccess { imported ->
                                        val first = imported.firstOrNull()
                                        if (first != null) {
                                            name = first.name
                                            triggers = first.triggers
                                            actions = first.actions
                                            feedback = "XML importiert: ${first.name}"
                                        }
                                    }.onFailure { feedback = "XML-Fehler: ${it.message}" }
                                }) {
                                    Text("Import")
                                }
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
                        triggers = triggers,
                        actions = actions,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
        ) {
            Text("Routine speichern")
        }
    }
}
