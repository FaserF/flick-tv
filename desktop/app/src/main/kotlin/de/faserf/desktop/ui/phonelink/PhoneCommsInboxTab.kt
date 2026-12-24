// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.CommsChannel
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.ProviderPill
import kotlinx.coroutines.launch

/** Unified Comms Inbox: All, SMS (read/send), WhatsApp/Telegram/Signal relay, Call Log & Dialer. */
@Composable
fun PhoneCommsInboxTab(state: PhoneLinkState, client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var channel by remember { mutableStateOf(CommsChannel.ALL) }
    var smsTo by remember { mutableStateOf("") }
    var smsBody by remember { mutableStateOf("") }
    var dialNumber by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf("") }
    var replyBody by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (ch in CommsChannel.entries) {
                ProviderPill(label = ch.label, selected = channel == ch, onClick = { channel = ch })
            }
        }

        if (channel == CommsChannel.CALLS) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = dialNumber,
                        onValueChange = { dialNumber = it },
                        placeholder = { Text(tr("desk_pl_phone_number_to_dial")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = dialNumber.isNotBlank(),
                        onClick = { scope.launch { client.dialNumber(dialNumber.trim()) } },
                    ) { Text(tr("desk_pl_call")) }
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.calls) { call ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(call.name.ifBlank { call.number }, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("${call.type} · ${call.durationSec}s", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick = { scope.launch { client.dialNumber(call.number) } }) { Text(tr("desk_pl_redial")) }
                        }
                    }
                }
            }
            return@Column
        }

        // Compose new SMS bar
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = smsTo,
                    onValueChange = { smsTo = it },
                    placeholder = { Text(tr("desk_pl_number_contact")) },
                    singleLine = true,
                    modifier = Modifier.weight(0.32f),
                )
                OutlinedTextField(
                    value = smsBody,
                    onValueChange = { smsBody = it },
                    placeholder = { Text(tr("desk_pl_send_sms_message")) },
                    singleLine = true,
                    modifier = Modifier.weight(0.68f),
                )
                Button(
                    enabled = smsTo.isNotBlank() && smsBody.isNotBlank(),
                    onClick = {
                        val to = smsTo.trim()
                        val body = smsBody.trim()
                        smsBody = ""
                        scope.launch { client.sendSms(to, body) }
                    },
                ) { Text(tr("desk_pl_send_sms")) }
            }
        }

        val visibleThreads = remember(state.threads, channel) {
            if (channel == CommsChannel.ALL) state.threads
            else state.threads.filter { it.channel == channel }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(visibleThreads, key = { it.threadId }) { th ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${th.title} · ${th.channel.label}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(th.preview, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            if (th.hasInlineReply) {
                                OutlinedButton(onClick = { replyTarget = th.threadId }) { Text(tr("desk_pl_reply")) }
                            }
                        }
                        if (replyTarget == th.threadId) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = replyBody,
                                    onValueChange = { replyBody = it },
                                    placeholder = { Text("Reply to ${th.title}…") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    enabled = replyBody.isNotBlank(),
                                    onClick = {
                                        val msg = replyBody.trim()
                                        replyBody = ""
                                        replyTarget = ""
                                        scope.launch {
                                            if (th.channel == CommsChannel.SMS) client.sendSms(th.sender, msg)
                                            else client.replyNotification(th.threadId, msg)
                                        }
                                    },
                                ) { Text(tr("desk_pl_send")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
