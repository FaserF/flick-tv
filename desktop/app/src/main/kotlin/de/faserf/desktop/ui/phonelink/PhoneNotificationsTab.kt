// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.desktopContextMenuItems
import kotlinx.coroutines.launch

/** Live phone notifications panel with app filter, inline RemoteInput reply, and dismiss. */
@Composable
fun PhoneNotificationsTab(state: PhoneLinkState, client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var filterQuery by remember { mutableStateOf("") }
    val drafts = remember { mutableStateMapOf<String, String>() }

    val filtered = remember(state.notifications, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isEmpty()) state.notifications
        else state.notifications.filter {
            it.app.lowercase().contains(q) || it.title.lowercase().contains(q) || it.text.lowercase().contains(q)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            placeholder = { Text(tr("desk_pl_filter_notifications_by_app_or_text")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (filtered.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_pl_no_active_notifications"), modifier = Modifier.padding(18.dp), color = DesktopColors.TextMuted)
            }
            return@Column
        }
        FaserfScrollableLazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.key }) { n ->
                FaserfContextMenuArea(
                    items = {
                        desktopContextMenuItems(
                            copyLabel = "Copy Notification",
                            copyText = "${n.app}: ${n.title} — ${n.text}",
                            refreshLabel = "Dismiss",
                            onRefresh = { scope.launch { client.dismissNotification(n.key) } },
                        )
                    },
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${n.app} · ${n.title}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(n.text, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.dismissNotification(n.key) } }) {
                                    Text(tr("desk_pl_dismiss"))
                                }
                            }
                            if (n.hasInlineReply) {
                                val draft = drafts[n.key].orEmpty()
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = draft,
                                        onValueChange = { drafts[n.key] = it },
                                        placeholder = { Text(tr("desk_pl_reply_inline")) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        enabled = draft.isNotBlank(),
                                        modifier = Modifier.faserfPointerHand(),
                                        onClick = {
                                            val msg = draft.trim()
                                            drafts.remove(n.key)
                                            scope.launch { client.replyNotification(n.key, msg) }
                                        },
                                    ) { Text(tr("desk_pl_reply")) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
