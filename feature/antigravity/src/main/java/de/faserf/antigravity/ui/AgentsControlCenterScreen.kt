// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.mascot.AgyOnboardingTips
import de.faserf.agy.quota.AgyQuotaSmartRanker
import de.faserf.agy.smart.AgySmartSuggestions
import de.faserf.antigravity.AgyFeatureController
import de.faserf.antigravity.R
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.shell.FaserfSubtleStatusBanner
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import kotlinx.coroutines.launch

private enum class AgentsTab(val id: String, val label: String) {
    SESSIONS("sessions", "Sessions"),
    FLEET("fleet", "Fleet"),
    NODE("node", "Node"),
}

/**
 * Unified Material 3 Expressive + Android TV 10-ft `Agents` Virtual App built on
 * [FaserfVirtualAppShell]:
 * - Single clean TopAppBar (left `<-` Back, single Refresh, `⋮` menu for HA Panel & Wardrobe)
 * - 3 clear tabs (`Sessions`, `Fleet`, `Node`) replacing the chaotic button/card stack
 */
@Composable
fun AgentsControlCenterScreen(
    controller: AgyFeatureController,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    lang: String = "en",
    onOpenHomeAssistantSetup: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    isTabActive: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeTab by remember { mutableStateOf(AgentsTab.SESSIONS) }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.wsClient.close()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(onBindFocusAction, isTabActive) {
        if (isTabActive) onBindFocusAction?.invoke { activeTab = AgentsTab.SESSIONS }
    }
    LaunchedEffect(isTabActive, ecoCfg.haUrl, ecoCfg.haToken) {
        if (isTabActive && controller.haConfigured(ecoCfg) && state.snapshot.instances.isEmpty()) {
            controller.refreshSnapshot()
        }
    }
    LaunchedEffect(lifecycleOwner, isTabActive) {
        if (!isTabActive) {
            controller.wsClient.close()
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            controller.recordAgentsVisit()
            controller.refreshAll()
            controller.runForegroundSyncLoop()
        }
    }

    val activeNode = state.activeNode
    val bestSwitch = activeNode?.let { AgyQuotaSmartRanker.recommendBestSwitch(state.snapshot.accounts, it.activeAccount) }
    val activeTip = if (ecoCfg.agyOnboardingTipsEnabled) AgyOnboardingTips.nextTip(state.onboarding) else null
    val smartActions = remember(activeNode, state.snapshot.accounts, state.pendingAlert, state.activeSessionId) {
        AgySmartSuggestions.buildSmartActions(activeNode, state.snapshot.accounts, state.pendingAlert, state.activeSessionId)
    }
    val tabs = listOf(
        FaserfVirtualTab(AgentsTab.SESSIONS.id, AgentsTab.SESSIONS.label, Icons.Rounded.ChatBubbleOutline, state.sessions.size),
        FaserfVirtualTab(AgentsTab.FLEET.id, AgentsTab.FLEET.label, Icons.Rounded.Dns, state.snapshot.instances.size),
        FaserfVirtualTab(AgentsTab.NODE.id, AgentsTab.NODE.label, Icons.Rounded.PhoneAndroid),
    )

    FaserfVirtualAppShell(
        title = stringResource(R.string.agy_card_title),
        subtitle = "${state.snapshot.runningCount} active · ${state.snapshot.instances.size} node(s)",
        accentColor = Color(0xFF8B5CF6),
        isTv = isTv,
        onBack = { onBack?.invoke() },
        modifier = modifier,
        tabs = if (controller.haConfigured(ecoCfg)) tabs else emptyList(),
        selectedTabId = activeTab.id,
        onSelectTab = { id -> activeTab = AgentsTab.entries.firstOrNull { it.id == id } ?: AgentsTab.SESSIONS },
        isSyncing = state.isSending,
        applySafeInsets = false,
        actions = {
            if (controller.haConfigured(ecoCfg)) {
                IconButton(
                    onClick = { scope.launch { controller.refreshSnapshot() } },
                    modifier = Modifier.faserfFocus(CircleShape),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.agy_refresh), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        overflowMenuContent = { dismiss ->
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) },
                text = { Text(stringResource(R.string.agy_ha_panel)) },
                onClick = {
                    dismiss()
                    controller.avfController.openExternalUrl(HaAgyServiceClient.buildHaPanelUrl(ecoCfg.haUrl, activeNode?.entryId))
                },
            )
            if (ecoCfg.agySkinMascotEnabled) {
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                    text = { Text("Companion · Lv.${state.soul.level}") },
                    onClick = { dismiss(); controller.setWardrobeOpen(true) },
                )
            }
        },
    ) {
        if (!controller.haConfigured(ecoCfg)) {
            FaserfServiceSetupCard(
                icon = Icons.Rounded.AutoAwesome,
                title = stringResource(R.string.agy_ha_required),
                body = "Connect Home Assistant with the ha-agy-headless integration to manage sessions, fleet quotas, and Android nodes.",
                primaryActionLabel = stringResource(R.string.agy_configure_ha),
                onPrimaryAction = onOpenHomeAssistantSetup,
                accentColor = Color(0xFF8B5CF6),
            )
            return@FaserfVirtualAppShell
        }

        state.toastMessage?.let { toast ->
            Box(modifier = Modifier.padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 4.dp)) {
                FaserfSubtleStatusBanner(
                    icon = Icons.Rounded.AutoAwesome,
                    text = toast,
                    accentColor = Color(0xFF10B981),
                    actionLabel = "OK",
                    onAction = { controller.clearToast() },
                )
            }
        }

        if (activeTip != null && activeTab == AgentsTab.SESSIONS) {
            Box(modifier = Modifier.padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 4.dp)) {
                FaserfSubtleStatusBanner(
                    icon = Icons.Rounded.AutoAwesome,
                    text = "${activeTip.title(lang)}: ${activeTip.body(lang)}",
                    accentColor = Color(0xFF8B5CF6),
                    actionLabel = stringResource(R.string.agy_got_it),
                    onAction = { controller.dismissTip(activeTip.id) },
                )
            }
        }

        when (activeTab) {
            AgentsTab.SESSIONS -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AgySessionsAndChatPane(
                    sessions = state.sessions,
                    projects = state.projects,
                    selectedProject = state.selectedProject,
                    autoRouteNewTasks = state.autoRouteNewTasks,
                    activeSessionId = state.activeSessionId,
                    activeNodeName = activeNode?.remoteName ?: "Fleet",
                    isNodeWorking = activeNode?.running == true || state.isSending,
                    smartActions = smartActions,
                    messages = state.messages,
                    entryId = activeNode?.entryId,
                    isTv = isTv,
                    isSending = state.isSending,
                    lang = lang,
                    onSelectSession = { sid -> scope.launch { controller.openSession(sid, activeNode?.entryId) } },
                    onNewSession = { controller.startNewSession() },
                    onSelectProject = { controller.selectProject(it) },
                    onToggleAutoRoute = { controller.setAutoRouteNewTasks(!state.autoRouteNewTasks) },
                    onSmartAction = { act -> scope.launch { controller.executeSmartAction(act, lang) } },
                    onSendPrompt = { txt -> scope.launch { controller.dispatchSmartTask(txt, lang) } },
                    onSessionAction = { action, sid ->
                        scope.launch {
                            if (action == "compact" && activeNode != null) controller.nodeService("compact_session", activeNode.entryId, sid)
                            else controller.sessionAction(action, sid, pinned = if (action == "pin") true else null)
                        }
                    },
                    onOpenHaWebUi = { url -> controller.avfController.openExternalUrl(url) },
                    haBaseUrl = ecoCfg.haUrl,
                )
            }
            AgentsTab.FLEET -> AgentsFleetTabContent(
                nodes = state.snapshot.instances,
                activeNode = activeNode,
                bestSwitch = bestSwitch,
                autoRouteEnabled = state.autoRouteNewTasks,
                isTv = isTv,
                onSelectNode = { controller.selectNode(it) },
                onWakeNode = { id -> scope.launch { controller.nodeService("wake_node", id) } },
                onRestartNode = { id -> scope.launch { controller.nodeService("restart_instance", id) } },
                onSwitchAccount = { email, id -> scope.launch { controller.switchAccount(email, id) } },
                onToggleAutoRoute = { controller.setAutoRouteNewTasks(it) },
                onRefresh = { scope.launch { controller.refreshSnapshot() } },
            )
            AgentsTab.NODE -> AgentsNodeTabContent(
                localStatus = state.localAndroidStatus,
                avfController = controller.avfController,
                avfEnabled = ecoCfg.agyLocalAndroidNodeEnabled,
                haUrl = ecoCfg.haUrl,
                haToken = ecoCfg.haToken,
                isTv = isTv,
                onRefresh = { controller.refreshAll() },
            )
        }
    }

    if (state.wardrobeOpen) {
        TamagotchiWardrobeSheet(
            soul = state.soul, season = state.season, weather = state.weather, lang = lang,
            onPet = { controller.petCompanion(lang) }, onFeedCube = { controller.feedCodeCube(lang) },
            onEquipHat = { controller.equipHat(it) }, onDismiss = { controller.setWardrobeOpen(false) },
        )
    }
}
