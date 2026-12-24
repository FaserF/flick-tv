// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import org.json.JSONObject

/**
 * Interactive Phone/TV Live Screen Stream viewer with pointer-to-tap forwarding,
 * remote typing, hardware keys, High-FPS MediaProjection request, and SensitiveAppShield badge.
 */
@Composable
fun PhoneScreenStreamTab(
    state: PhoneLinkState,
    client: DesktopPhoneLinkClient,
    onHandoff: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    var textToSend by remember { mutableStateOf("") }

    val frameBmp = remember(state.latestFrameBytes) {
        val bytes = state.latestFrameBytes ?: return@remember null
        runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!state.streaming) {
                Button(onClick = { client.startScreenStream() }) { Text(tr("desk_pl_start_screen_stream")) }
            } else {
                OutlinedButton(onClick = { client.stopScreenStream() }) { Text(tr("desk_pl_stop_stream")) }
            }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("request_media_projection") } }) {
                Text(tr("desk_pl_request_high_fps"))
            }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("ui_press_back") } }) { Text(tr("desk_pl_back")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("ui_press_home") } }) { Text(tr("desk_pl_home")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("ui_press_recents") } }) { Text(tr("desk_pl_recents")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("ui_open_notifications") } }) { Text(tr("desk_pl_shade")) }
            de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
        }

        if (state.telegramApprovalRequired) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Telegram approval required (session: ${state.pendingSessionId}). Approve in Telegram to unlock control.",
                    modifier = Modifier.padding(12.dp),
                    color = DesktopColors.Accent,
                )
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .onSizeChanged { boxSize = it }
                    .pointerInput(state.selectedDeviceId) {
                        detectTapGestures { offset ->
                            val xPct = (offset.x / boxSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val yPct = (offset.y / boxSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            scope.launch {
                                client.sendRpc("ui_tap_pct", JSONObject().put("x_pct", xPct).put("y_pct", yPct))
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (frameBmp != null) {
                    Image(
                        bitmap = frameBmp,
                        contentDescription = "Remote Screen",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                    )
                } else {
                    Text(
                        if (state.streaming) "Waiting for live frame from device…" else "Press Start Screen Stream to view and control your phone/TV.",
                        color = DesktopColors.TextMuted,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = textToSend,
                onValueChange = { textToSend = it },
                placeholder = { Text(tr("desk_pl_type_text_onto_remote_device")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = textToSend.isNotBlank(),
                onClick = {
                    val txt = textToSend
                    textToSend = ""
                    scope.launch { client.sendRpc("ui_text", JSONObject().put("text", txt)) }
                },
            ) { Text(tr("desk_pl_send_text")) }
        }
    }
}
