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
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.automation.ActionSpec
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRunRecord
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.HomePresenceMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Dual-Mode Automations Command Center combining Google Home Routines simplicity
 * with full Pro Automation power (live HA entity picker, custom doorbell chime,
 * Google Clock morning wakeup, variables, control flow, XML import/export, and Permission Health).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RoutineStudioScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engine = remember(context) { AutomationRuntimeBridge.ensureInitialized(context) }
    val scope = rememberCoroutineScope()
    val rules by engine.rules.collectAsState()
    val history by engine.history.collectAsState()
    val isAtHome by HomePresenceMonitor.atHomeFlow.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedCategory by remember { mutableStateOf("all") }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var wizardRule by remember { mutableStateOf<AutomationRule?>(null) }
    var statusBanner by remember { mutableStateOf("") }

    val filteredRules = remember(rules, selectedCategory) {
        when (selectedCategory) {
            "household" -> rules.filter { it.domain == AutomationDomain.HOME_ASSISTANT || "household" in it.tags }
            "device" -> rules.filter { it.domain == AutomationDomain.DEVICE || it.domain == AutomationDomain.LAUNCHER }
            "personal" -> rules.filter { "personal" in it.tags || it.domain == AutomationDomain.HERMES }
            else -> rules
        }
    }

    if (editingRule != null) {
        RoutineEditorScreen(
            initialRule = editingRule!!,
            onSave = { updated ->
                engine.upsertRule(updated)
                AutomationRuntimeBridge.syncMonitors()
                editingRule = null
                statusBanner = context.getString(R.string.routine_saved_fmt, updated.name)
            },
            onCancel = { editingRule = null },
            modifier = modifier,
        )
        return
    }

    if (wizardRule != null) {
        ModalBottomSheet(onDismissRequest = { wizardRule = null }) {
            AutomationPresetWizardContent(
                rule = wizardRule!!,
                onSave = { updated ->
                    engine.upsertRule(updated)
                    AutomationRuntimeBridge.syncMonitors()
                    wizardRule = null
                    statusBanner = context.getString(R.string.routine_saved_fmt, updated.name)
                },
                onCancel = { wizardRule = null },
            )
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.routine_studio_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.routine_studio_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(shape = RoundedCornerShape(999.dp), color = if (isAtHome) Color(0x3322C55E) else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(stringResource(if (isAtHome) R.string.routine_status_home else R.string.routine_status_away), style = MaterialTheme.typography.labelSmall)
                }
            }
            IconButton(onClick = {
                editingRule = AutomationRule(
                    id = "custom_${System.currentTimeMillis()}",
                    name = context.getString(R.string.routine_new_default),
                    domain = AutomationDomain.DEVICE,
                    enabled = true,
                    triggers = listOf(TriggerSpec.QuickTileTapped(1)),
                    actions = listOf(ActionSpec.LocalOrTvNotice(context.getString(R.string.routine_started_notice))),
                )
            }) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.routine_new_default))
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.routine_close))
            }
        }

        if (statusBanner.isNotBlank()) {
            Text(statusBanner, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }

        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("${stringResource(R.string.routine_tab_routines)} (${rules.count { it.enabled }}/${rules.size})", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(stringResource(R.string.routine_tab_templates), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(stringResource(R.string.routine_tab_health), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
        }

        when (selectedTab) {
            0 -> Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(selected = selectedCategory == "all", onClick = { selectedCategory = "all" }, label = { Text(stringResource(R.string.routine_cat_all)) }) }
                    item { FilterChip(selected = selectedCategory == "household", onClick = { selectedCategory = "household" }, label = { Text(stringResource(R.string.routine_cat_household)) }) }
                    item { FilterChip(selected = selectedCategory == "device", onClick = { selectedCategory = "device" }, label = { Text(stringResource(R.string.routine_cat_device)) }) }
                    item { FilterChip(selected = selectedCategory == "personal", onClick = { selectedCategory = "personal" }, label = { Text(stringResource(R.string.routine_cat_personal)) }) }
                }
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(filteredRules, key = { it.id }) { rule ->
                        RoutineCard(
                            rule = rule,
                            onToggle = { enabled ->
                                engine?.setRuleEnabled(rule.id, enabled)
                                AutomationRuntimeBridge.syncMonitors()
                            },
                            onConfigure = { wizardRule = rule },
                            onEdit = { editingRule = rule },
                            onTest = {
                                scope.launch {
                                    val res = engine?.testRun(rule.id)
                                    statusBanner = context.getString(
                                        if (res?.allSucceeded == true) R.string.routine_test_ok_fmt else R.string.routine_test_done_fmt,
                                        rule.name,
                                    )
                                }
                            },
                            onDelete = {
                                engine?.deleteRule(rule.id)
                                AutomationRuntimeBridge.syncMonitors()
                            },
                        )
                    }
                }
            }
            1 -> TemplatesAndAiTab(
                onConfigurePreset = { preset -> wizardRule = preset },
                onCreateRule = { rule -> editingRule = rule },
                modifier = Modifier.weight(1f),
            )
            2 -> Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (history.isNotEmpty()) {
                    Text(stringResource(R.string.routine_recent_runs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    LazyColumn(modifier = Modifier.weight(0.45f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(history.asReversed(), key = { it.id }) { rec -> HistoryRow(rec) }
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
    onConfigure: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.routine_meta_fmt, rule.triggers.size, rule.actions.size, rule.domain.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    TextButton(onClick = onTest) {
                        Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.routine_test))
                    }
                }
                if (rule.isPreset) {
                    item {
                        TextButton(onClick = onConfigure) {
                            Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.routine_configure))
                        }
                    }
                }
                item {
                    TextButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.routine_edit))
                    }
                }
                if (!rule.isPreset) {
                    item {
                        TextButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.routine_delete))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplatesAndAiTab(
    onConfigurePreset: (AutomationRule) -> Unit,
    onCreateRule: (AutomationRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    var prompt by remember { mutableStateOf("") }
    val presets = remember { SmartAutomationPresets.all() }

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.routine_ai_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text(stringResource(R.string.routine_ai_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        onClick = { onCreateRule(generateRuleFromPrompt(prompt)); prompt = "" },
                        enabled = prompt.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text(stringResource(R.string.routine_ai_draft)) }
                }
            }
        }
        items(presets, key = { it.id }) { preset ->
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onConfigurePreset(preset) }) {
                        Text(stringResource(R.string.routine_apply_template))
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(rec: AutomationRunRecord) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (rec.allSucceeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                null,
                tint = if (rec.allSucceeded) Color(0xFF22C55E) else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("${rec.ruleName} (${rec.phase})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.routine_steps_fmt, rec.steps.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun generateRuleFromPrompt(raw: String): AutomationRule {
    val p = raw.trim()
    val timeMatch = Regex("(\\d{1,2}:\\d{2})").find(p)
    val triggers = when {
        p.contains("alarm", true) || p.contains("wecker", true) -> listOf(TriggerSpec.AlarmClockEvent(AlarmEventKind.RINGING))
        timeMatch != null -> listOf(TriggerSpec.TimeScheduleCron(timeMatch.groupValues[1]))
        p.contains("shake", true) || p.contains("schüttel", true) -> listOf(TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f))
        else -> listOf(TriggerSpec.QuickTileTapped(1))
    }
    val actions = buildList {
        if (p.contains("dnd", true) || p.contains("nicht stören", true)) add(ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND))
        if (p.contains("airplane", true) || p.contains("flugmodus", true)) add(ActionSpec.DeviceControlAction(de.faserf.automation.DeviceControlKind.AIRPLANE_MODE, "off"))
        if (p.contains("silent", true) || p.contains("lautlos", true)) add(ActionSpec.DeviceControlAction(de.faserf.automation.DeviceControlKind.RING_MODE, "silent"))
        if (p.contains("doorbell", true) || p.contains("klingel", true)) add(ActionSpec.PlayCustomSound("doorbell_chime", bypassSilent = true))
        if (p.contains("torch", true) || p.contains("taschenlampe", true)) add(ActionSpec.TorchToggle(!p.contains("aus", true) && !p.contains("off", true)))
        if (p.contains("dns", true)) add(ActionSpec.SetPrivateDns("opportunistic"))
        if (isEmpty()) add(ActionSpec.LocalOrTvNotice(p))
    }
    return AutomationRule(
        id = "ai_${System.currentTimeMillis()}",
        name = p.take(36),
        description = p,
        domain = AutomationDomain.DEVICE,
        enabled = true,
        triggers = triggers,
        actions = actions,
    )
}
