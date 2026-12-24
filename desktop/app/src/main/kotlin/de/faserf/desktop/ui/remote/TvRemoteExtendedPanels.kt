// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.remote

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
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Extended TV Remote tabs matching all 7 Jarvis Remote panes (Vitals, Apps, Files/APK, Tweaks). */
@Composable
fun TvVitalsPanel(client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<JSONObject?>(null) }
    var procs by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    suspend fun load() {
        val s = client.sendRpc("tv_system_stats")
        stats = s.optJSONObject("stats") ?: s.optJSONObject("result")?.optJSONObject("stats") ?: s
        val p = client.sendRpc("tv_advanced_processes")
        val arr = p.optJSONObject("processes")?.optJSONArray("processes")
            ?: p.optJSONArray("processes")
            ?: JSONArray()
        procs = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_vitals")) }
            Text("Model: ${stats?.optString("model").orEmpty().ifBlank { "—" }} · CPU: ${stats?.optDouble("cpu_percent", 0.0)?.toInt()}%", color = DesktopColors.TextPrimary)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(procs.take(25)) { proc ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(proc.optString("name", proc.optString("pkg")), color = DesktopColors.TextPrimary)
                        Text(proc.optString("mem", proc.optString("pid")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun TvAppsPanel(client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    suspend fun load() {
        val res = client.sendRpc("list_apps")
        val arr = res.optJSONObject("result")?.optJSONArray("apps") ?: res.optJSONArray("apps") ?: JSONArray()
        apps = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    LaunchedEffect(Unit) { load() }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter {
            it.optString("label").lowercase().contains(q) || it.optString("package").lowercase().contains(q)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(tr("desk_pl_search_installed_apps")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.optString("package") }) { app ->
                val pkg = app.optString("package")
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.optString("label", pkg), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(pkg, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { scope.launch { client.sendRpc("launch_app", JSONObject().put("package", pkg)) } }) { Text(tr("desk_pl_launch")) }
                    }
                }
            }
        }
    }
}

@Composable
fun TvTweaksPanel(client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var apkPath by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "clear_cache")); feedback = "Cache clear requested" } }) { Text(tr("desk_pl_clear_cache")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "animation_scale").put("scale", 0.5)); feedback = "Animations 0.5x" } }) { Text(tr("desk_pl_0_5x_animations")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("tv_debloat_plan", JSONObject().put("brand", "google_tv")); feedback = "Debloat plan loaded" } }) { Text(tr("desk_pl_debloat_plan")) }
            OutlinedButton(onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "reboot")); feedback = "Reboot requested" } }) { Text(tr("desk_pl_reboot_tv")) }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = apkPath, onValueChange = { apkPath = it }, placeholder = { Text(tr("desk_pl_apk_path_on_tv_for_sideload")) }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = apkPath.isNotBlank(), onClick = {
                    val p = apkPath.trim()
                    scope.launch {
                        val r = client.sendRpc("tv_install_apk", JSONObject().put("path", p))
                        feedback = if (r.optBoolean("ok")) "Install dispatched" else r.optString("error", "Install failed")
                    }
                }) { Text(tr("desk_pl_install_apk")) }
            }
        }
        if (feedback.isNotBlank()) Text(feedback, color = DesktopColors.AccentSecondary)
    }
}
