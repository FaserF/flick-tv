// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.ActiveNotificationCandidate
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHideStrategy
import de.faserf.hamqtt.NotificationMatchMode

@Composable
fun ActiveNotificationPickerDialog(
    candidates: List<ActiveNotificationCandidate>,
    onPick: (ActiveNotificationCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.Dialog,
        title = { Text(stringResource(R.string.notif_blocker_pick_active)) },
        text = {
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.notif_blocker_no_active),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(candidates, key = { it.key }) { item ->
                        Surface(
                            shape = LauncherShapeTokens.Group,
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(item) },
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.appLabel.ifBlank { item.packageName },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = item.title.ifBlank { item.channelId.ifBlank { item.packageName } },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detail = item.bigText.ifBlank { item.text }
                                if (detail.isNotBlank()) {
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (item.isOngoing) {
                                        Text(
                                            text = "ONGOING",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                    if (item.channelId.isNotBlank()) {
                                        Text(
                                            text = item.channelId,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationHideRuleDialog(
    initial: NotificationHideRule?,
    onSave: (NotificationHideRule) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember(initial) { mutableStateOf(initial?.label.orEmpty()) }
    var pkg by remember(initial) { mutableStateOf(initial?.packageName.orEmpty()) }
    var channel by remember(initial) { mutableStateOf(initial?.channelId.orEmpty()) }
    var titlePattern by remember(initial) { mutableStateOf(initial?.titlePattern.orEmpty()) }
    var textPattern by remember(initial) { mutableStateOf(initial?.textPattern.orEmpty()) }
    var matchMode by remember(initial) { mutableStateOf(initial?.matchMode ?: NotificationMatchMode.CONTAINS) }
    var strategy by remember(initial) { mutableStateOf(initial?.strategy ?: NotificationHideStrategy.AUTO) }

    val hasAnyFilter = pkg.isNotBlank() || channel.isNotBlank() || titlePattern.isNotBlank() || textPattern.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.Dialog,
        title = {
            Text(
                stringResource(
                    if (initial == null || initial.id.isBlank()) R.string.notif_blocker_add_rule
                    else R.string.notif_blocker_edit_rule,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.notif_blocker_field_label)) },
                    singleLine = true,
                    shape = LauncherShapeTokens.Tile,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pkg,
                    onValueChange = { pkg = it },
                    label = { Text(stringResource(R.string.notif_blocker_field_pkg)) },
                    singleLine = true,
                    shape = LauncherShapeTokens.Tile,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = titlePattern,
                    onValueChange = { titlePattern = it },
                    label = { Text(stringResource(R.string.notif_blocker_field_title)) },
                    singleLine = true,
                    shape = LauncherShapeTokens.Tile,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = textPattern,
                    onValueChange = { textPattern = it },
                    label = { Text(stringResource(R.string.notif_blocker_field_text)) },
                    shape = LauncherShapeTokens.Tile,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = channel,
                    onValueChange = { channel = it },
                    label = { Text(stringResource(R.string.notif_blocker_field_channel)) },
                    singleLine = true,
                    shape = LauncherShapeTokens.Tile,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.notif_blocker_match_mode),
                    style = MaterialTheme.typography.labelMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NotificationMatchMode.entries.forEach { mode ->
                        FilterChip(
                            selected = matchMode == mode,
                            onClick = { matchMode = mode },
                            label = { Text(mode.name) },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.notif_blocker_strategy),
                    style = MaterialTheme.typography.labelMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NotificationHideStrategy.entries.forEach { strat ->
                        FilterChip(
                            selected = strategy == strat,
                            onClick = { strategy = strat },
                            label = { Text(strat.name.replace("_", " ")) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = hasAnyFilter,
                shape = LauncherShapeTokens.Pill,
                onClick = {
                    val ruleId = initial?.id?.takeIf { it.isNotBlank() } ?: "rule_${System.currentTimeMillis()}"
                    val cleanLabel = label.trim().ifBlank {
                        titlePattern.trim().ifBlank { pkg.trim().ifBlank { channel.trim() } }
                    }
                    onSave(
                        NotificationHideRule(
                            id = ruleId,
                            label = cleanLabel,
                            packageName = pkg.trim(),
                            titlePattern = titlePattern.trim(),
                            textPattern = textPattern.trim(),
                            channelId = channel.trim(),
                            matchMode = matchMode,
                            ignoreCase = initial?.ignoreCase ?: true,
                            strategy = strategy,
                            enabled = initial?.enabled ?: true,
                            blockedCount = initial?.blockedCount ?: 0,
                            lastBlockedAtMs = initial?.lastBlockedAtMs ?: 0L,
                        ),
                    )
                },
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
