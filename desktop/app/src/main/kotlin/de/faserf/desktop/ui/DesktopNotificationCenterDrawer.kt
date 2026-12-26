// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.notify.NotificationAccessMode
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.SyncState

enum class DesktopNotifTab(val label: String) {
    ACTIVE("Active"),
    AI_DRAFTS_DIGEST("AI Drafts & Digest"),
    SNOOZED("Snoozed"),
    DISMISSED_7D("Dismissed 7d"),
}

/**
 * 4-tab Compose Desktop Slide-Over Notification Center (`Active`, `AI Drafts & Digest`,
 * `Snoozed`, `Dismissed 7d`) aligned with Phone & Web cross-device sync.
 */
@Composable
fun DesktopNotificationCenterDrawer(
    envelopes: List<NotificationEnvelope>,
    snoozedTopics: List<Pair<String, String>>,
    onClose: () -> Unit,
    onDismiss: (String) -> Unit,
    onRestore: (String) -> Unit,
    onResumeSnooze: (String) -> Unit,
    onApproveReflex: (String) -> Unit,
    onDenyReflex: (String) -> Unit,
    onSendDraft: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableStateOf(DesktopNotifTab.ACTIVE) }
    var sourceFilter by remember { mutableStateOf<NotificationSource?>(null) }

    val filtered = remember(envelopes, selectedTab, sourceFilter) {
        envelopes.filter { env ->
            (sourceFilter == null || env.source == sourceFilter) && when (selectedTab) {
                DesktopNotifTab.ACTIVE -> env.syncState == SyncState.ACTIVE
                DesktopNotifTab.AI_DRAFTS_DIGEST ->
                    env.syncState == SyncState.AI_DIGEST || env.aiDraftReply != null || env.aiReflexPrompt != null
                DesktopNotifTab.SNOOZED -> env.syncState == SyncState.SNOOZED
                DesktopNotifTab.DISMISSED_7D -> env.syncState.isDismissed
            }
        }
    }

    Surface(
        modifier = modifier.width(420.dp).fillMaxHeight(),
        color = DesktopColors.SurfaceElevated,
        tonalElevation = 8.dp,
        shadowElevation = 16.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Notification Center", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary)
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DesktopColors.TextMuted)
                }
            }

            TabRow(selectedTabIndex = selectedTab.ordinal, containerColor = DesktopColors.SurfaceGlass) {
                DesktopNotifTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(selected = sourceFilter == null, onClick = { sourceFilter = null }, label = { Text("All") })
                listOf(
                    NotificationSource.NATIVE,
                    NotificationSource.HA,
                    NotificationSource.REDROID,
                    NotificationSource.WINDOWS,
                    NotificationSource.WELLBEING,
                ).forEach { src ->
                    FilterChip(
                        selected = sourceFilter == src,
                        onClick = { sourceFilter = src },
                        label = { Text(src.wireName.replaceFirstChar(Char::titlecase)) },
                    )
                }
            }

            if (selectedTab == DesktopNotifTab.SNOOZED) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (snoozedTopics.isEmpty() && filtered.isEmpty()) {
                        item { Text("No snoozed items.", color = DesktopColors.TextMuted, modifier = Modifier.padding(12.dp)) }
                    }
                    items(snoozedTopics, key = { "snz_${it.first}" }) { (topic, until) ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = DesktopColors.SurfaceGlass),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(topic, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Until $until", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = { onResumeSnooze(topic) }) { Text("Resume") }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (filtered.isEmpty()) {
                        item { Text("Nothing here.", color = DesktopColors.TextMuted, modifier = Modifier.padding(12.dp)) }
                    }
                    items(filtered, key = { it.effectiveId }) { env ->
                        DesktopEnvelopeCard(
                            envelope = env,
                            showRestore = selectedTab == DesktopNotifTab.DISMISSED_7D,
                            onDismiss = { onDismiss(env.effectiveId) },
                            onRestore = { onRestore(env.effectiveId) },
                            onApproveReflex = { onApproveReflex(env.effectiveId) },
                            onDenyReflex = { onDenyReflex(env.effectiveId) },
                            onSendDraft = { draft -> onSendDraft(env.effectiveId, draft) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopEnvelopeCard(
    envelope: NotificationEnvelope,
    showRestore: Boolean,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
    onApproveReflex: () -> Unit,
    onDenyReflex: () -> Unit,
    onSendDraft: (String) -> Unit,
) {
    val isReadOnly = envelope.sourceCapabilities?.accessMode == NotificationAccessMode.READ_ONLY
    val canReply = !isReadOnly && (envelope.sourceCapabilities?.canInlineReply ?: true)
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = DesktopColors.SurfaceGlass),
        border = BorderStroke(1.dp, DesktopColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(envelope.title.ifBlank { envelope.topic }, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${envelope.source.wireName.uppercase()} · ${envelope.topic}", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                        if (isReadOnly) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = DesktopColors.Warning.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, DesktopColors.Warning.copy(alpha = 0.5f)),
                            ) {
                                Text(
                                    text = "READ-ONLY",
                                    color = DesktopColors.Warning,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                if (showRestore) {
                    Button(onClick = onRestore) { Text("Restore") }
                } else {
                    TextButton(onClick = onDismiss) { Text(if (isReadOnly) "Archive" else "Dismiss", color = DesktopColors.Danger) }
                }
            }
            if (envelope.message.isNotBlank()) {
                Text(envelope.message, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            envelope.aiDraftReply?.let { draft ->
                Box(modifier = Modifier.fillMaxWidth().background(DesktopColors.SurfaceHighlight, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Draft Reply (${(draft.confidence * 100).toInt()}%)", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                        Text(draft.text, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                        if (canReply) {
                            OutlinedButton(onClick = { onSendDraft(draft.text) }) { Text("Send Draft") }
                        }
                    }
                }
            }
            envelope.aiReflexPrompt?.let { reflex ->
                Box(modifier = Modifier.fillMaxWidth().background(DesktopColors.SurfaceHighlight, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Allow next time?", color = DesktopColors.Warning, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text(reflex.question, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onApproveReflex) { Text("Allow") }
                            OutlinedButton(onClick = onDenyReflex) { Text("No") }
                        }
                    }
                }
            }
        }
    }
}
