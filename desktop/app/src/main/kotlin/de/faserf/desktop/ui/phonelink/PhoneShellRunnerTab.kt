// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.ProviderPill
import de.faserf.desktop.ui.TooltipIconButton
import de.faserf.desktop.ui.copyTextToDesktopClipboard
import de.faserf.desktop.ui.desktopContextMenuItems
import kotlinx.coroutines.launch
import org.json.JSONObject

private val ShellPresets = listOf(
    "Model" to "getprop ro.product.model",
    "Screen Size" to "wm size",
    "Battery" to "dumpsys battery",
    "User Apps" to "pm list packages -3",
)

/**
 * Shared Volume, Brightness & Media controls panel for Phone Link and TV Remote.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneMediaControlsTab(
    client: DesktopPhoneLinkClient,
    onSendKey: ((String) -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var volumePct by remember { mutableFloatStateOf(50f) }
    var brightnessPct by remember { mutableFloatStateOf(60f) }
    var feedback by remember { mutableStateOf("") }

    fun sendMedia(action: String, keycode: String) {
        scope.launch {
            val res = client.sendRpc("media_control", JSONObject().put("action", action))
            if (!res.optBoolean("ok")) onSendKey?.invoke(keycode)
            feedback = "Sent $action"
        }
    }

    FaserfScrollableColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Volume & Brightness", fontWeight = FontWeight.SemiBold, color = palette.text)
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TooltipIconButton(Icons.Default.VolumeDown, "Volume Down", { sendMedia("volume_down", "VOLUME_DOWN") })
                    Slider(
                        value = volumePct,
                        onValueChange = { volumePct = it },
                        onValueChangeFinished = {
                            scope.launch {
                                client.sendRpc("set_volume", JSONObject().put("percent", volumePct.toInt()))
                                feedback = "Volume set to ${volumePct.toInt()}%"
                            }
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f).faserfPointerHand(),
                    )
                    Text("${volumePct.toInt()}%", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    TooltipIconButton(Icons.Default.VolumeUp, "Volume Up", { sendMedia("volume_up", "VOLUME_UP") })
                    TooltipIconButton(Icons.Default.VolumeOff, "Mute / Unmute", { sendMedia("mute", "VOLUME_MUTE") })
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Brightness", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                    Slider(
                        value = brightnessPct,
                        onValueChange = { brightnessPct = it },
                        onValueChangeFinished = {
                            scope.launch {
                                client.sendRpc("set_brightness", JSONObject().put("percent", brightnessPct.toInt()))
                                feedback = "Brightness set to ${brightnessPct.toInt()}%"
                            }
                        },
                        valueRange = 5f..100f,
                        modifier = Modifier.weight(1f).faserfPointerHand(),
                    )
                    Text("${brightnessPct.toInt()}%", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Media Transport", fontWeight = FontWeight.SemiBold, color = palette.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TooltipIconButton(Icons.Default.SkipPrevious, "Previous Track", { sendMedia("previous", "MEDIA_PREVIOUS") })
                    TooltipIconButton(Icons.Default.PlayArrow, "Play / Pause", { sendMedia("play_pause", "MEDIA_PLAY_PAUSE") })
                    TooltipIconButton(Icons.Default.SkipNext, "Next Track", { sendMedia("next", "MEDIA_NEXT") })
                    OutlinedButton(
                        modifier = Modifier.faserfPointerHand(),
                        onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "normal")); feedback = "Ringer: Normal" } },
                    ) { Text("Ring") }
                    OutlinedButton(
                        modifier = Modifier.faserfPointerHand(),
                        onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "vibrate")); feedback = "Ringer: Vibrate" } },
                    ) { Text("Vibrate") }
                    OutlinedButton(
                        modifier = Modifier.faserfPointerHand(),
                        onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "silent")); feedback = "Ringer: Silent" } },
                    ) { Text("Silent") }
                }
            }
        }

        if (feedback.isNotBlank()) {
            Text(feedback, color = palette.accent, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Companion / ADB shell command runner with quick presets, history, and copyable monospace output.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneShellRunnerTab(client: DesktopPhoneLinkClient) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var command by remember { mutableStateOf("getprop ro.product.model") }
    var output by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<String>() }

    fun runCommand(cmd: String) {
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        if (history.firstOrNull() != clean) {
            history.add(0, clean)
            if (history.size > 12) history.removeAt(history.lastIndex)
        }
        running = true
        scope.launch {
            val res = client.sendRpc("adb_shell", JSONObject().put("command", clean))
            val text = res.optJSONObject("result")?.optString("output")
                ?: res.optString("output")
                ?: res.optString("error")
                ?: res.toString(2)
            output = text.ifBlank { "(empty output)" }
            running = false
        }
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, preset) in ShellPresets) {
                ProviderPill(label = label, selected = command == preset, onClick = { command = preset })
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                label = { Text("Companion / ADB Shell Command") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = command.isNotBlank() && !running,
                modifier = Modifier.faserfPointerHand(),
                onClick = { runCommand(command) },
            ) { Text(if (running) "Running…" else "Run") }
            TooltipIconButton(
                icon = Icons.Default.ContentCopy,
                tooltip = "Copy command output",
                enabled = output.isNotBlank(),
                onClick = { copyTextToDesktopClipboard(output) },
            )
        }
        if (history.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                history.take(5).forEach { prev ->
                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { command = prev }) {
                        Text(prev.take(28), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 340.dp)) {
            FaserfContextMenuArea(
                items = { desktopContextMenuItems(copyLabel = "Copy Output", copyText = output) },
            ) {
                FaserfScrollableColumn(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) {
                    Text(
                        output.ifBlank { "Run a command via Companion v2 / ADB shell to inspect output." },
                        color = if (output.isBlank()) palette.textMuted else palette.text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}
