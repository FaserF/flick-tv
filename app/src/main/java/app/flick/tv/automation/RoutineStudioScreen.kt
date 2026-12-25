// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRunRecord
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.AutomationRuntimeBridge
import kotlinx.coroutines.launch

/**
 * Dual-Mode Routine Studio combining Google-Routines simplicity with full Automation Pro power
 * (variables, control flow, AutoInput, XML import/export, and Permission Health Center).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RoutineStudioScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val engine = AutomationRuntimeBridge.engine
    val scope = rememberCoroutineScope()
    val rules by (engine?.rules ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val history by (engine?.history ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var statusBanner by remember { mutableStateOf("") }

    if (editingRule != null) {
        RoutineEditorScreen(
            initialRule = editingRule!!,
            onSave = { updated ->
                engine?.upsertRule(updated)
                AutomationRuntimeBridge.syncMonitors()
                editingRule = null
                statusBanner = "Gespeichert: ${updated.name}"
            },
            onCancel = { editingRule = null },
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.routine_studio_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.routine_studio_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = {
                editingRule = AutomationRule(
                    id = "custom_${System.currentTimeMillis()}",
                    name = "Neue Routine",
                    domain = AutomationDomain.DEVICE,
                    enabled = true,
                    triggers = listOf(TriggerSpec.QuickTileTapped(1)),
                    actions = listOf(ActionSpec.LocalOrTvNotice("Routine gestartet")),
                )
            }) {
                Icon(Icons.Rounded.Add, contentDescription = "Neue Routine")
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Schließen")
            }
        }

        if (statusBanner.isNotBlank()) {
            Text(statusBanner, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }

        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("${androidx.compose.ui.res.stringResource(app.flick.tv.R.string.routine_tab_routines)} (${rules.size})") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.routine_tab_templates)) })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.routine_tab_health)) })
        }

        when (selectedTab) {
            0 -> LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(rules, key = { it.id }) { rule ->
                    RoutineCard(
                        rule = rule,
                        onToggle = { enabled ->
                            engine?.setRuleEnabled(rule.id, enabled)
                            AutomationRuntimeBridge.syncMonitors()
                        },
                        onEdit = { editingRule = rule },
                        onTest = {
                            scope.launch {
                                val res = engine?.testRun(rule.id)
                                statusBanner = if (res?.allSucceeded == true) "Test OK: ${rule.name}" else "Test beendet: ${rule.name}"
                            }
                        },
                        onDelete = {
                            engine?.deleteRule(rule.id)
                            AutomationRuntimeBridge.syncMonitors()
                        },
                    )
                }
            }
            1 -> TemplatesAndAiTab(
                onCreateRule = { rule ->
                    editingRule = rule
                },
                modifier = Modifier.weight(1f),
            )
            2 -> Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (history.isNotEmpty()) {
                    Text("Letzte Ausführungen", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    LazyColumn(modifier = Modifier.weight(0.45f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(history.asReversed(), key = { it.id }) { rec ->
                            HistoryRow(rec)
                        }
                    }
                }
                PermissionHealthWizardContent(modifier = Modifier.weight(0.55f))
            }
        }
    }
}

@Composable
private fun RoutineCard(
    rule: AutomationRule,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${rule.triggers.size} Auslöser · ${rule.actions.size} Aktionen · ${rule.domain.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onTest) {
                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Text("Testen")
                }
                TextButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp))
                    Text("Bearbeiten")
                }
                if (!rule.isPreset) {
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(16.dp))
                        Text("Löschen")
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplatesAndAiTab(
    onCreateRule: (AutomationRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    var prompt by remember { mutableStateOf("") }
    val presets = remember { SmartAutomationPresets.all() }

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                        Text("KI-Routinen-Generator", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("z. B. Um 22:30 DND an und Taschenlampe aus") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            val generated = generateRuleFromPrompt(prompt)
                            onCreateRule(generated)
                            prompt = ""
                        },
                        enabled = prompt.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("Routine entwerfen")
                    }
                }
            }
        }
        items(presets, key = { it.id }) { preset ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onCreateRule(preset.copy(id = "tpl_${preset.id}_${System.currentTimeMillis() % 1000}", isPreset = false, enabled = true)) }) {
                        Text("Übernehmen")
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(rec: AutomationRunRecord) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                if (rec.allSucceeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                null,
                tint = if (rec.allSucceeded) Color(0xFF22C55E) else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("${rec.ruleName} (${rec.phase})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text("${rec.steps.size} Schritte", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun generateRuleFromPrompt(raw: String): AutomationRule {
    val p = raw.trim()
    val timeMatch = Regex("(\\d{1,2}:\\d{2})").find(p)
    val triggers = if (timeMatch != null) {
        listOf(TriggerSpec.TimeScheduleCron(timeMatch.groupValues[1]))
    } else if (p.contains("shake", true) || p.contains("schüttel", true)) {
        listOf(TriggerSpec.SensorGesture(de.faserf.automation.SensorGestureKind.SHAKE, 12f))
    } else {
        listOf(TriggerSpec.QuickTileTapped(1))
    }
    val actions = buildList {
        if (p.contains("dnd", true) || p.contains("nicht stören", true)) {
            add(ActionSpec.AudioVolumeDnd(de.faserf.automation.AudioControlKind.ENABLE_DND))
        }
        if (p.contains("taschenlampe", true) || p.contains("torch", true)) {
            add(ActionSpec.TorchToggle(!p.contains("aus", true) && !p.contains("off", true)))
        }
        if (p.contains("dns", true)) {
            add(ActionSpec.SetPrivateDns("opportunistic"))
        }
        if (isEmpty()) add(ActionSpec.LocalOrTvNotice(p))
    }
    return AutomationRule(
        id = "ai_${System.currentTimeMillis()}",
        name = p.take(36),
        description = "Entworfen aus: $p",
        domain = AutomationDomain.DEVICE,
        enabled = true,
        triggers = triggers,
        actions = actions,
    )
}
