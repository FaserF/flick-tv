// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.miniapps

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopHubApiClient
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Monitor (services + cron jobs) & Coding Fleet (Paseo/Conductor sessions) Mini-Apps. */
@Composable
fun MiniAppMonitorPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var services by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var jobs by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load() {
        val st = api.getJson("/api/hmas/status")
        val sArr = st.optJSONArray("services") ?: st.optJSONArray("nodes") ?: JSONArray()
        services = (0 until sArr.length()).mapNotNull { sArr.optJSONObject(it) }
        val jb = api.getJson("/api/jobs")
        val jArr = jb.optJSONArray("jobs") ?: JSONArray()
        jobs = (0 until jArr.length()).mapNotNull { jArr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_monitor")) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(services) { s ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(s.optString("name", s.optString("id")), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(s.optString("status", if (s.optBoolean("online")) "online" else "unknown"), color = DesktopColors.AccentSecondary)
                    }
                }
            }
            items(jobs) { j ->
                val jid = j.optString("id", j.optString("job_id"))
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(j.optString("name", jid), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(j.optString("schedule", j.optString("next_run")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/jobs/$jid/run"); load() } }) { Text(tr("desk_pl_run_now")) }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppCodingFleetPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var agents by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var prompt by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    suspend fun load() {
        val res = api.getJson("/api/paseo/agents")
        val arr = res.optJSONArray("agents") ?: JSONArray()
        agents = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = prompt, onValueChange = { prompt = it }, placeholder = { Text(tr("desk_pl_dispatch_task_to_coding_fleet")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = prompt.isNotBlank(), onClick = {
                val p = prompt.trim()
                prompt = ""
                scope.launch {
                    val r = api.postJson("/api/hmas/dispatch", JSONObject().put("prompt", p))
                    status = if (r.optBoolean("ok", true)) "Dispatched task" else r.optString("error", "Dispatch failed")
                    load()
                }
            }) { Text(tr("desk_pl_dispatch")) }
            OutlinedButton(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh")) }
        }
        if (status.isNotBlank()) Text(status, color = DesktopColors.AccentSecondary)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(agents) { a ->
                val aid = a.optString("id", a.optString("agent_id"))
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.optString("title", aid), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${a.optString("status")} · ${a.optString("node")}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/paseo/agents/$aid/stop"); load() } }) { Text(tr("desk_pl_stop")) }
                    }
                }
            }
        }
    }
}
