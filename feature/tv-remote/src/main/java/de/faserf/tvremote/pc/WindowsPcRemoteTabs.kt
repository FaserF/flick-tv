// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.remotecontrol.RemoteInputEvent
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ScreenAndMouseTab(
    controller: WindowsPcRemoteController,
    state: WindowsPcRemoteState,
    isTv: Boolean,
) {
    val scope = rememberCoroutineScope()
    var keyboardText by remember { mutableStateOf("") }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTwoFingerAtMs by remember { mutableStateOf(0L) }
    val frameBitmap = remember(state.screenshotBytes, state.screenshotUpdatedMs) {
        val bytes = state.screenshotBytes ?: return@remember null
        if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PcRemoteCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Live Screen Preview",
                        color = PcRemotePalette.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = if (isTv) 16.sp else 14.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PcRemoteButton(
                            text = if (state.isLivePolling) "Stop Live" else "Start Live",
                            isTv = isTv,
                            enabled = state.isPaired,
                            containerColor = if (state.isLivePolling) PcRemotePalette.Danger.copy(alpha = 0.25f) else PcRemotePalette.Emerald.copy(alpha = 0.2f),
                            accentBorder = if (state.isLivePolling) PcRemotePalette.Danger else PcRemotePalette.Emerald,
                            onClick = { controller.setLivePolling(!state.isLivePolling) },
                        )
                        PcRemoteButton("Refresh", isTv = isTv, enabled = state.isPaired) {
                            scope.launch { controller.refreshScreenshot() }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(PcRemotePalette.ConsoleBg)
                        .border(1.dp, PcRemotePalette.Border, RoundedCornerShape(10.dp))
                        .onSizeChanged { previewSize = it }
                        .pointerInput(state.isPaired, previewSize) {
                            if (!state.isPaired) return@pointerInput
                            detectTapGestures(
                                onTap = { offset ->
                                    if (previewSize.width > 0 && previewSize.height > 0) {
                                        val xPct = (offset.x / previewSize.width).toDouble().coerceIn(0.0, 1.0)
                                        val yPct = (offset.y / previewSize.height).toDouble().coerceIn(0.0, 1.0)
                                        scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("left", xPct, yPct)) }
                                    }
                                },
                                onLongPress = { offset ->
                                    if (previewSize.width > 0 && previewSize.height > 0) {
                                        val xPct = (offset.x / previewSize.width).toDouble().coerceIn(0.0, 1.0)
                                        val yPct = (offset.y / previewSize.height).toDouble().coerceIn(0.0, 1.0)
                                        scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("right", xPct, yPct)) }
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (frameBitmap != null) {
                        Image(
                            bitmap = frameBitmap,
                            contentDescription = "Windows PC screen preview",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Text(
                            if (state.isPaired) "Tap Refresh or Start Live to capture screen" else "Pair a PC to view screen",
                            color = PcRemotePalette.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        item {
            PcRemoteCard {
                Text(
                    "Touchpad (drag move · tap left · 2-finger/hold right)",
                    color = PcRemotePalette.TextSecondary,
                    fontSize = 12.sp,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isTv) 120.dp else 150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PcRemotePalette.SurfaceAlt)
                        .border(1.dp, PcRemotePalette.Border, RoundedCornerShape(12.dp))
                        .pointerInput(state.isPaired) {
                            if (!state.isPaired) return@pointerInput
                            awaitEachGesture {
                                var maxPointers = 0
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount > maxPointers) maxPointers = pressedCount
                                } while (event.changes.any { it.pressed })
                                if (maxPointers >= 2) {
                                    lastTwoFingerAtMs = System.currentTimeMillis()
                                    scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("right")) }
                                }
                            }
                        }
                        .pointerInput(state.isPaired) {
                            if (!state.isPaired) return@pointerInput
                            detectTapGestures(
                                onTap = {
                                    if (System.currentTimeMillis() - lastTwoFingerAtMs > 300L) {
                                        scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("left")) }
                                    }
                                },
                                onLongPress = { scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("right")) } },
                                onDoubleTap = { scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("left", doubleClick = true)) } },
                            )
                        }
                        .pointerInput(state.isPaired) {
                            if (!state.isPaired) return@pointerInput
                            detectDragGestures { _, dragAmount ->
                                val dx = (dragAmount.x * 1.4f).roundToInt()
                                val dy = (dragAmount.y * 1.4f).roundToInt()
                                if (dx != 0 || dy != 0) {
                                    scope.launch { controller.sendInput(RemoteInputEvent.mouseMove(dx, dy)) }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Trackpad Area", color = PcRemotePalette.TextSecondary.copy(alpha = 0.6f), fontSize = 13.sp)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PcRemoteButton("Left", isTv = isTv, enabled = state.isPaired, modifier = Modifier.weight(1f)) {
                        scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("left")) }
                    }
                    PcRemoteButton("Right", isTv = isTv, enabled = state.isPaired, modifier = Modifier.weight(1f)) {
                        scope.launch { controller.sendInput(RemoteInputEvent.mouseClick("right")) }
                    }
                    PcRemoteButton("Scroll ▲", isTv = isTv, enabled = state.isPaired, modifier = Modifier.weight(1f)) {
                        scope.launch { controller.sendInput(RemoteInputEvent.mouseScroll(240)) }
                    }
                    PcRemoteButton("Scroll ▼", isTv = isTv, enabled = state.isPaired, modifier = Modifier.weight(1f)) {
                        scope.launch { controller.sendInput(RemoteInputEvent.mouseScroll(-240)) }
                    }
                }
            }
        }

        item {
            PcRemoteCard {
                Text("Keyboard Input", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = keyboardText,
                        onValueChange = { keyboardText = it },
                        label = { Text("Type text on PC") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    PcRemoteButton("Send", isTv = isTv, enabled = state.isPaired && keyboardText.isNotEmpty()) {
                        val toSend = keyboardText
                        keyboardText = ""
                        scope.launch { controller.sendInput(RemoteInputEvent.typeText(toSend)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PcRemoteButton("Enter", isTv = isTv, enabled = state.isPaired) {
                        scope.launch { controller.sendInput(RemoteInputEvent.keyPress("ENTER")) }
                    }
                    PcRemoteButton("Backspace", isTv = isTv, enabled = state.isPaired) {
                        scope.launch { controller.sendInput(RemoteInputEvent.keyPress("BACKSPACE")) }
                    }
                    PcRemoteButton("Esc", isTv = isTv, enabled = state.isPaired) {
                        scope.launch { controller.sendInput(RemoteInputEvent.keyPress("ESC")) }
                    }
                }
            }
        }

        item {
            PcRemoteCard {
                Text("Windows Quick Shortcuts", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                val shortcuts = listOf(
                    "Win" to RemoteInputEvent.keyPress("WIN"),
                    "Alt+Tab" to RemoteInputEvent.shortcut("ALT", "TAB"),
                    "Ctrl+C" to RemoteInputEvent.shortcut("CTRL", "C"),
                    "Ctrl+V" to RemoteInputEvent.shortcut("CTRL", "V"),
                    "Ctrl+Z" to RemoteInputEvent.shortcut("CTRL", "Z"),
                    "Task Mgr" to RemoteInputEvent.shortcut("CTRL", "SHIFT", "ESC"),
                    "Play/Pause" to RemoteInputEvent.keyPress("MEDIA_PLAY_PAUSE"),
                    "Vol -" to RemoteInputEvent.keyPress("VOLUME_DOWN"),
                    "Vol +" to RemoteInputEvent.keyPress("VOLUME_UP"),
                    "Mute" to RemoteInputEvent.keyPress("VOLUME_MUTE"),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shortcuts) { (label, event) ->
                        PcRemoteButton(label, isTv = isTv, enabled = state.isPaired) {
                            scope.launch { controller.sendInput(event) }
                        }
                    }
                }
            }
        }
    }
}
