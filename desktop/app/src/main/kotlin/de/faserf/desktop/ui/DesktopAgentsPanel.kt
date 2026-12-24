// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.quota.AgyQuotaSmartRanker
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import kotlinx.coroutines.launch

/** Native Windows Desktop Antigravity Agents panel sharing `de.faserf:agy-core` with Android TV & Pixel. */
@Composable
fun DesktopAgentsPanel(
    haUrl: String,
    haToken: String,
    onHandoff: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    val wsClient = remember { HaAgyWsClient() }
    val serviceClient = remember { HaAgyServiceClient() }
    var snapshot by remember { mutableStateOf(AgySnapshot()) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(haUrl, haToken) {
        if (haUrl.isNotBlank() && haToken.isNotBlank()) {
            wsClient.fetchSnapshot(haUrl, haToken).onSuccess { snapshot = it }.onFailure { status = it.message.orEmpty() }
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("desk_agents_title"), color = Color(0xFFEEF2F9), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
                Button(onClick = {
                    scope.launch {
                        wsClient.fetchSnapshot(haUrl, haToken)
                            .onSuccess { snapshot = it; status = i18nBundle.get("desk_refreshed") }
                            .onFailure { status = it.message.orEmpty() }
                    }
                }) { Text(tr("desk_omni_refresh")) }
            }
        }
        if (haUrl.isBlank() || haToken.isBlank()) {
            Text(tr("desk_agents_ha_missing"), color = Color(0xFF94A3B8))
            return@Column
        }
        val best = snapshot.instances.firstOrNull()?.let { AgyQuotaSmartRanker.recommendBestSwitch(snapshot.accounts, it.activeAccount) }
        if (best != null) {
            Text(tr("desk_agents_recommended", best.email, best.tierLabel, best.effectivePct?.toInt() ?: 0), color = Color(0xFF7DD3FC), fontSize = 12.sp)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(snapshot.instances, key = { it.entryId }) { node ->
                Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF0E1422), border = BorderStroke(1.dp, Color(0x336D8DFF))) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(node.remoteName, color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold)
                            Text("${node.state.uppercase()} · G5h ${node.gemini5hPct?.toInt() ?: 0}% · ${node.activeAccount}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { serviceClient.wakeNode(haUrl, haToken, node.entryId) } }) { Text(tr("desk_agents_wake")) }
                            OutlinedButton(onClick = { scope.launch { serviceClient.restartInstance(haUrl, haToken, node.entryId) } }) { Text(tr("desk_agents_restart")) }
                        }
                    }
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = Color(0xFF56B6C2), fontSize = 12.sp)
    }
}
