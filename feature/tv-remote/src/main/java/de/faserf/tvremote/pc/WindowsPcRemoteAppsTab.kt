// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun AppsAndWindowsTab(
    controller: WindowsPcRemoteController,
    state: WindowsPcRemoteState,
    isTv: Boolean,
) {
    val scope = rememberCoroutineScope()
    var appTarget by remember { mutableStateOf("") }
    var showProcesses by remember { mutableStateOf(false) }

    LaunchedEffect(state.isPaired) {
        if (state.isPaired) {
            controller.listWindows()
            controller.listApps()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PcRemoteCard {
                Text("Quick App Launcher", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = appTarget,
                        onValueChange = { appTarget = it },
                        label = { Text("App name or path") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    PcRemoteButton("Launch", isTv = isTv, enabled = state.isPaired && appTarget.isNotBlank()) {
                        val target = appTarget
                        scope.launch { controller.launchApp(target) }
                    }
                }
                if (state.apps.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.apps) { app ->
                            PcRemoteButton(app, isTv = isTv, enabled = state.isPaired) {
                                scope.launch { controller.launchApp(app) }
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Open Windows (${state.windows.size})",
                    color = PcRemotePalette.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (isTv) 16.sp else 14.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PcRemoteButton(if (showProcesses) "Hide Procs" else "Processes", isTv = isTv, enabled = state.isPaired) {
                        showProcesses = !showProcesses
                        if (showProcesses) scope.launch { controller.listProcesses() }
                    }
                    PcRemoteButton("Refresh", isTv = isTv, enabled = state.isPaired) {
                        scope.launch {
                            controller.listWindows()
                            controller.listApps()
                        }
                    }
                }
            }
        }

        items(state.windows, key = { it.handle.ifBlank { "${it.pid}-${it.title}" } }) { win ->
            val target = win.handle.ifBlank { win.title }
            PcRemoteCard(accent = if (win.isActive) PcRemotePalette.Accent else PcRemotePalette.Border) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(win.title.ifBlank { "(Untitled)" }, color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${win.processName} ${win.pid?.let { "· PID $it" }.orEmpty()}".trim(), color = PcRemotePalette.TextSecondary, fontSize = 12.sp)
                    }
                    if (win.isActive) PcRemoteBadge("ACTIVE", PcRemotePalette.Accent)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { PcRemoteButton("Focus", isTv = isTv) { scope.launch { controller.windowAction("focus", target) } } }
                    item { PcRemoteButton("Min", isTv = isTv) { scope.launch { controller.windowAction("minimize", target) } } }
                    item { PcRemoteButton("Max", isTv = isTv) { scope.launch { controller.windowAction("maximize", target) } } }
                    item { PcRemoteButton("Restore", isTv = isTv) { scope.launch { controller.windowAction("restore", target) } } }
                    item {
                        PcRemoteButton(
                            "Close",
                            isTv = isTv,
                            accentBorder = PcRemotePalette.Danger.copy(alpha = 0.6f),
                            contentColor = PcRemotePalette.Danger,
                        ) { scope.launch { controller.windowAction("close", target) } }
                    }
                }
            }
        }

        if (showProcesses) {
            item { Text("Processes (${state.processes.size})", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            items(state.processes, key = { it.pid }) { proc ->
                PcRemoteCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${proc.name} (${proc.pid})", color = PcRemotePalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("RAM ${"%.1f".format(proc.memoryMb)} MB · CPU ${"%.1f".format(proc.cpuPercent)}%", color = PcRemotePalette.TextSecondary, fontSize = 11.sp)
                        }
                        PcRemoteButton(
                            "Kill",
                            isTv = isTv,
                            accentBorder = PcRemotePalette.Danger.copy(alpha = 0.6f),
                            contentColor = PcRemotePalette.Danger,
                        ) { scope.launch { controller.killProcess(proc.pid) } }
                    }
                }
            }
        }
    }
}
