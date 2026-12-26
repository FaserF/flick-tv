// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.feature.integrations.R

@Composable
fun TailscaleScreen(
    apiBaseUrl: String,
    apiKey: String,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val monitor = remember { TailscaleMonitor(context) }
    val apiClient = remember(apiBaseUrl, apiKey) { TailscaleApiClient({ apiBaseUrl }, { apiKey }) }
    val connected by monitor.isVpnConnected.collectAsState()
    var summary by remember { mutableStateOf<TailnetSummary?>(null) }

    DisposableEffect(monitor) {
        monitor.start()
        onDispose { monitor.stop() }
    }
    LaunchedEffect(apiBaseUrl, apiKey) {
        if (apiClient.isConfigured()) {
            summary = apiClient.fetchNodes().getOrNull()
        }
    }

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = MaterialTheme.colorScheme.secondary,
        accentSecondary = FaserfEcoAccents.Infra.accent,
    ) {
        FaserfVirtualAppShell(
            title = stringResource(R.string.int_tailscale_title),
            accentColor = MaterialTheme.colorScheme.secondary,
            isTv = isTv,
            onBack = { onBack?.invoke() },
            transparentBackground = true,
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            Icons.Rounded.VpnLock,
                            contentDescription = null,
                            tint = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            stringResource(R.string.int_tailscale_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = if (connected) "Connected" else "Disconnected",
                        color = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { monitor.toggle() }) {
                            Text(
                                stringResource(
                                    if (connected) R.string.int_tailscale_disconnect else R.string.int_tailscale_connect,
                                ),
                            )
                        }
                        OutlinedButton(onClick = { monitor.openTailscaleApp() }) {
                            Text(stringResource(R.string.int_tailscale_open_app))
                        }
                    }
                }
            }
        }
        val nodes = summary?.nodes.orEmpty()
        if (nodes.isNotEmpty()) {
            items(nodes, key = { it.id }) { node ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(node.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${node.hostname} • ${node.os}".trim(' ', '•'),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = if (node.online) "ONLINE" else "OFFLINE",
                            color = if (node.online) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
            }
        }
    }
}
