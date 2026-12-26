// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.desktopContextMenuItems
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Extended TV/Phone Remote tabs (Vitals, Apps Launch/Install/Debloat, Tweaks) with desktop scrollbars. */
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_vitals")) }
            Text("Model: ${stats?.optString("model").orEmpty().ifBlank { "—" }} · CPU: ${stats?.optDouble("cpu_percent", 0.0)?.toInt()}%", color = DesktopColors.TextPrimary)
        }
        FaserfScrollableLazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(procs.take(25)) { proc ->
                val procName = proc.optString("name", proc.optString("pkg"))
                FaserfContextMenuArea(
                    items = { desktopContextMenuItems(copyLabel = "Copy Process Name", copyText = procName) },
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(procName, color = DesktopColors.TextPrimary)
                            Text(proc.optString("mem", proc.optString("pid")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvAppsPanel(client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var apkPath by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }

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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(tr("desk_pl_search_installed_apps")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh")) }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = apkPath,
                    onValueChange = { apkPath = it },
                    placeholder = { Text(tr("desk_pl_apk_path_on_tv_for_sideload")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = apkPath.isNotBlank(),
                    modifier = Modifier.faserfPointerHand(),
                    onClick = {
                        val p = apkPath.trim()
                        scope.launch {
                            val r = client.sendRpc("tv_install_apk", JSONObject().put("path", p))
                            feedback = if (r.optBoolean("ok")) "APK install dispatched" else r.optString("error", "Install failed")
                        }
                    },
                ) { Text(tr("desk_pl_install_apk")) }
            }
        }
        if (feedback.isNotBlank()) Text(feedback, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
        val launchLabel = tr("desk_pl_launch")
        FaserfScrollableLazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.optString("package") }) { app ->
                val pkg = app.optString("package")
                val label = app.optString("label", pkg)
                FaserfContextMenuArea(
                    items = {
                        desktopContextMenuItems(
                            copyLabel = "Copy Package ID",
                            copyText = pkg,
                            openLabel = launchLabel,
                            onOpen = { scope.launch { client.sendRpc("launch_app", JSONObject().put("package", pkg)) } },
                        )
                    },
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(label, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(pkg, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    modifier = Modifier.faserfPointerHand(),
                                    onClick = { scope.launch { client.sendRpc("launch_app", JSONObject().put("package", pkg)); feedback = "Launched $label" } },
                                ) { Text(tr("desk_pl_launch")) }
                                OutlinedButton(
                                    modifier = Modifier.faserfPointerHand(),
                                    onClick = {
                                        scope.launch {
                                            val r = client.sendRpc("uninstall_app", JSONObject().put("package", pkg))
                                            feedback = if (r.optBoolean("ok")) "Uninstall requested: $pkg" else r.optString("error", "Uninstall blocked")
                                        }
                                    },
                                ) { Text("Debloat") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvTweaksPanel(client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var apkPath by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "clear_cache")); feedback = "Cache clear requested" } }) { Text(tr("desk_pl_clear_cache")) }
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "animation_scale").put("scale", 0.5)); feedback = "Animations 0.5x" } }) { Text(tr("desk_pl_0_5x_animations")) }
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("tv_debloat_plan", JSONObject().put("brand", "google_tv")); feedback = "Debloat plan loaded" } }) { Text(tr("desk_pl_debloat_plan")) }
            OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("tv_tweak", JSONObject().put("tweak", "reboot")); feedback = "Reboot requested" } }) { Text(tr("desk_pl_reboot_tv")) }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = apkPath, onValueChange = { apkPath = it }, placeholder = { Text(tr("desk_pl_apk_path_on_tv_for_sideload")) }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = apkPath.isNotBlank(), modifier = Modifier.faserfPointerHand(), onClick = {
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
