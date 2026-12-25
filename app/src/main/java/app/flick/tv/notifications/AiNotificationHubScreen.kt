// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.digest.AppShadeMode
import de.faserf.hamqtt.digest.DigestClusterSummary
import de.faserf.hamqtt.digest.NotificationDigestCategory
import de.faserf.hamqtt.digest.NotificationDigestConfig
import de.faserf.hamqtt.digest.NotificationDigestCoordinator
import de.faserf.hamqtt.digest.SnapchatNotificationClassifier

private enum class HubFilter {
    ALL,
    VIP,
    MESSAGING,
    SNAPCHAT,
    SOCIAL,
    PROMO,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiNotificationHubScreen(
    onBack: () -> Unit,
    onOpenBlocker: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    initialClusterKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coordinator = remember { NotificationDigestCoordinator.get(context) }
    val clusters by coordinator.clusters.collectAsState()
    val config by coordinator.config.collectAsState()
    val listenerConnected = LauncherNotificationListenerService.instance != null

    var activeFilter by remember { mutableStateOf(HubFilter.ALL) }
    var expandedKeys by remember(initialClusterKey) {
        mutableStateOf(if (!initialClusterKey.isNullOrBlank()) setOf(initialClusterKey) else emptySet())
    }
    var showSettings by remember { mutableStateOf(false) }

    val totalCount = remember(clusters) { clusters.sumOf { it.itemCount } }
    val usedGeminiNano = remember(clusters) { clusters.any { it.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO } }
    val snapDirect = remember(clusters) { clusters.firstOrNull { it.clusterKey == "snapchat:direct" } }
    val snapNoise = remember(clusters) { clusters.firstOrNull { it.clusterKey == "snapchat:noise" } }

    val filteredClusters = remember(clusters, activeFilter) {
        clusters.filter { c ->
            when (activeFilter) {
                HubFilter.ALL -> true
                HubFilter.VIP -> c.category == NotificationDigestCategory.PRIORITY_VIP
                HubFilter.MESSAGING -> c.category == NotificationDigestCategory.MESSAGING
                HubFilter.SNAPCHAT -> SnapchatNotificationClassifier.isSnapchat(c.packageName)
                HubFilter.SOCIAL -> c.category == NotificationDigestCategory.SOCIAL_NOISE
                HubFilter.PROMO -> c.category == NotificationDigestCategory.PROMO_SHOPPING_NEWS
            }
        }
    }

    if (showSettings) {
        AiDigestSettingsDialog(
            config = config,
            onUpdate = { coordinator.updateConfig(it) },
            onDismiss = { showSettings = false },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1221))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color(0xFF38BDF8))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_notif_hub_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = stringResource(
                            R.string.ai_notif_hub_subtitle,
                            totalCount,
                            stringResource(
                                if (usedGeminiNano) R.string.ai_notif_engine_gemini_nano else R.string.ai_notif_engine_local,
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.ai_notif_settings), tint = Color(0xFFCBD5E1))
                }
            }
        }

        if (!listenerConnected) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3B2A14)),
                    border = BorderStroke(1.dp, Color(0x66FBBF24)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Color(0xFFFBBF24))
                        Text(
                            text = stringResource(R.string.notif_blocker_access_missing),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            shape = LauncherShapeTokens.Pill,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        ) { Text(stringResource(R.string.notif_blocker_grant)) }
                    }
                }
            }
        }

        // Snapchat Anti-Spam Spotlight Card
        item {
            Card(
                shape = LauncherShapeTokens.CardLarge,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2216)),
                border = BorderStroke(1.dp, Color(0x66FACC15)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.ai_notif_snapchat_title),
                            color = Color(0xFFFDE047),
                            fontWeight = FontWeight.Bold,
                        )
                        Switch(
                            checked = config.snapchatSmartModeEnabled,
                            onCheckedChange = { checked ->
                                coordinator.updateConfig { it.copy(snapchatSmartModeEnabled = checked) }
                                if (checked) {
                                    LauncherNotificationListenerService.instance?.let { coordinator.sweepActiveNotifications(it) }
                                }
                            },
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.ai_notif_snapchat_stats,
                            snapDirect?.itemCount ?: 0,
                            snapNoise?.itemCount ?: 0,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE2E8F0),
                    )
                    Text(
                        text = stringResource(R.string.ai_notif_snapchat_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
                }
            }
        }

        // Action Bar + Filters
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (totalCount > 0) {
                    OutlinedButton(
                        shape = LauncherShapeTokens.Pill,
                        onClick = {
                            coordinator.clearAll(context)
                            onMessage(context.getString(R.string.ai_notif_cleared_all))
                        },
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.ai_notif_clear_all)}")
                    }
                }
                if (onOpenBlocker != null) {
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onOpenBlocker) {
                        Icon(Icons.Rounded.NotificationsOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.notif_blocker_title)}")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = activeFilter == HubFilter.ALL, onClick = { activeFilter = HubFilter.ALL }, label = { Text(stringResource(R.string.ai_notif_filter_all)) })
                FilterChip(selected = activeFilter == HubFilter.VIP, onClick = { activeFilter = HubFilter.VIP }, label = { Text(stringResource(R.string.ai_notif_filter_vip)) })
                FilterChip(selected = activeFilter == HubFilter.MESSAGING, onClick = { activeFilter = HubFilter.MESSAGING }, label = { Text(stringResource(R.string.ai_notif_filter_messaging)) })
                FilterChip(selected = activeFilter == HubFilter.SNAPCHAT, onClick = { activeFilter = HubFilter.SNAPCHAT }, label = { Text("Snapchat") })
                FilterChip(selected = activeFilter == HubFilter.SOCIAL, onClick = { activeFilter = HubFilter.SOCIAL }, label = { Text(stringResource(R.string.ai_notif_filter_social)) })
                FilterChip(selected = activeFilter == HubFilter.PROMO, onClick = { activeFilter = HubFilter.PROMO }, label = { Text(stringResource(R.string.ai_notif_filter_promo)) })
            }
        }

        if (filteredClusters.isEmpty()) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = Color(0xFF64748B))
                        Text(
                            text = stringResource(R.string.ai_notif_empty),
                            color = Color(0xFFCBD5E1),
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        } else {
            items(filteredClusters, key = { it.clusterKey }) { cluster ->
                val expanded = cluster.clusterKey in expandedKeys
                DigestClusterCard(
                    cluster = cluster,
                    mode = config.modeFor(cluster.packageName),
                    expanded = expanded,
                    onToggleExpand = {
                        expandedKeys = if (expanded) expandedKeys - cluster.clusterKey else expandedKeys + cluster.clusterKey
                    },
                    onCycleMode = { nextMode ->
                        coordinator.setAppShadeMode(cluster.packageName, nextMode)
                        onMessage(context.getString(R.string.ai_notif_mode_updated, cluster.appLabel, modeLabel(context, nextMode)))
                    },
                    onOpenApp = { openPackage(context, cluster.packageName) },
                    onClear = { coordinator.clearCluster(context, cluster.clusterKey) },
                )
            }
        }
    }
}

