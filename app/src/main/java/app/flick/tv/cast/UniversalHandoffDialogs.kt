// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun AirPlayMatterPairingDialog(
    prompt: HandoffPairingPrompt,
    onSubmitPin: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember(prompt.targetId) { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xF5111827),
        border = BorderStroke(1.dp, Color(0x4438BDF8)),
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Pair ${prompt.targetName} (${prompt.protocol.badgeLabel})",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (prompt.message.isNotBlank()) prompt.message else "Enter the pairing PIN or Matter code displayed on the target device.",
                color = Color(0xB8CBD5E1),
                fontSize = 12.5.sp,
            )
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.take(12) },
                label = { Text(stringResource(R.string.handoff_pin_code)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.handoff_cancel)) }
                Button(
                    onClick = { onSubmitPin(pin.trim()) },
                    enabled = pin.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.handoff_pair)) }
            }
        }
    }
}

@Composable
internal fun WanApprovalDialog(
    approval: PendingWanApproval,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xF51E1B2E),
        border = BorderStroke(1.dp, Color(0x66FBBF24)),
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = FaserfDarkColors.Warn)
                Text(stringResource(R.string.handoff_remote_approval), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = "${approval.sourceDeviceName} wants to send \"${approval.title}\" (${approval.kind}) from ${approval.trustZone}.",
                color = Color(0xE0E2E8F0),
                fontSize = 13.sp,
            )
            if (approval.remoteAddress.isNotBlank()) {
                Text("Source: ${approval.remoteAddress}", color = Color(0x99CBD5E1), fontSize = 11.5.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.handoff_reject)) }
                Button(onClick = onApprove, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.handoff_approve)) }
            }
        }
    }
}

@Composable
internal fun NfcTagWriterDialog(
    target: NfcWriterTarget,
    onDismiss: () -> Unit,
) {
    var room by remember(target) { mutableStateOf(target.roomName) }
    var mode by remember(target) { mutableStateOf(target.mode) }
    val uriPreview = remember(target.targetId, room, mode) {
        NfcHandoffManager.buildUri(target.targetId, room, mode)
    }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xF5111827),
        border = BorderStroke(1.dp, Color(0x4438BDF8)),
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Nfc, contentDescription = null, tint = M3ExpressiveTokens.AccentPrimary)
                    Text(stringResource(R.string.handoff_write_nfc), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White) }
            }
            OutlinedTextField(
                value = room,
                onValueChange = { room = it },
                label = { Text(stringResource(R.string.handoff_room_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("toggle", "push", "pull").forEach { m ->
                    val selected = mode == m
                    Surface(
                        onClick = { mode = m },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color(0x1FFFFFFF),
                    ) {
                        Text(
                            text = m.uppercase(),
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Text(
                text = "Tap a writable NDEF NFC sticker to encode:\n$uriPreview",
                color = Color(0xB8CBD5E1),
                fontSize = 11.5.sp,
            )
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.handoff_done)) }
        }
    }
}

@Composable
internal fun ClipboardHistoryDrawer(
    entries: List<ClipboardEntry>,
    syncEnabled: Boolean,
    onToggleSync: (Boolean) -> Unit,
    onCopy: (ClipboardEntry) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xF5111827),
        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.handoff_clipboard_title), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = syncEnabled, onCheckedChange = onToggleSync)
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White) }
            }
            if (entries.isEmpty()) {
                Text(stringResource(R.string.handoff_clipboard_empty), color = Color(0x99CBD5E1), fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(entries, key = { it.entryId }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0x14FFFFFF), RoundedCornerShape(14.dp))
                                .clickable { onCopy(entry) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.fileName ?: entry.text, color = Color.White, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(entry.kind.uppercase(), entry.sourceDevice.ifBlank { null }).joinToString(" · "), color = Color(0x99CBD5E1), fontSize = 10.5.sp)
                            }
                            IconButton(onClick = { onCopy(entry) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = FaserfDarkColors.Info, modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { onDelete(entry.entryId) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
