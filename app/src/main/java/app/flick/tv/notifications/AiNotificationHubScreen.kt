// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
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
import androidx.compose.runtime.Composable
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
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.digest.DigestClusterSummary
import de.faserf.hamqtt.digest.NotificationDigestCategory
import de.faserf.hamqtt.digest.NotificationDigestCoordinator
import de.faserf.hamqtt.digest.SnapchatNotificationClassifier
import de.faserf.notify.SyncState
import de.faserf.pixelai.AiExecutionTier
import de.faserf.pixelai.AiSummaryRequest
import de.faserf.pixelai.DefaultAiCoreDetector
import de.faserf.pixelai.LocalAiEngine
import de.faserf.pixelai.PixelAiCoreRuntime
import de.faserf.pixelai.TensorG5HardwareProfile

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

    var activeTab by remember { mutableStateOf(UnifiedNotifTab.ACTIVE) }
    var sourceFilter by remember { mutableStateOf(NotifSourceFilter.ALL) }
    var activeFilter by remember { mutableStateOf(HubFilter.ALL) }
    val v2Envelopes by NotificationHubV2Store.envelopes.collectAsState()
    val eyeCare = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.eyeCare }
    LaunchedEffect(Unit) { NotificationHubV2Store.pruneExpired() }
    val sourceFilteredEnvelopes = remember(v2Envelopes, sourceFilter) {
        v2Envelopes.filter { env -> sourceFilter.source == null || env.source == sourceFilter.source }
    }
    val activeEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter { it.syncState == SyncState.ACTIVE }
    }
    val draftEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter {
            it.syncState == SyncState.AI_DIGEST || it.aiDraftReply != null || it.aiReflexPrompt != null
        }
    }
    val dismissedEnvelopes = remember(sourceFilteredEnvelopes) {
        sourceFilteredEnvelopes.filter { it.syncState.isDismissed }
    }
    val snoozedTopics = remember(activeTab, v2Envelopes) { eyeCare?.formattedSnoozes().orEmpty() }
    var expandedKeys by remember(initialClusterKey) {
        mutableStateOf(if (!initialClusterKey.isNullOrBlank()) setOf(initialClusterKey) else emptySet())
    }
    var showSettings by remember { mutableStateOf(false) }

    val totalCount = remember(clusters) { clusters.sumOf { it.itemCount } }
    val hwProfile = remember(context) { runCatching { TensorG5HardwareProfile.probe(context) }.getOrNull() }
    val aiRuntime = remember(context) { PixelAiCoreRuntime(context) }
    val localAiEngine = remember(context) { LocalAiEngine(nanoAdapter = DefaultAiCoreDetector(context)) }
    var digestSummaryText by remember { mutableStateOf("") }
    var digestAiTier by remember {
        mutableStateOf(
            runCatching { aiRuntime.probeCapabilities().activeTier }.getOrDefault(AiExecutionTier.ON_DEVICE_HEURISTIC),
        )
    }
    LaunchedEffect(clusters) {
        if (clusters.isEmpty()) {
            digestSummaryText = ""
        } else {
            val lines = clusters.take(6).map { "${it.headline}: ${it.summaryText}" }
            val res = localAiEngine.summarize(AiSummaryRequest("Summarize pending notifications", lines))
            digestSummaryText = res.text
            digestAiTier = res.tier
        }
    }
    val usedGeminiNano = remember(clusters, digestAiTier) {
        clusters.any { it.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO } ||
            digestAiTier == AiExecutionTier.ON_DEVICE_NPU_MANAGER ||
            digestAiTier == AiExecutionTier.ON_DEVICE_AICORE_NANO
    }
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

        if (digestSummaryText.isNotBlank()) {
            item {
                Card(
                    shape = LauncherShapeTokens.CardLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${digestAiTier.name} · ${hwProfile?.budget?.name ?: "DEFAULT"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = digestSummaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        item {
            UnifiedNotifTabBar(selectedTab = activeTab, onSelect = { activeTab = it })
        }

        item {
            NotifSourceFilterRow(selected = sourceFilter, onSelect = { sourceFilter = it })
        }

        if (activeTab == UnifiedNotifTab.ACTIVE && activeEnvelopes.isNotEmpty()) {
            items(activeEnvelopes, key = { "v2_act_${it.effectiveId}" }) { env ->
                EnvelopeV2Card(
                    envelope = env,
                    onDismiss = {
                        NotificationHubV2Store.dismiss(env.effectiveId)
                        onMessage("Dismissed ${env.title}")
                    },
                    onApproveReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = true)
                        onMessage("Reflex rule saved")
                    },
                    onDenyReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = false)
                        onMessage("Reflex dismissed")
                    },
                    onUseDraft = { draft -> onMessage("Draft ready: ${draft.take(40)}") },
                )
            }
        }

        if (activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST && draftEnvelopes.isNotEmpty()) {
            items(draftEnvelopes, key = { "v2_dft_${it.effectiveId}" }) { env ->
                EnvelopeV2Card(
                    envelope = env,
                    onDismiss = { NotificationHubV2Store.dismiss(env.effectiveId, byAi = true) },
                    onApproveReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = true)
                        onMessage("Reflex approved: ${env.aiReflexPrompt?.patternId.orEmpty()}")
                    },
                    onDenyReflex = {
                        NotificationHubV2Store.resolveReflex(env.effectiveId, approved = false)
                        onMessage("Reflex skipped")
                    },
                    onUseDraft = { draft -> onMessage("Draft sent: ${draft.take(40)}") },
                )
            }
        }

        if (activeTab == UnifiedNotifTab.SNOOZED) {
            if (snoozedTopics.isEmpty()) {
                item { EmptyV2TabCard("No snoozed topics") }
            } else {
                items(snoozedTopics, key = { "snz_${it.first}" }) { (topic, until) ->
                    SnoozedTopicEntryCard(topic, until, onClear = { eyeCare?.clearSnooze(topic); onMessage("Resumed $topic") })
                }
            }
        }

        if (activeTab == UnifiedNotifTab.DISMISSED_7D) {
            if (dismissedEnvelopes.isEmpty()) {
                item { EmptyV2TabCard("No dismissed notifications in the last 7 days") }
            } else {
                items(dismissedEnvelopes, key = { "v2_dis_${it.effectiveId}" }) { env ->
                    EnvelopeV2Card(
                        envelope = env,
                        showRestore = true,
                        onRestore = { NotificationHubV2Store.restore(env.effectiveId); onMessage("Restored ${env.title}") },
                    )
                }
            }
        }

        if (activeTab == UnifiedNotifTab.ACTIVE || activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST) item {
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

        if (activeTab == UnifiedNotifTab.ACTIVE || activeTab == UnifiedNotifTab.AI_DRAFTS_DIGEST) {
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
}
