// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.HaEntityFilter
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** TV & touch dialog for managing exact HA entity exclusions and `*`/`?` glob patterns synced with the Hub. */
@Composable
fun HaExclusionListDialog(
    tuningStore: TuningConfigStore,
    configStore: EcosystemConfigStore,
    onClose: () -> Unit,
) {
    val tuning by tuningStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val entries = remember(tuning.haExcludedPatterns, tuning.haHiddenEntities) {
        (HaEntityFilter.parseCsv(tuning.haHiddenEntities) + HaEntityFilter.parseCsv(tuning.haExcludedPatterns)).sorted()
    }

    fun pushToHub(allEntries: List<String>) {
        val hubBase = configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl }.trimEnd('/')
        if (hubBase.isBlank()) {
            status = "Saved locally (no Hub URL configured)"
            return
        }
        val exact = allEntries.filter { '*' !in it && '?' !in it }
        val patterns = allEntries.filter { '*' in it || '?' in it }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val body = JSONObject()
                        .put("excluded_entities", JSONArray(exact))
                        .put("excluded_patterns", JSONArray(patterns))
                        .toString()
                    val req = Request.Builder()
                        .url("$hubBase/api/smarthome/exclusions")
                        .apply {
                            val tok = configStore.current.hermesToken
                            if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
                        }
                        .put(body.toRequestBody("application/json".toMediaType()))
                        .build()
                    de.faserf.ecosystem.http.FaserfHttpPool.client().newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
            }
            status = if (ok) "Synced with Hub" else "Saved locally (Hub sync failed)"
        }
    }

    fun addEntry() {
        val clean = draft.trim().lowercase()
        if (clean.isBlank()) return
        val nextList = (entries + clean).distinct().sorted()
        val exact = nextList.filter { '*' !in it && '?' !in it }.joinToString(",")
        val globs = nextList.filter { '*' in it || '?' in it }.joinToString(",")
        tuningStore.update { it.copy(haHiddenEntities = exact, haExcludedPatterns = globs) }
        draft = ""
        pushToHub(nextList)
    }

    fun removeEntry(entry: String) {
        val nextList = entries.filterNot { it == entry }
        val exact = nextList.filter { '*' !in it && '?' !in it }.joinToString(",")
        val globs = nextList.filter { '*' in it || '?' in it }.joinToString(",")
        tuningStore.update { it.copy(haHiddenEntities = exact, haExcludedPatterns = globs) }
        pushToHub(nextList)
    }

    Box(
        Modifier.fillMaxSize().background(Color(0xC2020617)).clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.72f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF00F172A))
                .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("HA Entity Exclusions", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            }
            Text(
                "Add exact entity IDs (switch.example) or glob patterns (switch.*_route_*, *.mcp_*). User-hidden HA entities are excluded by default.",
                color = Color(0xFFCBD5E1),
                fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Show hidden entities in dashboard", color = Color.White, fontSize = 13.sp)
                Switch(
                    checked = tuning.haShowHidden,
                    onCheckedChange = { checked -> tuningStore.update { it.copy(haShowHidden = checked) } },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("switch.*_route_*", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = ::addEntry) {
                    Icon(Icons.Default.Add, null)
                    Text("Add")
                }
                IconButton(onClick = { pushToHub(entries) }) {
                    Icon(Icons.Default.Sync, "Sync to Hub", tint = Color(0xFF38BDF8))
                }
            }
            if (status.isNotBlank()) Text(status, color = Color(0xFF38BDF8), fontSize = 11.sp)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(entries, key = { it }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x331E293B)).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(item, color = Color.White, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { removeEntry(item) }) {
                            Icon(Icons.Default.Delete, "Remove $item", tint = Color(0xFFF87171))
                        }
                    }
                }
            }
        }
    }
}
