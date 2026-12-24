// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingDeepLinkBuilder
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.messaginghub.core.TargetPlatform
import java.awt.Desktop
import java.net.URI
import java.util.logging.Level
import java.util.logging.Logger

/** Pure JVM URI launcher helper for opening Telegram (`tg://`) and WhatsApp (`whatsapp://` / `wa.me`) links on Desktop. */
object DesktopMessagingLauncher {
    private val logger: Logger = Logger.getLogger("DesktopMessagingLauncher")

    fun buildLinks(thread: ConversationThread, draftText: String? = null): List<String> =
        MessagingDeepLinkBuilder.buildForThread(
            thread = thread,
            draftText = draftText,
            platform = TargetPlatform.WINDOWS_DESKTOP,
        )

    fun openFirstSupported(
        thread: ConversationThread,
        draftText: String? = null,
        uriOpener: (URI) -> Boolean = ::browseUri,
    ): String? {
        for (link in buildLinks(thread, draftText)) {
            val opened = runCatching { uriOpener(URI(link)) }
                .onFailure { err -> logger.log(Level.FINE, "Failed to open messaging link: $link", err) }
                .getOrDefault(false)
            if (opened) return link
        }
        return null
    }

    private fun browseUri(uri: URI): Boolean {
        if (!Desktop.isDesktopSupported()) return false
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.BROWSE)) return false
        desktop.browse(uri)
        return true
    }
}

/**
 * Native Windows Desktop Messaging Hub panel displaying Phone-relayed WhatsApp & Telegram threads,
 * inline reply dispatch, and `tg://` / `wa.me` deep-link launching.
 */
@Composable
fun DesktopMessagingPanel(
    threads: List<ConversationThread>,
    isRelayEnabled: Boolean,
    isKidsBlocked: Boolean = false,
    onSendReply: (threadId: String, text: String) -> Unit,
    onMarkRead: (threadId: String) -> Unit = {},
    onHandoff: (threadId: String?) -> Unit = {},
    onOpenDeepLink: (ConversationThread, String?) -> String? = { thread, draft ->
        DesktopMessagingLauncher.openFirstSupported(thread, draft)
    },
    modifier: Modifier = Modifier,
) {
    val i18n = LocalDesktopI18n.current
    var selectedApp by remember { mutableStateOf<MessengerApp?>(null) }
    var selectedThreadId by remember { mutableStateOf<String?>(null) }
    var replyDraft by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("desk_msg_title"), color = Color(0xFFEEF2F9), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = { onHandoff(selectedThreadId) })
                Text(
                    text = if (isRelayEnabled) tr("desk_msg_relay_active") else tr("desk_msg_relay_disabled"),
                    color = if (isRelayEnabled) Color(0xFF34D399) else Color(0xFF94A3B8),
                    fontSize = 12.sp,
                )
            }
        }
        if (isKidsBlocked) {
            Text(tr("desk_msg_kids_blocked"), color = Color(0xFFFCD34D))
            return@Column
        }
        if (!isRelayEnabled) {
            Text(tr("desk_msg_enable_hint"), color = Color(0xFF94A3B8))
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedApp == null,
                onClick = { selectedApp = null },
                label = { Text(tr("desk_all")) },
            )
            MessengerApp.entries.forEach { app ->
                FilterChip(
                    selected = selectedApp == app,
                    onClick = { selectedApp = if (selectedApp == app) null else app },
                    label = { Text(app.displayName) },
                )
            }
        }
        val visible = remember(threads, selectedApp) {
            if (selectedApp == null) threads else threads.filter { it.app == selectedApp }
        }
        if (visible.isEmpty()) {
            Text(tr("desk_msg_empty"), color = Color(0xFF94A3B8))
            return@Column
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visible, key = { it.threadId }) { thread ->
                val isSelected = selectedThreadId == thread.threadId
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) Color(0xFF132238) else Color(0xFF0E1422),
                    border = BorderStroke(1.dp, if (isSelected) Color(0xFF38BDF8) else Color(0x336D8DFF)),
                    modifier = Modifier.fillMaxWidth().clickable { selectedThreadId = thread.threadId },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${thread.title} · ${thread.app.displayName}", color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold)
                            Text(
                                text = if (thread.redacted) {
                                    MessagingPrivacyPolicy.REDACTED_PREVIEW
                                } else {
                                    thread.previewText.ifBlank { thread.sender }
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (thread.hasMarkRead) {
                                OutlinedButton(onClick = { onMarkRead(thread.threadId) }) { Text(tr("desk_msg_read")) }
                            }
                            OutlinedButton(onClick = {
                                val launched = onOpenDeepLink(thread, replyDraft.takeIf { it.isNotBlank() })
                                statusMessage = if (launched != null) i18n.get("desk_msg_opened", launched) else i18n.get("desk_msg_no_handler")
                            }) { Text(tr("desk_msg_open_app")) }
                        }
                    }
                }
            }
        }
        val active = visible.firstOrNull { it.threadId == selectedThreadId } ?: visible.first()
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = replyDraft,
                onValueChange = { replyDraft = it },
                placeholder = { Text(tr("desk_msg_reply_hint", active.title)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = active.hasInlineReply && replyDraft.isNotBlank(),
                onClick = {
                    val text = replyDraft.trim()
                    onSendReply(active.threadId, text)
                    replyDraft = ""
                    statusMessage = i18n.get("desk_msg_reply_sent", active.title)
                },
            ) { Text(tr("desk_send")) }
        }
        if (statusMessage.isNotBlank()) {
            Text(statusMessage, color = Color(0xFF56B6C2), fontSize = 12.sp)
        }
    }
}
