// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.remotecontrol.RemoteInputEvent
import kotlinx.coroutines.launch

@Composable
internal fun SystemAndVitalsTab(
    controller: WindowsPcRemoteController,
    state: WindowsPcRemoteState,
    isTv: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var toastTitle by remember { mutableStateOf("Smart Home Launcher") }
    var toastBody by remember { mutableStateOf("") }
    var clipboardDraft by remember(state.remoteClipboard) { mutableStateOf(state.remoteClipboard) }

    LaunchedEffect(state.isPaired) {
        if (state.isPaired) controller.refreshVitals()
    }

    val vitals = state.vitals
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
                    Text("System Vitals", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    PcRemoteButton("Refresh", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.refreshVitals() } }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VitalTile("Battery", vitals?.batteryPercent?.let { "$it%" } ?: "AC", if (vitals?.acOnline != false) "Plugged" else "Battery", Modifier.weight(1f))
                    VitalTile("RAM", vitals?.let { "${"%.0f".format(it.ramPercent)}%" } ?: "--", vitals?.let { "${it.usedRamMb}/${it.totalRamMb} MB" } ?: "", Modifier.weight(1f))
                    VitalTile("Focus", if (vitals?.focusAssistBusy == true) "Busy" else "Open", if (vitals?.screenOn == false) "Screen off" else "Screen on", Modifier.weight(1f))
                }
                Text("Active Window: ${vitals?.activeWindowTitle?.ifBlank { "None" } ?: "Unavailable"}", color = PcRemotePalette.TextSecondary, fontSize = 12.sp)
                Text("MCP (:8000): ${state.mcpStatusText}", color = PcRemotePalette.Accent, fontSize = 12.sp)
            }
        }

        item {
            PcRemoteCard {
                Text("Audio & Power Controls", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { PcRemoteButton("Mute", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.sendInput(RemoteInputEvent.keyPress("VOLUME_MUTE")) } } }
                    item { PcRemoteButton("Vol -", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.sendInput(RemoteInputEvent.keyPress("VOLUME_DOWN")) } } }
                    item { PcRemoteButton("Vol +", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.sendInput(RemoteInputEvent.keyPress("VOLUME_UP")) } } }
                    item { PcRemoteButton("Display Off", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.systemAction("display_off") } } }
                    item { PcRemoteButton("Lock", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.systemAction("lock") } } }
                    item { PcRemoteButton("Sleep", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.systemAction("sleep") } } }
                    item {
                        PcRemoteButton(
                            "Shutdown",
                            isTv = isTv,
                            enabled = state.isPaired,
                            accentBorder = PcRemotePalette.Danger.copy(alpha = 0.6f),
                            contentColor = PcRemotePalette.Danger,
                        ) { scope.launch { controller.systemAction("shutdown") } }
                    }
                }
            }
        }

        item {
            PcRemoteCard {
                Text("Send Windows Toast", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                OutlinedTextField(value = toastTitle, onValueChange = { toastTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = toastBody, onValueChange = { toastBody = it }, label = { Text("Message") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PcRemoteButton("Send Toast", isTv = isTv, enabled = state.isPaired && toastBody.isNotBlank()) {
                    val body = toastBody
                    toastBody = ""
                    scope.launch { controller.sendNotification(toastTitle, body) }
                }
            }
        }

        item {
            PcRemoteCard {
                Text("Clipboard Sync", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                OutlinedTextField(value = clipboardDraft, onValueChange = { clipboardDraft = it }, label = { Text("Clipboard text") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PcRemoteButton("Pull PC", isTv = isTv, enabled = state.isPaired) {
                        scope.launch {
                            controller.getClipboard().onSuccess { text ->
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("PC Clipboard", text))
                            }
                        }
                    }
                    PcRemoteButton("Push Local", isTv = isTv, enabled = state.isPaired) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val localText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        scope.launch { controller.setClipboard(localText.ifEmpty { clipboardDraft }) }
                    }
                    PcRemoteButton("Send Text", isTv = isTv, enabled = state.isPaired && clipboardDraft.isNotEmpty()) {
                        scope.launch { controller.setClipboard(clipboardDraft) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VitalTile(label: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(PcRemotePalette.SurfaceAlt)
            .border(1.dp, PcRemotePalette.Border, RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        Text(label, color = PcRemotePalette.TextSecondary, fontSize = 11.sp)
        Text(value, color = PcRemotePalette.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (subtitle.isNotBlank()) Text(subtitle, color = PcRemotePalette.TextSecondary, fontSize = 10.sp)
    }
}
