// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun ShellAndFilesTab(
    controller: WindowsPcRemoteController,
    state: WindowsPcRemoteState,
    isTv: Boolean,
) {
    val scope = rememberCoroutineScope()
    var command by remember { mutableStateOf("") }
    var pathInput by remember(state.currentPath) { mutableStateOf(state.currentPath) }
    var showCreateFileDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.isPaired) {
        if (state.isPaired && state.fileEntries.isEmpty()) controller.listFiles(state.currentPath)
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
                    Text("Shell Runner", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("powershell" to "PowerShell", "cmd" to "CMD").forEach { (id, label) ->
                            val selected = state.shellType.equals(id, ignoreCase = true)
                            PcRemoteButton(
                                text = label,
                                isTv = isTv,
                                containerColor = if (selected) PcRemotePalette.Accent.copy(alpha = 0.25f) else PcRemotePalette.SurfaceAlt,
                                accentBorder = if (selected) PcRemotePalette.Accent else PcRemotePalette.Border,
                                onClick = { controller.setShellType(id) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = command,
                        onValueChange = { command = it },
                        label = { Text("Command (${state.shellType})") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    PcRemoteButton("Run", isTv = isTv, enabled = state.isPaired && command.isNotBlank()) {
                        val toRun = command
                        scope.launch { controller.runShell(toRun, state.shellType) }
                    }
                }
                val last = state.lastShellResult
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 90.dp, max = 220.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(PcRemotePalette.ConsoleBg)
                        .border(1.dp, PcRemotePalette.Border, RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    if (last == null) {
                        Text("Output console ready.", color = PcRemotePalette.TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    } else {
                        Text(
                            "> [${last.shell}] ${last.command} (exit ${last.exitCode}, ${last.durationMs}ms)",
                            color = if (last.ok) PcRemotePalette.Emerald else PcRemotePalette.Danger,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                        if (last.stdout.isNotBlank()) Text(last.stdout, color = PcRemotePalette.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        if (last.stderr.isNotBlank()) Text(last.stderr, color = PcRemotePalette.Danger, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            PcRemoteCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("File Browser", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PcRemoteButton("New File", isTv = isTv, enabled = state.isPaired) { showCreateFileDialog = true }
                        PcRemoteButton("Up", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.listFiles(parentPath(state.currentPath)) } }
                        PcRemoteButton("Go", isTv = isTv, enabled = state.isPaired) { scope.launch { controller.listFiles(pathInput) } }
                    }
                }
                OutlinedTextField(value = pathInput, onValueChange = { pathInput = it }, label = { Text("Remote path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }

        if (state.selectedFilePath != null) {
            item {
                PcRemoteCard(accent = PcRemotePalette.Accent) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(state.selectedFilePath, color = PcRemotePalette.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PcRemoteButton(
                                "Delete",
                                isTv = isTv,
                                accentBorder = PcRemotePalette.Danger.copy(alpha = 0.6f),
                                contentColor = PcRemotePalette.Danger,
                            ) { scope.launch { controller.deleteFile(state.selectedFilePath) } }
                            PcRemoteButton("Close", isTv = isTv) { controller.clearFilePreview() }
                        }
                    }
                    Text(
                        state.selectedFileContent.orEmpty().take(4000),
                        color = PcRemotePalette.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(PcRemotePalette.ConsoleBg)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    )
                }
            }
        }

        items(state.fileEntries, key = { it.path.ifBlank { it.name } }) { entry ->
            PcRemoteCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (entry.isDirectory) "[DIR] ${entry.name}" else entry.name,
                            color = if (entry.isDirectory) PcRemotePalette.Accent else PcRemotePalette.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                        )
                        if (!entry.isDirectory) Text("${entry.sizeBytes} bytes", color = PcRemotePalette.TextSecondary, fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (entry.isDirectory) {
                            PcRemoteButton("Open", isTv = isTv) { scope.launch { controller.listFiles(entry.path) } }
                        } else {
                            PcRemoteButton("View", isTv = isTv) { scope.launch { controller.readFile(entry.path) } }
                            PcRemoteButton(
                                "Del",
                                isTv = isTv,
                                accentBorder = PcRemotePalette.Danger.copy(alpha = 0.6f),
                                contentColor = PcRemotePalette.Danger,
                            ) { scope.launch { controller.deleteFile(entry.path) } }
                        }
                    }
                }
            }
        }
    }

    if (showCreateFileDialog) {
        var filePath by remember { mutableStateOf("${state.currentPath.trimEnd('/', '\\')}/note.txt") }
        var content by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateFileDialog = false },
            containerColor = PcRemotePalette.Surface,
            title = { Text("Create / Write File", color = PcRemotePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = filePath, onValueChange = { filePath = it }, label = { Text("Path") }, singleLine = true)
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Content") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = filePath.isNotBlank(),
                    onClick = {
                        showCreateFileDialog = false
                        scope.launch { controller.writeFile(filePath.trim(), content) }
                    },
                ) { Text("Write") }
            },
            dismissButton = { TextButton(onClick = { showCreateFileDialog = false }) { Text("Cancel") } },
        )
    }
}

private fun parentPath(path: String): String {
    val clean = path.trim().trimEnd('/', '\\')
    if (clean.isEmpty() || clean == ".") return "."
    val idx = maxOf(clean.lastIndexOf('/'), clean.lastIndexOf('\\'))
    return if (idx <= 0) "." else clean.substring(0, idx)
}