@Composable
private fun DigestClusterCard(
    cluster: DigestClusterSummary,
    mode: AppShadeMode,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCycleMode: (AppShadeMode) -> Unit,
    onOpenApp: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    val accentColor = when (cluster.category) {
        NotificationDigestCategory.PRIORITY_VIP -> Color(0xFFF97316)
        NotificationDigestCategory.MESSAGING -> Color(0xFF38BDF8)
        NotificationDigestCategory.SOCIAL_NOISE -> Color(0xFFA78BFA)
        NotificationDigestCategory.PROMO_SHOPPING_NEWS -> Color(0xFF94A3B8)
        NotificationDigestCategory.SYSTEM_OTHER -> Color(0xFF64748B)
    }
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpand),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = cluster.headline,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "×${cluster.itemCount}",
                    color = accentColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(LauncherShapeTokens.Pill)
                        .background(accentColor.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFF94A3B8),
                )
            }
            Text(
                text = cluster.summaryText,
                color = Color(0xFFCBD5E1),
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) 6 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded && cluster.previewLines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    cluster.previewLines.forEach { line ->
                        Text(
                            text = "• $line",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = {
                        val next = when (mode) {
                            AppShadeMode.PASSIVE_MIRROR -> AppShadeMode.REPLACE_WITH_DIGEST
                            AppShadeMode.REPLACE_WITH_DIGEST -> AppShadeMode.SILENT_HUB_ONLY
                            AppShadeMode.SILENT_HUB_ONLY -> AppShadeMode.PASSIVE_MIRROR
                        }
                        onCycleMode(next)
                    },
                    label = { Text(modeLabel(context, mode), maxLines = 1) },
                )
                IconButton(onClick = onOpenApp) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = stringResource(R.string.ai_notif_open_app), tint = Color(0xFF38BDF8))
                }
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.notif_blocker_clear_history), color = Color(0xFFFCA5A5))
                }
            }
        }
    }
}

@Composable
private fun AiDigestSettingsDialog(
    config: NotificationDigestConfig,
    onUpdate: ((NotificationDigestConfig) -> NotificationDigestConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_notif_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_master_toggle),
                    checked = config.masterEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(masterEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_snapchat_title),
                    checked = config.snapchatSmartModeEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(snapchatSmartModeEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_on_device_ai_toggle),
                    checked = config.aiEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(aiEnabled = checked) } },
                )
                Text(
                    text = stringResource(R.string.ai_notif_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK") }
        },
    )
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun modeLabel(context: Context, mode: AppShadeMode): String = when (mode) {
    AppShadeMode.PASSIVE_MIRROR -> context.getString(R.string.ai_notif_mode_mirror)
    AppShadeMode.REPLACE_WITH_DIGEST -> context.getString(R.string.ai_notif_mode_replace)
    AppShadeMode.SILENT_HUB_ONLY -> context.getString(R.string.ai_notif_mode_hub_only)
}

private fun openPackage(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
