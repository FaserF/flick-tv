// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.IncomingCallAlert
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.windows.WindowsSystemControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.awt.Toolkit

/**
 * Floating high-visibility banner for incoming/active phone calls with ringtone chime,
 * optional PC auto-mute (restored on hangup), Answer/Decline, and Quick SMS reply.
 */
@Composable
fun IncomingCallBanner(
    alert: IncomingCallAlert?,
    client: DesktopPhoneLinkClient,
    autoMuteOnCall: Boolean,
    onDismiss: () -> Unit,
) {
    if (alert == null) return
    val isRinging = alert.state.equals("RINGING", ignoreCase = true)
    val isOffhook = alert.state.equals("OFFHOOK", ignoreCase = true)
    if (!isRinging && !isOffhook) return

    val scope = rememberCoroutineScope()
    var showSmsBox by remember(alert.number) { mutableStateOf(false) }
    var smsText by remember(alert.number) { mutableStateOf("") }

    LaunchedEffect(alert.number, alert.state) {
        if (isRinging) {
            repeat(8) {
                runCatching { Toolkit.getDefaultToolkit().beep() }
                delay(2_500L)
            }
        }
    }

    DisposableEffect(alert.number, autoMuteOnCall) {
        if (autoMuteOnCall) {
            scope.launch { WindowsSystemControl.setMasterMute(true) }
        }
        onDispose {
            if (autoMuteOnCall) {
                scope.launch { WindowsSystemControl.setMasterMute(false) }
            }
        }
    }

    Surface(
        color = if (isRinging) Color(0xFF1E3A8A) else Color(0xFF065F46),
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isRinging) tr("desk_call_incoming") else tr("desk_call_active"),
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = alert.number.ifBlank { tr("desk_call_unknown") },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isRinging) {
                        Button(
                            onClick = { scope.launch { client.sendRpc("call_answer") } },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                        ) { Text(tr("desk_call_answer")) }
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                client.sendRpc("call_decline")
                                onDismiss()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    ) { Text(tr("desk_call_decline")) }
                    OutlinedButton(onClick = { showSmsBox = !showSmsBox }) {
                        Text(tr("desk_call_quick_sms"), color = Color.White)
                    }
                }
            }
            if (showSmsBox) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = smsText,
                        onValueChange = { smsText = it },
                        placeholder = { Text(tr("desk_call_sms_placeholder")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = smsText.isNotBlank(),
                        onClick = {
                            val body = smsText.trim()
                            smsText = ""
                            showSmsBox = false
                            scope.launch {
                                client.sendRpc("sms_send", JSONObject().put("to", alert.number).put("body", body))
                                client.sendRpc("call_decline")
                                onDismiss()
                            }
                        },
                    ) { Text(tr("desk_call_send")) }
                }
            }
            if (autoMuteOnCall) {
                Text(
                    tr("desk_call_muted_hint"),
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
