// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import de.faserf.designsystem.components.FaserfRoutineHeaderPill
import de.faserf.designsystem.components.FaserfRoutineQuickAction
import de.faserf.designsystem.components.FaserfRoutineQuickActionRow
import de.faserf.designsystem.components.RoutineStepTokens
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.LocalFaserfIsDark

@Composable
internal fun RoutineV10Card(
    rule: AutomationRule,
    locale: AutomationLocale,
    isTv: Boolean,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    val summary = remember(rule, locale) {
        val t = rule.triggers.firstOrNull()?.let { AutomationHumanFormatter.formatTrigger(it, locale) }.orEmpty()
        val a = rule.actions.firstOrNull()?.let { AutomationHumanFormatter.formatAction(it, locale) }.orEmpty()
        when {
            t.isNotBlank() && a.isNotBlank() -> "$t  →  $a"
            a.isNotBlank() -> a
            t.isNotBlank() -> t
            else -> rule.description
        }
    }
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            val quickActions = buildList {
                add(FaserfRoutineQuickAction("test", stringResource(R.string.routine_test), Icons.Rounded.PlayArrow, emphasized = true, onClick = onTest))
                if (rule.isPreset) add(FaserfRoutineQuickAction("cfg", stringResource(R.string.routine_configure), Icons.Rounded.Tune, onClick = onConfigure))
                add(FaserfRoutineQuickAction("edit", stringResource(R.string.routine_edit), Icons.Rounded.Edit, onClick = onEdit))
                if (!rule.isPreset) add(FaserfRoutineQuickAction("del", stringResource(R.string.routine_delete), Icons.Rounded.DeleteOutline, onClick = onDelete))
            }
            FaserfRoutineQuickActionRow(actions = quickActions, isTv = isTv)
        }
    }
}

@Composable
internal fun TemplatesAndAiV10Tab(
    mediaPresets: List<AutomationRule>,
    allPresets: List<AutomationRule>,
    installedIds: Set<String>,
    locale: AutomationLocale,
    isTv: Boolean,
    aiSourceBadge: String,
    onGenerate: (String, () -> Unit) -> Unit,
    onInstall: (AutomationRule) -> Unit,
    onConfigure: (AutomationRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    var prompt by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }

    LazyColumn(modifier = modifier.focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.routine_ai_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (aiSourceBadge.isNotBlank()) {
                            FaserfRoutineHeaderPill(label = aiSourceBadge, active = true, isTv = false)
                        }
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text(stringResource(R.string.routine_ai_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            val clean = prompt.trim()
                            generating = true
                            onGenerate(clean) { generating = false; prompt = "" }
                        },
                        enabled = prompt.isNotBlank() && !generating,
                        shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                        modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusMd)) else Modifier,
                    ) {
                        Text(stringResource(if (generating) R.string.routine_v10_ai_generating else R.string.routine_ai_draft), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.routine_v10_media_section), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        items(mediaPresets, key = { it.id }) { preset ->
            PresetV10Card(preset, preset.id in installedIds, locale, isTv, { onInstall(preset) }, { onConfigure(preset) })
        }
        item {
            Text(stringResource(R.string.routine_v10_all_presets_section), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        items(allPresets, key = { it.id }) { preset ->
            PresetV10Card(preset, preset.id in installedIds, locale, isTv, { onInstall(preset) }, { onConfigure(preset) })
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
internal fun PresetV10Card(
    preset: AutomationRule,
    installed: Boolean,
    locale: AutomationLocale,
    isTv: Boolean,
    onInstall: () -> Unit,
    onConfigure: () -> Unit,
) {
    val actionHint = remember(preset, locale) {
        preset.actions.take(2).joinToString(" · ") { AutomationHumanFormatter.formatAction(it, locale) }
    }
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(preset.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (actionHint.isNotBlank()) {
                Text(actionHint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onInstall,
                    shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusMd)) else Modifier,
                ) {
                    Text(stringResource(if (installed) R.string.routine_v10_installed else R.string.routine_v10_install), maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onConfigure,
                    shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusMd)) else Modifier,
                ) {
                    Text(stringResource(R.string.routine_configure), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
internal fun HistoryV10Row(rec: AutomationRunRecord) {
    val isDark = LocalFaserfIsDark.current
    val tint = if (rec.allSucceeded) RoutineStepTokens.statusAccent(true, isDark) else MaterialTheme.colorScheme.error
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusMd)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                if (rec.allSucceeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("${rec.ruleName} · ${rec.phase}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.routine_steps_fmt, rec.steps.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
