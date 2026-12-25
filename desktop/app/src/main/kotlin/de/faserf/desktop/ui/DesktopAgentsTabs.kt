// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.model.AgySnapshot

/**
 * Tab content composables for the unified 3-tab Desktop Antigravity virtual app:
 * - Sessions (Master-Detail Split-Pane: HA sessions + Paseo workers + chat composer)
 * - Fleet (Nodes with quota bars, smart switch, Paseo task dispatch & worker controls)
 * - Node (Runtime & backend diagnostics)
 */
@Composable
internal fun DesktopAgentsSessionsTab(
    sessions: List<AgyChatSession>,
    paseoWorkers: List<AgyPaseoWorker>,
    activeSessionId: String?,
    messages: List<AgyChatMessage>,
    activeNodeName: String,
    isSending: Boolean,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopWorker: (String) -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val filtered = remember(sessions, search) {
        if (search.isBlank()) sessions else sessions.filter { it.title.contains(search, true) }
    }

    Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(modifier = Modifier.weight(0.36f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Filter sessions…", maxLines = 1) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onNewSession) { Text("New") }
            }
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (paseoWorkers.isNotEmpty()) {
                    item { Text("CODE AGENTS (${paseoWorkers.size})", color = Color(0xFFA78BFA), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    items(paseoWorkers, key = { "w_${it.id}" }) { w ->
                        Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF151924), border = BorderStroke(1.dp, Color(0x336D8DFF))) {
                            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(w.title, color = Color(0xFFEEF2F9), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${w.status.uppercase()} · ${w.node}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                OutlinedButton(onClick = { onStopWorker(w.id) }) { Text("Stop", fontSize = 11.sp) }
                            }
                        }
                    }
                }
                items(filtered, key = { it.id }) { s ->
                    val selected = s.id == activeSessionId
                    Surface(
                        onClick = { onSelectSession(s.id) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) Color(0xFF2E2252) else Color(0xFF151924),
                        border = BorderStroke(1.dp, if (selected) Color(0xFF8B5CF6) else Color(0x28FFFFFF)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(s.title.ifBlank { s.id.take(12) }, color = Color(0xFFEEF2F9), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.project.isNotBlank()) Text(s.project, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        Column(modifier = Modifier.weight(0.64f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF0E131D), border = BorderStroke(1.dp, Color(0x22FFFFFF)), modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (messages.isEmpty()) {
                        item {
                            Text("Send a message or task to $activeNodeName (or dispatch to Code Agents when HA is offline).", color = Color(0xFF94A3B8), fontSize = 13.sp)
                        }
                    } else {
                        items(messages, key = { it.id }) { msg ->
                            val isUser = msg.role.equals("user", true)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isUser) Color(0xFF261E45) else Color(0xFF171C28),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(if (isUser) "You" else activeNodeName, color = if (isUser) Color(0xFFA78BFA) else Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(msg.content, color = Color(0xFFEEF2F9), fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Message $activeNodeName or dispatch task…", maxLines = 1) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = draft.isNotBlank() && !isSending,
                    onClick = {
                        val txt = draft.trim()
                        draft = ""
                        onSendPrompt(txt)
                    },
                ) { Text(if (isSending) "…" else "Send") }
            }
        }
    }
}

@Composable
internal fun DesktopAgentsFleetTab(
    snapshot: AgySnapshot,
    bestSwitch: AgyAccountQuota?,
    paseoWorkers: List<AgyPaseoWorker>,
    onWakeNode: (String) -> Unit,
    onRestartNode: (String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onDispatchPaseo: (String) -> Unit,
    onStopWorker: (String) -> Unit,
) {
    var paseoDraft by remember { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (bestSwitch != null) {
            item {
                Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF231B3D), border = BorderStroke(1.dp, Color(0x668B5CF6))) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Smart Quota Switch", color = Color(0xFFC4B5FD), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("${bestSwitch.email} (${bestSwitch.tierLabel} · ${bestSwitch.effectivePct?.toInt() ?: 0}%)", color = Color(0xFFEEF2F9), fontSize = 12.sp)
                        }
                        Button(onClick = { onSwitchAccount(bestSwitch.email) }) { Text("Switch") }
                    }
                }
            }
        }
        items(snapshot.instances, key = { it.entryId }) { node ->
            val pct = ((node.gemini5hPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF151924), border = BorderStroke(1.dp, Color(0x336D8DFF))) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(node.remoteName, color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold)
                            Text("${node.state.uppercase()} · G5h ${node.gemini5hPct?.toInt() ?: 0}% · ${node.activeAccount}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onWakeNode(node.entryId) }) { Text("Wake") }
                            OutlinedButton(onClick = { onRestartNode(node.entryId) }) { Text("Restart") }
                        }
                    }
                    LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF8B5CF6), trackColor = Color(0xFF232A3B))
                }
            }
        }
        item {
            Text("Code Agents (Paseo)", color = Color(0xFFA78BFA), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = paseoDraft, onValueChange = { paseoDraft = it }, placeholder = { Text("Dispatch task to Code Agents…") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = paseoDraft.isNotBlank(), onClick = { val p = paseoDraft.trim(); paseoDraft = ""; onDispatchPaseo(p) }) { Text("Dispatch") }
            }
        }
        items(paseoWorkers, key = { "fw_${it.id}" }) { w ->
            Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF151924), border = BorderStroke(1.dp, Color(0x28FFFFFF))) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(w.title, color = Color(0xFFEEF2F9), fontWeight = FontWeight.SemiBold)
                        Text("${w.status.uppercase()} · ${w.node}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onStopWorker(w.id) }) { Text("Stop") }
                }
            }
        }
    }
}

@Composable
internal fun DesktopAgentsNodeTab(
    backendSource: String,
    haConfigured: Boolean,
    hubConfigured: Boolean,
    instanceCount: Int,
    workerCount: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF151924), border = BorderStroke(1.dp, Color(0x338B5CF6))) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Antigravity Runtime Diagnostics", color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Active backend: ${backendSource.uppercase()}", color = Color(0xFFA78BFA), fontSize = 13.sp)
                Text("Home Assistant (ha-agy-headless): ${if (haConfigured) "Configured" else "Not configured"}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                Text("Hermes Hub / Paseo API: ${if (hubConfigured) "Configured" else "Not configured"}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                Text("Nodes: $instanceCount · Code Agent workers: $workerCount", color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
        }
    }
}
