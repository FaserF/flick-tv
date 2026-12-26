// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowLeft
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RecentActors
import androidx.compose.material.icons.filled.Undo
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.TooltipIconButton
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import org.json.JSONObject
import kotlin.math.hypot

/**
 * Interactive Phone/TV Live Screen Stream viewer with full Windows mouse ergonomics:
 * left-click tap, right-click long-press/back, drag swipe, mouse-wheel scroll,
 * D-Pad & hardware key controls, keyboard typing (Enter submits), High-FPS MediaProjection,
 * and SensitiveAppShield badge.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PhoneScreenStreamTab(
    state: PhoneLinkState,
    client: DesktopPhoneLinkClient,
    onHandoff: () -> Unit = {},
) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    var textToSend by remember { mutableStateOf("") }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    var gestureNote by remember { mutableStateOf("") }

    val frameBmp = remember(state.latestFrameBytes) {
        val bytes = state.latestFrameBytes ?: return@remember null
        runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }

    fun normX(px: Float): Float = (px / boxSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
    fun normY(px: Float): Float = (px / boxSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)

    fun sendText() {
        val txt = textToSend
        if (txt.isBlank()) return
        textToSend = ""
        scope.launch {
            client.sendRpc("ui_text", JSONObject().put("text", txt))
            gestureNote = "Typed ${txt.length} chars"
        }
    }

    FaserfScrollableColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!state.streaming) {
                Button(modifier = Modifier.faserfPointerHand(), onClick = { client.startScreenStream() }) {
                    Text(tr("desk_pl_start_screen_stream"))
                }
            } else {
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { client.stopScreenStream() }) {
                    Text(tr("desk_pl_stop_stream"))
                }
            }
            FaserfTooltipBox(text = "Request high-FPS MediaProjection stream on device") {
                OutlinedButton(
                    modifier = Modifier.faserfPointerHand(),
                    onClick = { scope.launch { client.sendRpc("request_media_projection") } },
                ) { Text(tr("desk_pl_request_high_fps")) }
            }
            TooltipIconButton(Icons.Default.Undo, tr("desk_pl_back"), { scope.launch { client.sendRpc("ui_press_back") } })
            TooltipIconButton(Icons.Default.Home, tr("desk_pl_home"), { scope.launch { client.sendRpc("ui_press_home") } })
            TooltipIconButton(Icons.Default.RecentActors, tr("desk_pl_recents"), { scope.launch { client.sendRpc("ui_press_recents") } })
            TooltipIconButton(Icons.Default.Notifications, tr("desk_pl_shade"), { scope.launch { client.sendRpc("ui_open_notifications") } })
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
                    .height(360.dp)
                    .faserfPointerHand()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(state.selectedDeviceId) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Scroll -> {
                                        val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (deltaY != 0f) {
                                            val startY = if (deltaY > 0f) 0.70f else 0.30f
                                            val endY = if (deltaY > 0f) 0.30f else 0.70f
                                            scope.launch {
                                                client.sendRpc(
                                                    "ui_swipe_pct",
                                                    JSONObject()
                                                        .put("x1_pct", 0.5f)
                                                        .put("y1_pct", startY)
                                                        .put("x2_pct", 0.5f)
                                                        .put("y2_pct", endY)
                                                        .put("duration_ms", 260),
                                                )
                                            }
                                            gestureNote = if (deltaY > 0f) "Scroll down" else "Scroll up"
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    PointerEventType.Press -> {
                                        val change = event.changes.firstOrNull() ?: continue
                                        if (event.button == PointerButton.Secondary) {
                                            val xPct = normX(change.position.x)
                                            val yPct = normY(change.position.y)
                                            scope.launch {
                                                val res = client.sendRpc(
                                                    "ui_long_press_pct",
                                                    JSONObject().put("x_pct", xPct).put("y_pct", yPct),
                                                )
                                                if (!res.optBoolean("ok")) client.sendRpc("ui_press_back")
                                            }
                                            gestureNote = "Right-click (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)"
                                            change.consume()
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                    .pointerInput(state.selectedDeviceId) {
                        detectDragGestures(
                            onDragStart = { start ->
                                dragStart = start
                                dragEnd = start
                            },
                            onDrag = { change, _ ->
                                dragEnd = change.position
                                change.consume()
                            },
                            onDragEnd = {
                                val s = dragStart
                                val e = dragEnd
                                dragStart = null
                                dragEnd = null
                                if (s != null && e != null) {
                                    val dist = hypot((e.x - s.x).toDouble(), (e.y - s.y).toDouble())
                                    if (dist < 12.0) {
                                        val xPct = normX(e.x)
                                        val yPct = normY(e.y)
                                        scope.launch {
                                            client.sendRpc("ui_tap_pct", JSONObject().put("x_pct", xPct).put("y_pct", yPct))
                                        }
                                        gestureNote = "Tap (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)"
                                    } else {
                                        scope.launch {
                                            client.sendRpc(
                                                "ui_swipe_pct",
                                                JSONObject()
                                                    .put("x1_pct", normX(s.x))
                                                    .put("y1_pct", normY(s.y))
                                                    .put("x2_pct", normX(e.x))
                                                    .put("y2_pct", normY(e.y))
                                                    .put("duration_ms", 280),
                                            )
                                        }
                                        gestureNote = "Swipe"
                                    }
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (frameBmp != null) {
                    Image(
                        bitmap = frameBmp,
                        contentDescription = "Remote Screen",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(360.dp),
                    )
                } else {
                    Text(
                        if (state.streaming) "Waiting for live frame from device…" else "Press Start Screen Stream to view and control your phone/TV (Click = Tap, Right-Click = Long-Press/Back, Drag = Swipe, Wheel = Scroll).",
                        color = DesktopColors.TextMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        // Compact D-Pad + Key controls
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            TooltipIconButton(Icons.Default.ArrowLeft, "D-Pad Left", { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "DPAD_LEFT")) } })
            TooltipIconButton(Icons.Default.ArrowUpward, "D-Pad Up", { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "DPAD_UP")) } })
            TooltipIconButton(Icons.Default.ArrowDownward, "D-Pad Down", { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "DPAD_DOWN")) } })
            TooltipIconButton(Icons.Default.ArrowForward, "D-Pad Right", { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "DPAD_RIGHT")) } })
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "DPAD_CENTER")) } }) { Text("OK") }
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("ui_key", JSONObject().put("key", "ENTER")) } }) { Text("Enter") }
            if (gestureNote.isNotBlank()) {
                Text(gestureNote, style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = textToSend,
                onValueChange = { textToSend = it },
                placeholder = { Text(tr("desk_pl_type_text_onto_remote_device")) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                            sendText()
                            true
                        } else {
                            false
                        }
                    },
            )
            Button(
                enabled = textToSend.isNotBlank(),
                modifier = Modifier.faserfPointerHand(),
                onClick = ::sendText,
            ) { Text(tr("desk_pl_send_text")) }
        }
    }
}
