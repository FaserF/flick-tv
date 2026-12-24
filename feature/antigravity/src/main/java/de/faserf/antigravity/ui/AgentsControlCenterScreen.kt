// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import de.faserf.antigravity.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.mascot.AgyOnboardingTips
import de.faserf.agy.mascot.ZeroGGreetings
import de.faserf.agy.quota.AgyQuotaSmartRanker
import de.faserf.agy.smart.AgySmartSuggestions
import de.faserf.antigravity.AgyFeatureController
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.agy.ZeroGBackdropCanvas
import de.faserf.designsystem.agy.ZeroGMascotView
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.dpad.faserfFocus
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Adaptive TV & Pixel Agents Control Center backed by `ha-agy-headless`
 * with live foreground sync, smart contextual actions, voice input & local Android 17 AVF control.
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
    val entryFocus = remember { FocusRequester() }
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    val powerSave = remember(context) {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }
    val animationsPaused = !isTabActive || !isStarted || powerSave || (isTv && state.cinemaPlaying)

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isStarted = true
                Lifecycle.Event.ON_STOP -> {
                    isStarted = false
                    controller.wsClient.close()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(onBindFocusAction, isTabActive) {
        if (isTabActive) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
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

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF0B101D),
            surface = Color(0xFF131B2E),
            surfaceVariant = Color(0xFF1A243B),
            primary = Color(0xFF3B82F6),
            secondaryContainer = M3ExpressiveTokens.SurfaceContainerHigh,
            onSecondaryContainer = Color(0xFFBAE6FD),
            onBackground = Color(0xFFEEF2F9),
            onSurface = Color(0xFFEEF2F9),
            onSurfaceVariant = M3ExpressiveTokens.OnSurfaceSubtle,
            outline = Color(0xFF334155),
        ),
    ) {
        Box(modifier = modifier.fillMaxSize().background(Color(0xFF0B101D))) {
        if (ecoCfg.agySkinMascotEnabled) {
            ZeroGBackdropCanvas(
                season = state.season,
                time = state.timeOfDay,
                weather = state.weather,
                reducedMotion = animationsPaused,
            )
        }

        if (!controller.haConfigured(ecoCfg)) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xEE0E1422),
                    border = BorderStroke(1.dp, Color(0x666D8DFF)),
                ) {
                    Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.agy_ha_required), color = Color(0xFFEEF2F9), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "The official Antigravity Agents plugin connects through the official Home Assistant plugin (ha-agy-headless).",
                            color = M3ExpressiveTokens.OnSurfaceMuted,
                            fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onOpenHomeAssistantSetup,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6), contentColor = Color.White),
                                modifier = Modifier.focusRequester(entryFocus).faserfFocus(RoundedCornerShape(12.dp)),
                            ) {
                                Text(stringResource(R.string.agy_configure_ha))
                            }
                            if (onBack != null) {
                                OutlinedButton(
                                    onClick = onBack,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                                ) { Text(stringResource(R.string.agy_back)) }
                            }
                        }
                    }
                }
            }
            return@Box
        }

        val greetings = ZeroGGreetings.buildGreetings(
            name = "", lang = lang, season = state.season, time = state.timeOfDay, weather = state.weather,
        )
        val activeNode = state.activeNode
        val bestSwitch = activeNode?.let { AgyQuotaSmartRanker.recommendBestSwitch(state.snapshot.accounts, it.activeAccount) }
        val activeTip = if (ecoCfg.agyOnboardingTipsEnabled) AgyOnboardingTips.nextTip(state.onboarding) else null
        val smartActions = remember(activeNode, state.snapshot.accounts, state.pendingAlert, state.activeSessionId) {
            AgySmartSuggestions.buildSmartActions(activeNode, state.snapshot.accounts, state.pendingAlert, state.activeSessionId)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(
                start = if (isTv) 44.dp else 16.dp,
                end = if (isTv) 44.dp else 16.dp,
                top = if (isTv) 96.dp else 14.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val glassOutlinedColors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                val glassOutlinedBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
                val actionPills: @Composable () -> Unit = {
                    OutlinedButton(
                        onClick = { scope.launch { controller.refreshSnapshot() } },
                        colors = glassOutlinedColors,
                        border = glassOutlinedBorder,
                        modifier = Modifier.focusRequester(entryFocus).faserfFocus(RoundedCornerShape(12.dp)),
                    ) { Text(stringResource(R.string.agy_refresh), fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { controller.avfController.openExternalUrl(HaAgyServiceClient.buildHaPanelUrl(ecoCfg.haUrl, activeNode?.entryId)) },
                        colors = glassOutlinedColors,
                        border = glassOutlinedBorder,
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    ) { Text(stringResource(R.string.agy_ha_panel), fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    if (ecoCfg.agySkinMascotEnabled) {
                        OutlinedButton(
                            onClick = { controller.setWardrobeOpen(true) },
                            colors = glassOutlinedColors,
                            border = glassOutlinedBorder,
                            modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                        ) {
                            Text("Lv.${state.soul.level}", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    if (onBack != null) {
                        OutlinedButton(
                            onClick = onBack,
                            colors = glassOutlinedColors,
                            border = glassOutlinedBorder,
                            modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                        ) {
                            Text(stringResource(R.string.agy_back), fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (isTv) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                            if (ecoCfg.agySkinMascotEnabled) {
                                ZeroGMascotView(
                                    modifier = Modifier.size(64.dp).clickable { controller.setWardrobeOpen(true) },
                                    mood = state.soul.mood,
                                    hat = state.soul.equippedHat,
                                    season = state.season,
                                    weather = state.weather,
                                    reducedMotion = animationsPaused,
                                    patrolAmplitude = 0.14f,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.agy_card_title), color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                                Text(
                                    "${greetings.first()} · ${state.snapshot.runningCount} active · ${state.snapshot.instances.size} node(s)",
                                    color = FaserfDarkColors.Info,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actionPills() }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (ecoCfg.agySkinMascotEnabled) {
                                ZeroGMascotView(
                                    modifier = Modifier.size(48.dp).clickable { controller.setWardrobeOpen(true) },
                                    mood = state.soul.mood,
                                    hat = state.soul.equippedHat,
                                    season = state.season,
                                    weather = state.weather,
                                    reducedMotion = animationsPaused,
                                    patrolAmplitude = 0.14f,
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.agy_card_title), color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
                                Text(
                                    "${greetings.first()} · ${state.snapshot.runningCount} active · ${state.snapshot.instances.size} node(s)",
                                    color = FaserfDarkColors.Info,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { actionPills() }
                    }
                }
            }

            state.toastMessage?.let { toast ->
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xCC0F766E)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(toast, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("OK", color = Color(0xFFCCFBF1), fontSize = 11.sp, modifier = Modifier.clickable { controller.clearToast() })
                        }
                    }
                }
            }

            if (activeTip != null) {
                item {
                    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xBB1E293B), border = BorderStroke(1.dp, Color(0x4456B6C2))) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(activeTip.title(lang), color = FaserfDarkColors.Info, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(activeTip.body(lang), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { controller.dismissTip(activeTip.id) }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.agy_got_it), fontSize = 11.sp) }
                        }
                    }
                }
            }

            if (ecoCfg.agyLocalAndroidNodeEnabled && controller.avfController.isAndroid17OrAvfCapable()) {
                item {
                    AndroidAvfNodeCard(
                        status = state.localAndroidStatus,
                        avfController = controller.avfController,
                        haUrl = ecoCfg.haUrl,
                        haToken = ecoCfg.haToken,
                        onRefresh = { controller.refreshAll() },
                    )
                }
            }

            item {
                if (state.snapshot.instances.isEmpty()) {
                    FaserfEmptyStateCard(
                        title = stringResource(R.string.agy_card_title),
                        subtitle = greetings.first(),
                        accentColor = Color(0xFF3B82F6),
                        actionLabel = stringResource(R.string.agy_refresh),
                        onAction = { scope.launch { controller.refreshSnapshot() } },
                        compact = true,
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.snapshot.instances, key = { it.entryId }) { node ->
                            val selected = node.entryId == activeNode?.entryId
                            Surface(
                                modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)).clickable { controller.selectNode(node.entryId) },
                                shape = RoundedCornerShape(16.dp),
                                color = if (selected) Color(0xEE1E2B4F) else Color(0xCC0E1422),
                                border = BorderStroke(1.dp, if (node.needsAttention) FaserfDarkColors.Warn else if (selected) Color(0xFF6D8DFF) else Color(0x33FFFFFF)),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(node.remoteName, color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(
                                        "${node.state.uppercase()} · G5h ${node.gemini5hPct?.toInt() ?: 0}% · ${node.activeAccount.ifBlank { "—" }}",
                                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                                        fontSize = 11.sp,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = { scope.launch { controller.nodeService("wake_node", node.entryId) } },
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                        ) { Text(stringResource(R.string.agy_wake), fontSize = 10.sp) }
                                        OutlinedButton(
                                            onClick = { scope.launch { controller.nodeService("restart_instance", node.entryId) } },
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                        ) { Text(stringResource(R.string.agy_restart), fontSize = 10.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bestSwitch != null && activeNode != null) {
                item {
                    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xCC0E1422), border = BorderStroke(1.dp, Color(0x4456B6C2))) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Best switch: ${bestSwitch.email} (${bestSwitch.tierLabel} · ${bestSwitch.effectivePct?.toInt() ?: 0}%)",
                                color = Color(0xFFEEF2F9),
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { scope.launch { controller.switchAccount(bestSwitch.email, activeNode.entryId) } },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.agy_one_click_switch), fontSize = 11.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                }
            }

            item {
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
        }

        if (state.wardrobeOpen) {
            TamagotchiWardrobeSheet(
                soul = state.soul, season = state.season, weather = state.weather, lang = lang,
                onPet = { controller.petCompanion(lang) }, onFeedCube = { controller.feedCodeCube(lang) },
                onEquipHat = { controller.equipHat(it) }, onDismiss = { controller.setWardrobeOpen(false) },
            )
        }
        }
    }
}
