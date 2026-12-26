// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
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

private val ANTIGRAVITY_ACCENT = Color(0xFF8B5CF6)

/**
 * Unified Material 3 Expressive + Android TV 10-ft `Antigravity` Virtual App built on
 * [FaserfVirtualAppShell]:
 * - Clean TopAppBar (Back, Refresh, overflow menu for HA Panel, Companion Wardrobe, Quota Probe)
 * - 3 unified tabs (`Sessions`, `Fleet`, `Node`) merging HA AGY Headless + Hermes Hub + Paseo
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
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeTab by remember { mutableStateOf(AgentsTab.SESSIONS) }
    val configured = controller.anyBackendConfigured(ecoCfg)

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
    LaunchedEffect(isTabActive, ecoCfg.haUrl, ecoCfg.haToken, ecoCfg.hermesHubUrl, ecoCfg.hermesUrl) {
        if (isTabActive && configured && state.snapshot.instances.isEmpty()) controller.refreshSnapshot()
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
    val activeTotal = state.snapshot.runningCount + state.paseoWorkers.size
    val tabs = listOf(
        FaserfVirtualTab(AgentsTab.SESSIONS.id, AgentsTab.SESSIONS.label, Icons.Rounded.ChatBubbleOutline, state.sessions.size + state.paseoWorkers.size),
        FaserfVirtualTab(AgentsTab.FLEET.id, AgentsTab.FLEET.label, Icons.Rounded.Dns, state.snapshot.instances.size),
        FaserfVirtualTab(AgentsTab.NODE.id, AgentsTab.NODE.label, Icons.Rounded.PhoneAndroid),
    )

    de.faserf.designsystem.stage.FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = ANTIGRAVITY_ACCENT,
    ) {
    FaserfVirtualAppShell(
        title = stringResource(R.string.agy_card_title),
        subtitle = "$activeTotal active · ${state.snapshot.instances.size} node(s) · ${state.backendSource.uppercase()}",
        accentColor = ANTIGRAVITY_ACCENT,
        isTv = isTv,
        onBack = { onBack?.invoke() },
        tabs = if (configured) tabs else emptyList(),
        selectedTabId = activeTab.id,
        onSelectTab = { id -> activeTab = AgentsTab.entries.firstOrNull { it.id == id } ?: AgentsTab.SESSIONS },
        isSyncing = state.isSending || state.isLoading,
        applySafeInsets = false,
        transparentBackground = true,
        actions = {
            if (configured) {
                IconButton(
                    onClick = { scope.launch { controller.refreshSnapshot() } },
                    modifier = Modifier.faserfFocus(CircleShape),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.agy_refresh), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        overflowMenuContent = { dismiss ->
            if (controller.haConfigured(ecoCfg)) {
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) },
                    text = { Text(stringResource(R.string.agy_ha_panel)) },
                    onClick = {
                        dismiss()
                        controller.avfController.openExternalUrl(HaAgyServiceClient.buildHaPanelUrl(ecoCfg.haUrl, activeNode?.entryId))
                    },
                )
            }
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.Speed, null) },
                text = { Text(stringResource(R.string.agy_force_quota_probe)) },
                onClick = { dismiss(); scope.launch { controller.forceQuotaProbe() } },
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
        if (!configured) {
            FaserfServiceSetupCard(
                icon = Icons.Rounded.AutoAwesome,
                title = stringResource(R.string.agy_ha_required),
                body = stringResource(R.string.agy_setup_body),
                primaryActionLabel = stringResource(R.string.agy_configure_ha),
                onPrimaryAction = onOpenHomeAssistantSetup,
                accentColor = ANTIGRAVITY_ACCENT,
            )
            return@FaserfVirtualAppShell
        }

        state.toastMessage?.let { toast ->
            Box(modifier = Modifier.padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 4.dp)) {
                FaserfSubtleStatusBanner(
                    icon = Icons.Rounded.AutoAwesome,
                    text = toast,
                    accentColor = MaterialTheme.colorScheme.secondary,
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
                    accentColor = ANTIGRAVITY_ACCENT,
                    actionLabel = stringResource(R.string.agy_got_it),
                    onAction = { controller.dismissTip(activeTip.id) },
                )
            }
        }

        when (activeTab) {
            AgentsTab.SESSIONS -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = 8.dp),
            ) {
                AgySessionsAndChatPane(
                    sessions = state.sessions,
                    paseoWorkers = state.paseoWorkers,
                    projects = state.projects,
                    selectedProject = state.selectedProject,
                    autoRouteNewTasks = state.autoRouteNewTasks,
                    executionMode = state.executionMode,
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
                    onSelectExecutionMode = { controller.setExecutionMode(it) },
                    onSmartAction = { act -> scope.launch { controller.executeSmartAction(act, lang) } },
                    onSendPrompt = { txt -> scope.launch { controller.dispatchSmartTask(txt, lang) } },
                    onStopPaseoWorker = { id -> scope.launch { controller.stopPaseoWorker(id) } },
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
                paseoWorkers = state.paseoWorkers,
                hubConfigured = controller.hubConfigured(ecoCfg),
                activeNode = activeNode,
                bestSwitch = bestSwitch,
                autoRouteEnabled = state.autoRouteNewTasks,
                isTv = isTv,
                onSelectNode = { controller.selectNode(it) },
                onWakeNode = { id -> scope.launch { controller.nodeService("wake_node", id) } },
                onRestartNode = { id -> scope.launch { controller.nodeService("restart_instance", id) } },
                onSwitchAccount = { email, id -> scope.launch { controller.switchAccount(email, id) } },
                onToggleAutoRoute = { controller.setAutoRouteNewTasks(it) },
                onDispatchPaseoTask = { prompt -> scope.launch { controller.dispatchPaseoTask(prompt) } },
                onStopPaseoWorker = { id -> scope.launch { controller.stopPaseoWorker(id) } },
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
    }

    if (state.wardrobeOpen) {
        TamagotchiWardrobeSheet(
            soul = state.soul, season = state.season, weather = state.weather, lang = lang,
            onPet = { controller.petCompanion(lang) }, onFeedCube = { controller.feedCodeCube(lang) },
            onEquipHat = { controller.equipHat(it) }, onDismiss = { controller.setWardrobeOpen(false) },
        )
    }
}
