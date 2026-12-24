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

/** Finance, Shop Studio, Team Agora & Kanban, GameSeerr, and Smart Home Mini-Apps on Desktop. */
@Composable
fun MiniAppFinancePanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var overview by remember { mutableStateOf<JSONObject?>(null) }

    suspend fun load() { overview = api.getJson("/api/finance/overview") }
    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { api.postJson("/api/finance/sync"); load() } }) { Text(tr("desk_pl_sync_banks")) }
            OutlinedButton(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh")) }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Net Worth: ${overview?.optString("net_worth", "—")}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("Cashflow: ${overview?.optString("monthly_cashflow", "—")} · Assets: ${overview?.optJSONArray("accounts")?.length() ?: 0}", color = DesktopColors.TextMuted)
            }
        }
    }
}

@Composable
fun MiniAppShopStudioPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var idea by remember { mutableStateOf("") }

    suspend fun load() {
        val arr = api.getJson("/api/shop/drafts").optJSONArray("drafts") ?: JSONArray()
        drafts = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = idea, onValueChange = { idea = it }, placeholder = { Text(tr("desk_pl_generate_digital_product_idea")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = idea.isNotBlank(), onClick = {
                val p = idea.trim(); idea = ""
                scope.launch { api.postJson("/api/shop/generate", JSONObject().put("prompt", p)); load() }
            }) { Text(tr("desk_pl_generate")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(drafts) { d ->
                val id = d.optString("id")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.optString("title", id), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(d.optString("status"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/shop/drafts/$id/publish"); load() } }) { Text(tr("desk_pl_publish")) }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppTeamAgoraPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var projects by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var newTask by remember { mutableStateOf("") }

    suspend fun load() {
        val tArr = api.getJson("/api/kanban/board").optJSONArray("tasks") ?: JSONArray()
        tasks = (0 until tArr.length()).mapNotNull { tArr.optJSONObject(it) }
        val pArr = api.getJson("/api/agora/projects").optJSONArray("projects") ?: JSONArray()
        projects = (0 until pArr.length()).mapNotNull { pArr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = newTask, onValueChange = { newTask = it }, placeholder = { Text(tr("desk_pl_new_kanban_task")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = newTask.isNotBlank(), onClick = {
                val t = newTask.trim(); newTask = ""
                scope.launch { api.postJson("/api/kanban/tasks", JSONObject().put("title", t).put("status", "todo")); load() }
            }) { Text(tr("desk_pl_add_task")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tasks) { t ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t.optString("title"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(t.optString("status", "todo"), color = DesktopColors.AccentSecondary)
                    }
                }
            }
            items(projects) { p ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Agora: ${p.optString("title", p.optString("topic"))}", modifier = Modifier.padding(12.dp), color = DesktopColors.TextMuted)
                }
            }
        }
    }
}

@Composable
fun MiniAppGameSeerrPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var games by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load(q: String = "") {
        val res = if (q.isBlank()) api.getJson("/api/games/discover") else api.getJson("/api/games/search?q=${java.net.URLEncoder.encode(q, Charsets.UTF_8)}")
        val arr = res.optJSONArray("games") ?: res.optJSONArray("results") ?: JSONArray()
        games = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(tr("desk_pl_search_pc_switch_games")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { scope.launch { load(query.trim()) } }) { Text(tr("desk_pl_search")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(games) { g ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(g.optString("title", g.optString("name")), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(g.optString("platform", g.optString("release_date")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/games/request", JSONObject().put("title", g.optString("title", g.optString("name")))) } }) { Text(tr("desk_pl_request")) }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppSmartHomePanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var entities by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load() {
        val res = api.getJson("/api/smarthome/ecosystem")
        val arr = res.optJSONArray("entities") ?: JSONArray()
        entities = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { api.postJson("/api/v1/timers/schedule", JSONObject().put("duration_sec", 300).put("label", "5m Timer")) } }) { Text(tr("desk_pl_5m_timer")) }
            OutlinedButton(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_home")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(entities.take(30)) { ent ->
                val eid = ent.optString("entity_id")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ent.optString("name", eid), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("$eid · ${ent.optString("state")}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/smarthome/toggle", JSONObject().put("entity_id", eid)); load() } }) { Text(tr("desk_pl_toggle")) }
                    }
                }
            }
        }
    }
}
