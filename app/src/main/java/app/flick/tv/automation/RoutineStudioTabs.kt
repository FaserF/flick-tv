// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.automation.AutomationHumanFormatter
import de.faserf.automation.AutomationLocale
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRunRecord
import de.faserf.automation.SmartAutomationPresets
import de.faserf.designsystem.components.FaserfRoutineQuickAction
import de.faserf.designsystem.components.FaserfRoutineQuickActionRow
import de.faserf.designsystem.components.RoutineStepTokens
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import kotlinx.coroutines.launch

@Composable
internal fun TemplatesAndHermesAiTab(
    locale: AutomationLocale,
    isTv: Boolean,
    activePreset: de.faserf.common.LauncherPreset = de.faserf.common.LauncherPreset.DEFAULT,
    onGenerate: suspend (String) -> Unit,
    onConfigurePreset: (AutomationRule) -> Unit,
    onCustomizePreset: (AutomationRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val isDe = locale == AutomationLocale.DE
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var presetFilter by remember { mutableStateOf("all") }
    val presetPack = remember(activePreset) { de.faserf.common.LauncherPresetEngine.automationTemplates(activePreset) }
    val allPresets = remember { SmartAutomationPresets.all() }
    val visiblePresets = remember(allPresets, presetFilter) {
        RoutineStudioClient.filterRulesByCategory(allPresets, presetFilter)
    }

    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusLg), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Hermes AI Routine Generator", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text(stringResource(R.string.routine_ai_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("Cinema Evening with Ambilight & EQ", "Morning Alarm Radio", "Sleep Timer Dim & Pause").forEach { ex ->
                            FilterChip(
                                selected = false,
                                onClick = { prompt = ex },
                                label = { Text(ex, maxLines = 1, softWrap = false) },
                                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (busy || prompt.isBlank()) return@Button
                            val q = prompt
                            prompt = ""
                            busy = true
                            scope.launch {
                                onGenerate(q)
                                busy = false
                            }
                        },
                        enabled = prompt.isNotBlank() && !busy,
                        shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                        modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusMd)) else Modifier,
                    ) {
                        Text(if (busy) "Generating…" else stringResource(R.string.routine_ai_draft))
                    }
                }
            }
        }
        item(key = "preset_pack_header") {
            Text(
                text = (if (isDe) "Preset-Paket: ${activePreset.titleDe}" else "Preset Pack: ${activePreset.titleEn}") +
                    " (${presetPack.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        items(presetPack, key = { "pack_${it.id}" }) { tmpl ->
            GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusLg), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (isDe) tmpl.nameDe else tmpl.nameEn, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (tmpl.requiresHa) Text("HA", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        if (tmpl.requiresServer) Text("Server", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    Text(
                        if (isDe) tmpl.descriptionDe else tmpl.descriptionEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tmpl.entityPlaceholders.isNotEmpty()) {
                        Text(
                            tmpl.entityPlaceholders.values.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val existing = allPresets.firstOrNull { it.id == tmpl.id }
                        OutlinedButton(
                            onClick = {
                                if (existing != null) onConfigurePreset(existing)
                                else onCustomizePreset(
                                    AutomationRule(
                                        id = "tmpl_${tmpl.id}",
                                        name = if (isDe) tmpl.nameDe else tmpl.nameEn,
                                        description = if (isDe) tmpl.descriptionDe else tmpl.descriptionEn,
                                        domain = if (tmpl.requiresHa) de.faserf.automation.AutomationDomain.HOME_ASSISTANT else de.faserf.automation.AutomationDomain.DEVICE,
                                        enabled = tmpl.defaultEnabled,
                                    ),
                                )
                            },
                            modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                        ) { Text(if (isDe) "Übernehmen" else "Use Template") }
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("all" to "All (${allPresets.size})", "media" to "Media & Cast", "household" to "Smart Home", "device" to "Device").forEach { (id, label) ->
                    FilterChip(
                        selected = presetFilter == id,
                        onClick = { presetFilter = id },
                        label = { Text(label, maxLines = 1, softWrap = false) },
                        modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                    )
                }
            }
        }
        items(visiblePresets, key = { it.id }) { preset ->
            val summary = remember(preset, locale) { AutomationHumanFormatter.formatRuleSummary(preset, locale) }
            GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusLg), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(preset.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    FaserfRoutineQuickActionRow(
                        actions = listOf(
                            FaserfRoutineQuickAction("use", stringResource(R.string.routine_apply_template), Icons.Rounded.Tune, emphasized = true) { onConfigurePreset(preset) },
                            FaserfRoutineQuickAction("edit", stringResource(R.string.routine_edit), Icons.Rounded.Edit) { onCustomizePreset(preset) },
                        ),
                        isTv = isTv,
                    )
                }
            }
        }
    }
}

@Composable
internal fun HealthAndSyncTab(
    history: List<AutomationRunRecord>,
    syncStatus: FleetSyncStatus,
    isTv: Boolean,
    onPull: () -> Unit,
    onPush: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalFaserfIsDark.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusLg), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Fleet Routine Sync", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        syncStatus.message.ifBlank { "${syncStatus.compactLabel()} · ${syncStatus.ruleCount} rules" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onPull, modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier) { Text("Pull") }
                Button(onClick = onPush, modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier) { Text("Sync") }
            }
        }
        if (history.isNotEmpty()) {
            Text(stringResource(R.string.routine_recent_runs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyColumn(modifier = Modifier.weight(0.4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(history.asReversed(), key = { it.id }) { rec ->
                    GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (rec.allSucceeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (rec.allSucceeded) RoutineStepTokens.statusAccent(true, isDark) else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${rec.ruleName} (${rec.phase})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.routine_steps_fmt, rec.steps.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        PermissionHealthWizardContent(modifier = Modifier.weight(0.6f))
    }
}
