// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.LocalFaserfPalette
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun DesktopTemplatesAndAiTab(
    service: DesktopRoutineService,
    onAddRule: (DesktopRoutineRule, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val presets = remember { DesktopRoutinePresets.all() }

    FaserfScrollableLazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = palette.accent)
                        Text("Hermes AI Routine Generator", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = palette.text)
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("e.g. Start cinema evening with Ambilight, cinema EQ, and dim living room lights") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = prompt.isNotBlank() && !busy,
                            onClick = {
                                val q = prompt
                                prompt = ""
                                busy = true
                                scope.launch {
                                    val (rule, src) = service.generateFromPrompt(q)
                                    busy = false
                                    onAddRule(rule, src)
                                }
                            },
                        ) { Text(if (busy) "Generating…" else "Generate & Add") }
                    }
                }
            }
        }
        items(presets, key = { it.id }) { preset ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = palette.text)
                        Text(DesktopRoutineFormatter.formatRuleSummary(preset), style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                    }
                    OutlinedButton(onClick = { onAddRule(preset.copy(enabled = true), "template") }) { Text("Use Template") }
                }
            }
        }
    }
}

@Composable
internal fun DesktopHealthAndLogsTab(
    syncState: DesktopRoutineSyncState,
    ruleCount: Int,
    logs: List<DesktopRoutineRunLog>,
    onPull: () -> Unit,
    onPush: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Fleet Sync Health", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = palette.text)
                    Text("${syncState.statusText} · $ruleCount rules loaded", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                OutlinedButton(onClick = onPull) { Text("Pull") }
                Button(onClick = onPush) { Text("Push Sync") }
            }
        }
        Text("Execution Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = palette.text)
        if (logs.isEmpty()) {
            Text("No test runs yet. Click Test Run on any routine to verify against the hub API.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        } else {
            FaserfScrollableLazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(logs, key = { it.id }) { log ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (log.succeeded) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = if (log.succeeded) palette.success else palette.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${log.ruleName} (${log.status})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = palette.text)
                                Text(log.detail, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StepFlowPill(step: DesktopRoutineStep) {
    val palette = LocalFaserfPalette.current
    val tint = when (step.role) {
        "WHEN" -> palette.accent
        "IF" -> MaterialTheme.colorScheme.tertiary
        "EXIT" -> palette.textMuted
        else -> palette.success
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(step.role, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tint, maxLines = 1, softWrap = false)
        Text(step.summary, style = MaterialTheme.typography.labelSmall, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun StatusPill(label: String, active: Boolean) {
    val palette = LocalFaserfPalette.current
    val fg = if (active) palette.success else palette.textMuted
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(fg.copy(alpha = 0.14f))
            .border(1.dp, fg.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(label, color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun NewDesktopRoutineDialog(
    onCreate: (DesktopRoutineRule) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf("cinema") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Routine", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Routine Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("cinema", "music", "bias", "off").forEach { p ->
                        FilterChip(selected = preset == p, onClick = { preset = p }, label = { Text("Ambilight: $p") })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    onCreate(
                        DesktopRoutineRule(
                            id = "custom_${System.currentTimeMillis()}",
                            name = name.trim(),
                            domain = "LAUNCHER",
                            enabled = true,
                            tags = listOf("media", "ambilight"),
                            triggers = listOf(JSONObject().put("t", "media_life").put("k", "STARTED").put("src", "video")),
                            actions = listOf(JSONObject().put("t", "ambilight_preset").put("preset", preset)),
                        ),
                    )
                },
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
