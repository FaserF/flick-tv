// SPDX-License-Identifier: MIT
package de.faserf.integrations

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.common.EcosystemConfigStore
import de.faserf.feature.integrations.R
import de.faserf.integration.EmbeddedPwaChrome
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec
import kotlinx.coroutines.launch

/**
 * Unified Integrations Hub displaying all registered connectors with live Bento metrics,
 * native quick actions, and embedded PWA launch with HA/token auth reuse.
 */
@Composable
fun IntegrationsHubScreen(
    configStore: EcosystemConfigStore,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val registry = remember(configStore) { IntegrationsRegistryFactory.build(context, configStore) }
    val connectors = remember(registry) { registry.all() }
    var snapshots by remember { mutableStateOf<Map<IntegrationId, IntegrationWidgetSnapshot>>(emptyMap()) }
    var activePwa by remember { mutableStateOf<PwaLaunchSpec?>(null) }

    LaunchedEffect(connectors) {
        val loaded = linkedMapOf<IntegrationId, IntegrationWidgetSnapshot>()
        connectors.filter { it.isConfigured() }.forEach { conn ->
            runCatching { conn.fetchWidgetSnapshot() }.getOrNull()?.let { loaded[conn.id] = it }
        }
        snapshots = loaded
    }

    activePwa?.let { spec ->
        EmbeddedPwaChrome(spec = spec, modifier = modifier, onClose = { activePwa = null })
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().background(Color(0xFF0B1221)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(connectors, key = { it.id.slug }) { conn: IntegrationConnector ->
            val snap = snapshots[conn.id]
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(conn.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                text = snap?.subtitle ?: conn.connectionMode.name,
                                color = Color(0xFF94A3B8),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = snap?.badge ?: conn.connectionMode.name,
                            color = if (snap?.isAlert == true) Color(0xFFF87171) else Color(0xFF38BDF8),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        conn.quickActions().take(2).forEach { act ->
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val msg = conn.executeQuickAction(act.id)
                                            .fold(onSuccess = { it }, onFailure = { it.message ?: "Failed" })
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Text(act.label)
                            }
                        }
                        conn.pwaLaunchSpec()?.let { spec ->
                            Button(onClick = { activePwa = spec }) {
                                Text(stringResource(R.string.int_open_pwa))
                            }
                        }
                    }
                }
            }
        }
    }
}
