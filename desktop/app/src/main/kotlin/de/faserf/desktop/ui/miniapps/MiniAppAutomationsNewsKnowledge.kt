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
import androidx.compose.material3.Switch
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
import de.faserf.desktop.state.DesktopHubApiClient
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Automations, News & Briefings, and Knowledge & Receipts Mini-Apps on Windows Desktop. */
@Composable
fun MiniAppAutomationsPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var newName by remember { mutableStateOf("") }

    suspend fun load() {
        val res = api.getJson("/api/automations")
        val arr = res.optJSONArray("automations") ?: res.optJSONArray("rules") ?: JSONArray()
        rules = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = newName, onValueChange = { newName = it }, placeholder = { Text(tr("desk_pl_new_automation_rule_name")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = newName.isNotBlank(), onClick = {
                val n = newName.trim()
                newName = ""
                scope.launch { api.postJson("/api/automations", JSONObject().put("name", n).put("enabled", true)); load() }
            }) { Text(tr("desk_pl_create")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rules) { r ->
                val id = r.optString("id")
                val enabled = r.optBoolean("enabled", true)
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(r.optString("name", id), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(r.optString("trigger", r.optString("description")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = enabled, onCheckedChange = { scope.launch { api.patchJson("/api/automations/$id", JSONObject().put("enabled", it)); load() } })
                            OutlinedButton(onClick = { scope.launch { api.postJson("/api/automations/$id/trigger") } }) { Text(tr("desk_pl_run")) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppNewsPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var articles by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load() {
        val res = api.getJson("/api/news")
        val arr = res.optJSONArray("articles") ?: res.optJSONArray("items") ?: JSONArray()
        articles = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_briefings")) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(articles) { art ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(art.optString("title"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(art.optString("summary", art.optString("source")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppKnowledgePanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var memories by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var receipts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load(q: String = "") {
        val mRes = api.getJson(if (q.isBlank()) "/api/memory?limit=40" else "/api/memory?q=${java.net.URLEncoder.encode(q, Charsets.UTF_8)}&limit=40")
        val mArr = mRes.optJSONArray("memories") ?: mRes.optJSONArray("items") ?: JSONArray()
        memories = (0 until mArr.length()).mapNotNull { mArr.optJSONObject(it) }
        val rRes = api.getJson("/api/receipts")
        val rArr = rRes.optJSONArray("receipts") ?: JSONArray()
        receipts = (0 until rArr.length()).mapNotNull { rArr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(tr("desk_pl_search_hybrid_rag_memory")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { scope.launch { load(query.trim()) } }) { Text(tr("desk_pl_search")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(memories) { m ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(m.optString("title", m.optString("name", m.optString("key"))), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(m.optString("content", m.optString("summary")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(receipts.take(10)) { rc ->
                val rid = rc.optString("id", rc.optString("receipt_id"))
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(rc.optString("action", rid), color = DesktopColors.TextPrimary)
                        OutlinedButton(onClick = { scope.launch { api.postJson("/api/receipts/$rid/rollback"); load(query) } }) { Text(tr("desk_pl_rollback")) }
                    }
                }
            }
        }
    }
}
