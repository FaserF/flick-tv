// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.notify.NotificationAccessMode
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class UnifiedNotifTab(val label: String) {
    ACTIVE("Active"),
    AI_DRAFTS_DIGEST("AI Drafts & Digest"),
    SNOOZED("Snoozed"),
    DISMISSED_7D("Dismissed 7d"),
}

enum class NotifSourceFilter(val label: String, val source: NotificationSource?) {
    ALL("All", null),
    NATIVE("Native", NotificationSource.NATIVE),
    HA("HA", NotificationSource.HA),
    REDROID("Redroid", NotificationSource.REDROID),
    WINDOWS("Windows", NotificationSource.WINDOWS),
    WELLBEING("Wellbeing", NotificationSource.WELLBEING),
}

object NotificationHubV2Store {
    private const val SEVEN_DAYS_MS = 7L * 24L * 3_600_000L
    private val _envelopes = MutableStateFlow<List<NotificationEnvelope>>(emptyList())
    val envelopes: StateFlow<List<NotificationEnvelope>> = _envelopes.asStateFlow()

    fun upsert(envelope: NotificationEnvelope) {
        _envelopes.update { cur ->
            val filtered = cur.filterNot { it.effectiveId == envelope.effectiveId }
            (listOf(envelope) + filtered).take(200)
        }
    }

    fun dismiss(effectiveId: String, byAi: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        _envelopes.update { cur ->
            cur.map { env ->
                if (env.effectiveId == effectiveId) {
                    env.copy(
                        syncState = if (byAi) SyncState.DISMISSED_AI else SyncState.DISMISSED_USER,
                        dismissedAtMs = nowMs,
                        dismissedExpiresAtMs = nowMs + SEVEN_DAYS_MS,
                    )
                } else {
                    env
                }
            }
        }
    }

    fun restore(effectiveId: String) {
        _envelopes.update { cur ->
            cur.map { env ->
                if (env.effectiveId == effectiveId) {
                    env.copy(syncState = SyncState.ACTIVE, dismissedAtMs = 0L, dismissedExpiresAtMs = 0L)
                } else {
                    env
                }
            }
        }
    }

    fun resolveReflex(effectiveId: String, approved: Boolean) {
        _envelopes.update { cur ->
            cur.map { env ->
                if (env.effectiveId == effectiveId) {
                    env.copy(
                        aiReflexPrompt = null,
                        syncState = if (approved) SyncState.DISMISSED_AI else env.syncState,
                    )
                } else {
                    env
                }
            }
        }
    }

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        _envelopes.update { cur ->
            cur.filterNot { env ->
                env.syncState.isDismissed && env.dismissedExpiresAtMs > 0L && env.dismissedExpiresAtMs <= nowMs
            }
        }
    }
}

@Composable
internal fun UnifiedNotifTabBar(
    selectedTab: UnifiedNotifTab,
    onSelect: (UnifiedNotifTab) -> Unit,
) {
    TabRow(
        selectedTabIndex = selectedTab.ordinal,
        containerColor = Color(0xFF131D31),
        contentColor = Color(0xFF38BDF8),
    ) {
        UnifiedNotifTab.entries.forEach { tab ->
            Tab(
                selected = selectedTab == tab,
                onClick = { onSelect(tab) },
                text = {
                    Text(
                        text = tab.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )
        }
    }
}

@Composable
internal fun NotifSourceFilterRow(
    selected: NotifSourceFilter,
    onSelect: (NotifSourceFilter) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NotifSourceFilter.entries.forEach { f ->
            FilterChip(
                selected = selected == f,
                onClick = { onSelect(f) },
                label = { Text(f.label) },
            )
        }
    }
}

@Composable
internal fun EnvelopeV2Card(
    envelope: NotificationEnvelope,
    showRestore: Boolean = false,
    onRestore: () -> Unit = {},
    onDismiss: () -> Unit = {},
    onApproveReflex: () -> Unit = {},
    onDenyReflex: () -> Unit = {},
    onUseDraft: (String) -> Unit = {},
) {
    val isReadOnly = envelope.sourceCapabilities?.accessMode == NotificationAccessMode.READ_ONLY
    val canReply = !isReadOnly && (envelope.sourceCapabilities?.canInlineReply ?: true)
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = envelope.title.ifBlank { envelope.topic },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${envelope.source.wireName.uppercase()} · ${envelope.topic}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8),
                        )
                        if (isReadOnly) {
                            Surface(
                                shape = LauncherShapeTokens.Pill,
                                color = Color(0xFFF59E0B).copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f)),
                            ) {
                                Text(
                                    text = "READ-ONLY",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFBBF24),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                if (showRestore) {
                    Button(shape = LauncherShapeTokens.Pill, onClick = onRestore) {
                        Text("Restore")
                    }
                } else {
                    TextButton(onClick = onDismiss) {
                        Text(if (isReadOnly) "Archive" else "Dismiss", color = Color(0xFFFCA5A5))
                    }
                }
            }
            if (envelope.message.isNotBlank()) {
                Text(
                    text = envelope.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1),
                )
            }
            envelope.aiDraftReply?.let { draft ->
                Card(
                    shape = LauncherShapeTokens.CardMedium,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2942)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Draft Reply (${(draft.confidence * 100).toInt()}%)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF7DD3FC), fontWeight = FontWeight.SemiBold)
                        Text(draft.text, style = MaterialTheme.typography.bodySmall, color = Color.White)
                        if (canReply) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = { onUseDraft(draft.text) }) {
                                    Text("Send Draft")
                                }
                            }
                        }
                    }
                }
            }
            envelope.aiReflexPrompt?.let { reflex ->
                Card(
                    shape = LauncherShapeTokens.CardMedium,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF23203A)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Allow next time?", style = MaterialTheme.typography.labelSmall, color = Color(0xFFC4B5FD), fontWeight = FontWeight.Bold)
                        Text(reflex.question, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE2E8F0))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(shape = LauncherShapeTokens.Pill, onClick = onApproveReflex) {
                                Text("Allow next time")
                            }
                            OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onDenyReflex) {
                                Text("No")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SnoozedTopicEntryCard(
    topic: String,
    untilLabel: String,
    onClear: () -> Unit,
) {
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(topic, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Snoozed until $untilLabel", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
            }
            OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onClear) {
                Text("Resume")
            }
        }
    }
}

@Composable
internal fun EmptyV2TabCard(message: String) {
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text = message, color = Color(0xFF94A3B8), modifier = Modifier.padding(20.dp))
    }
}
