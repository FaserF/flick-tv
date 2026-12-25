// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.ActiveNotificationCandidate
import de.faserf.hamqtt.BuiltInHidePresets
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHideStrategy
import de.faserf.hamqtt.NotificationHiderStore
import de.faserf.hamqtt.NotificationMatchMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationBlockerScreen(
    onBack: () -> Unit,
    onOpenAiHub: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember { NotificationHiderStore.get(context) }
    val rules by store.rules.collectAsState()
    val history by store.history.collectAsState()
    val listenerConnected = LauncherNotificationListenerService.instance != null

    var showPicker by remember { mutableStateOf(false) }
    var activeCandidates by remember { mutableStateOf<List<ActiveNotificationCandidate>>(emptyList()) }
    var editingRule by remember { mutableStateOf<NotificationHideRule?>(null) }
    var showRuleDialog by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    val totalBlocked = remember(rules) { rules.sumOf { it.blockedCount } }

    if (showPicker) {
        ActiveNotificationPickerDialog(
            candidates = activeCandidates,
            onPick = { picked ->
                showPicker = false
                editingRule = NotificationHideRule(
                    id = "",
                    label = picked.title.ifBlank { picked.appLabel },
                    packageName = picked.packageName,
                    titlePattern = picked.title,
                    textPattern = "",
                    channelId = picked.channelId,
                    matchMode = NotificationMatchMode.CONTAINS,
                    strategy = NotificationHideStrategy.AUTO,
                )
                showRuleDialog = true
            },
            onDismiss = { showPicker = false },
        )
    }

    if (showRuleDialog) {
        NotificationHideRuleDialog(
            initial = editingRule,
            onSave = { saved ->
                store.upsertRule(saved)
                val swept = LauncherNotificationListenerService.sweepHiddenNotifications()
                showRuleDialog = false
                editingRule = null
                onMessage(context.getString(R.string.notif_blocker_saved_swept, swept))
            },
            onDismiss = {
                showRuleDialog = false
                editingRule = null
            },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1221))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Icon(Icons.Rounded.NotificationsOff, contentDescription = null, tint = Color(0xFF38BDF8))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.notif_blocker_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = stringResource(R.string.notif_blocker_stats, rules.count { it.enabled }, totalBlocked),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                }
            }
        }

        if (onOpenAiHub != null) {
            item {
                val digestClusters by remember(context) {
                    de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(context).clusters
                }.collectAsState()
                val digestCount = remember(digestClusters) { digestClusters.sumOf { it.itemCount } }
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F2538)),
                    border = BorderStroke(1.dp, Color(0x6638BDF8)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ai_notif_hub_title),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.ai_notif_blocker_link_stats, digestCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8),
                            )
                        }
                        Button(shape = LauncherShapeTokens.Pill, onClick = onOpenAiHub) {
                            Text(stringResource(R.string.ai_notif_open_hub))
                        }
                    }
                }
            }
        }

        if (!listenerConnected) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3B2A14)),
                    border = BorderStroke(1.dp, Color(0x66FBBF24)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color(0xFFFBBF24))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.notif_blocker_access_missing),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.notif_blocker_access_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFE2E8F0),
                            )
                        }
                        Button(
                            shape = LauncherShapeTokens.Pill,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        ) { Text(stringResource(R.string.notif_blocker_grant)) }
                    }
                }
            }
        }

        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    shape = LauncherShapeTokens.Pill,
                    onClick = {
                        activeCandidates = LauncherNotificationListenerService.activeNotificationCandidates()
                        showPicker = true
                    },
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text(stringResource(R.string.notif_blocker_pick_active))
                }
                OutlinedButton(
                    shape = LauncherShapeTokens.Pill,
                    onClick = { editingRule = null; showRuleDialog = true },
                ) {
                    Text(stringResource(R.string.notif_blocker_add_rule))
                }
                OutlinedButton(
                    shape = LauncherShapeTokens.Pill,
                    onClick = {
                        val swept = LauncherNotificationListenerService.sweepHiddenNotifications()
                        onMessage(context.getString(R.string.notif_blocker_swept_count, swept))
                    },
                ) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null)
                    Text(stringResource(R.string.notif_blocker_sweep_now))
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.notif_blocker_presets),
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF94A3B8),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BuiltInHidePresets.all.forEach { preset ->
                    AssistChip(
                        onClick = {
                            store.upsertRule(preset)
                            val swept = LauncherNotificationListenerService.sweepHiddenNotifications()
                            onMessage(context.getString(R.string.notif_blocker_saved_swept, swept))
                        },
                        shape = LauncherShapeTokens.Pill,
                        label = { Text(preset.label, color = Color.White, maxLines = 1) },
                    )
                }
            }
        }

        items(rules, key = { it.id }) { rule ->
            Card(
                shape = LauncherShapeTokens.CardLarge,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(rule.label, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = listOf(rule.packageName, rule.titlePattern, rule.channelId).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${rule.strategy.name} · ${stringResource(R.string.notif_blocker_hidden_badge, rule.blockedCount)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8),
                        )
                    }
                    IconButton(onClick = { editingRule = rule; showRuleDialog = true }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit", tint = Color(0xFF7DD3FC))
                    }
                    IconButton(onClick = { store.removeRule(rule.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFF87171))
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { checked ->
                            store.setRuleEnabled(rule.id, checked)
                            if (checked) LauncherNotificationListenerService.sweepHiddenNotifications()
                        },
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { showHistory = !showHistory }) {
                    Text(stringResource(R.string.notif_blocker_history_toggle, history.size), color = Color(0xFF7DD3FC))
                }
                if (history.isNotEmpty() && showHistory) {
                    TextButton(onClick = { store.clearHistory() }) {
                        Text(stringResource(R.string.notif_blocker_clear_history), color = Color(0xFFF87171))
                    }
                }
            }
        }

        if (showHistory) {
            items(history.take(20)) { ev ->
                Card(
                    shape = LauncherShapeTokens.Group,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF101828)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "${ev.action.uppercase()} · ${ev.packageName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8),
                        )
                        Text(ev.title.ifBlank { ev.ruleLabel }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
