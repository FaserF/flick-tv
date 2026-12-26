// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.transport.CastSessionState
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfNavigationScaffold
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.ui.handoff.DesktopActiveHandoffBar
import de.faserf.desktop.ui.handoff.DesktopContinuityDock
import de.faserf.desktop.ui.handoff.DesktopExternalPairingDialog
import de.faserf.desktop.ui.handoff.DesktopHandoffModal
import de.faserf.desktop.ui.handoff.DesktopWanApprovalDialog

/** Root adaptive Windows 11 Desktop / 10-ft TV Mode shell powered by [FaserfNavigationScaffold]. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopShell(
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit = {},
    remoteAgentState: RemoteAgentPanelState = RemoteAgentPanelState(),
    remoteAgentCallbacks: RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(),
) {
    val state by controller.state.collectAsState()
    val senderState by controller.cast.senderState.collectAsState()
    val pendingPair by controller.cast.pendingPairing.collectAsState()
    val handoffOpen by controller.universalHandoff.handoffModalOpen.collectAsState()
    val wanApproval by controller.universalHandoff.pendingWanApproval.collectAsState()
    val pairingPrompt by controller.universalHandoff.pairingPrompt.collectAsState()
    val phoneLinkState by controller.phoneLink.state.collectAsState()
    val scope = rememberCoroutineScope()

    val bundle = remember(state.preferences.language) { DesktopI18n.bundleFor(state.preferences.language) }

    CompositionLocalProvider(LocalDesktopI18n provides bundle) {
        DesktopSuperAppTheme(tvMode = state.preferences.forceTvMode) {
            val palette = LocalFaserfPalette.current
            var sidebarExpanded by remember { mutableStateOf(true) }
            var showSetupWizard by remember { mutableStateOf(false) }
            var showShortcutsModal by remember { mutableStateOf(false) }
            var setupDismissed by remember { mutableStateOf(false) }
            val backStack = remember { mutableStateListOf<DesktopRoute>() }
            val forwardStack = remember { mutableStateListOf<DesktopRoute>() }
            var lastRoute by remember { mutableStateOf(state.route) }
            var navigatingHistory by remember { mutableStateOf(false) }
            val musicCtl = controller.musicController
            val musicState by musicCtl.state.collectAsState()

            LaunchedEffect(state.route) {
                val current = state.route
                if (navigatingHistory) {
                    navigatingHistory = false
                    lastRoute = current
                } else if (current != lastRoute) {
                    backStack.add(lastRoute)
                    if (backStack.size > 32) backStack.removeAt(0)
                    forwardStack.clear()
                    lastRoute = current
                }
            }

            fun navigateBack() {
                if (backStack.isEmpty()) return
                val prev = backStack.removeAt(backStack.lastIndex)
                forwardStack.add(state.route)
                navigatingHistory = true
                controller.navigate(prev)
            }

            fun navigateForward() {
                if (forwardStack.isEmpty()) return
                val next = forwardStack.removeAt(forwardStack.lastIndex)
                backStack.add(state.route)
                navigatingHistory = true
                controller.navigate(next)
            }

            val sections = desktopNavSections(
                prefs = state.preferences,
                omniDeskPluginActive = controller.pluginHost.isPluginActive("omnidesk-peripherals"),
                switchCraftPluginActive = controller.pluginHost.isPluginActive("switchcraft"),
                nexScorePluginActive = controller.pluginHost.isPluginActive("nexscore"),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press) {
                                    when (event.button) {
                                        PointerButton.Back -> {
                                            navigateBack()
                                            event.changes.forEach { it.consume() }
                                        }
                                        PointerButton.Forward -> {
                                            navigateForward()
                                            event.changes.forEach { it.consume() }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                        val action = resolveHotkeyAction(combo, state.preferences.hotkeys) ?: return@onPreviewKeyEvent false
                        when (action) {
                            "navBack" -> navigateBack()
                            "navForward" -> navigateForward()
                            "playPause" -> controller.togglePause()
                            "toggleFullscreen" -> onToggleFullscreen()
                            "seekBackward" -> controller.seekBy(-10.0)
                            "seekForward" -> controller.seekBy(30.0)
                            "volumeUp" -> controller.adjustVolume(5.0)
                            "volumeDown" -> controller.adjustVolume(-5.0)
                            "toggleMute" -> controller.toggleMute()
                            "back" -> when {
                                state.showQuickSearch -> controller.toggleQuickSearch(false)
                                showSetupWizard -> showSetupWizard = false
                                handoffOpen || state.showCastSheet -> {
                                    controller.universalHandoff.closeModal()
                                    controller.toggleCastSheet(false)
                                }
                                state.playback != null -> controller.stopPlayback()
                                else -> controller.toggleCastSheet(false)
                            }
                            "openSearch" -> controller.toggleQuickSearch(true)
                            "openShortcuts" -> showShortcutsModal = !showShortcutsModal
                            "openSettings" -> controller.navigate(DesktopRoute.SETTINGS)
                            "toggleTvMode" -> controller.toggleForceTvMode()
                            "toggleCast" -> controller.toggleCastSheet(!state.showCastSheet)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            ) {
                FaserfNavigationScaffold(
                    sections = sections,
                    selectedId = state.route.name,
                    onSelect = { item ->
                        DesktopRoute.entries.firstOrNull { it.name == item.id }?.let(controller::navigate)
                    },
                    expanded = sidebarExpanded,
                    onToggleExpanded = { sidebarExpanded = !sidebarExpanded },
                    tvMode = state.preferences.forceTvMode,
                    header = { expanded -> SidebarBrandHeader(expanded = expanded) },
                    footer = { expanded ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FooterNavRow(
                                icon = Icons.Default.Cast,
                                label = tr("desk_cast"),
                                selected = state.showCastSheet || handoffOpen || senderState is CastSessionState.Connected,
                                expanded = expanded,
                                tag = "action/handoff.open",
                                onClick = { controller.openHandoff() },
                            )
                            FooterNavRow(
                                icon = Icons.Default.Settings,
                                label = tr("desk_route_settings"),
                                selected = state.route == DesktopRoute.SETTINGS,
                                expanded = expanded,
                                tag = "route/settings",
                                onClick = { controller.navigate(DesktopRoute.SETTINGS) },
                            )
                        }
                    },
                    topBar = {
                        Column {
                            DesktopContinuityDock(
                                controller = controller,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                            DesktopActiveHandoffBar(
                                handoff = controller.universalHandoff,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            de.faserf.desktop.ui.phonelink.IncomingCallBanner(
                                alert = phoneLinkState.incomingCall,
                                client = controller.phoneLink,
                                autoMuteOnCall = state.preferences.autoMuteOnCall,
                                onDismiss = { controller.phoneLink.clearIncomingCall() },
                            )
                        }
                    },
                    bottomAccessory = {
                        Column {
                            de.faserf.desktop.ui.music.DesktopMusicMiniBar(
                                music = musicCtl,
                                onOpenAudioLab = { musicCtl.setAudioLabOpen(!musicState.audioLabOpen) },
                                onExpand = { controller.navigate(DesktopRoute.MUSIC) },
                            )
                            if (musicState.audioLabOpen) {
                                de.faserf.desktop.ui.music.DesktopAudioLabPanel(
                                    music = musicCtl,
                                    onApplyMpvProps = { props ->
                                        props.forEach { (k, v) -> controller.mpvHost.setProperty(k, v) }
                                    },
                                )
                            }
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("route/active/${state.route.name.lowercase()}"),
                    ) {
                        DesktopRouteContent(
                            state = state,
                            controller = controller,
                            scope = scope,
                            onOpenSetupWizard = { showSetupWizard = true },
                            remoteAgentState = remoteAgentState,
                            remoteAgentCallbacks = remoteAgentCallbacks,
                        )
                    }
                }

                state.playback?.takeIf { !it.isAudioOnly }?.let { playback ->
                    DesktopPlayerOverlay(
                        playback = playback,
                        controller = controller,
                        onToggleFullscreen = onToggleFullscreen,
                    )
                }

                DesktopUpdateBannerAndModal(
                    controller = controller,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                state.toast?.let { message ->
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        action = { TextButton(onClick = controller::clearToast) { Text(tr("desk_ok")) } },
                    ) { Text(message) }
                }

                de.faserf.desktop.ui.music.DesktopShortcutsModal(
                    open = musicState.shortcutsOpen,
                    onClose = { musicCtl.setShortcutsOpen(false) },
                )

                if (state.showQuickSearch) {
                    DesktopGlobalSearchDialog(controller = controller, onDismiss = { controller.toggleQuickSearch(false) })
                }

                if (showSetupWizard || (!state.preferences.setupCompleted && !setupDismissed)) {
                    DesktopSetupWizardDialog(
                        prefs = state.preferences,
                        controller = controller,
                        onDismiss = {
                            showSetupWizard = false
                            setupDismissed = true
                        },
                    )
                }

                if (showShortcutsModal) {
                    de.faserf.desktop.shell.FaserfShortcutsModal(
                        title = "Keyboard Shortcuts",
                        subtitle = "Global, Navigation & Media controls",
                        entries = de.faserf.desktop.windows.WindowsNativeCoordinator.SHORTCUT_ENTRIES,
                        onDismiss = { showShortcutsModal = false },
                    )
                }

                if (handoffOpen || state.showCastSheet) {
                    DesktopHandoffModal(
                        controller = controller,
                        onDismiss = {
                            controller.universalHandoff.closeModal()
                            controller.toggleCastSheet(false)
                        },
                    )
                }

                wanApproval?.let { approval ->
                    DesktopWanApprovalDialog(
                        approval = approval,
                        onDecision = { approved, remember ->
                            controller.universalHandoff.resolveWanApproval(approved, remember)
                        },
                    )
                }

                remoteAgentState.pendingApprovals.firstOrNull()?.let { req ->
                    RemoteApprovalDialog(
                        request = req,
                        onApprove = { remoteAgentCallbacks.onApprovePending(req.id) },
                        onDeny = { remoteAgentCallbacks.onDenyPending(req.id) },
                    )
                }

                pairingPrompt?.let { prompt ->
                    DesktopExternalPairingDialog(
                        prompt = prompt,
                        onSubmit = { controller.universalHandoff.submitExternalPairing(it) },
                        onDismiss = controller.universalHandoff::dismissPairingPrompt,
                    )
                }

                pendingPair?.let { req ->
                    if (req.trustZone == de.faserf.cast.crypto.TrustZone.REMOTE_WAN) {
                        DesktopWanApprovalDialog(
                            approval = de.faserf.desktop.state.PendingWanApproval(
                                handoffId = req.peerId,
                                peerName = req.peerName,
                                trustZone = "remote_wan",
                                summary = "Encrypted Cast pairing request from ${req.remoteAddress.ifBlank { "remote peer" }}",
                                fromCastServer = true,
                                verificationCode = req.verificationCode,
                            ),
                            onDecision = { approved, _ -> controller.cast.resolvePairing(approved) },
                        )
                    } else {
                        AlertDialog(
                            onDismissRequest = { controller.cast.resolvePairing(false) },
                            title = { Text(tr("desk_confirm_cast_pair")) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${tr("desk_device")}: ${req.peerName}")
                                    Text("${tr("desk_verification_code")}: ${req.verificationCode}", fontWeight = FontWeight.Bold)
                                }
                            },
                            confirmButton = { Button(onClick = { controller.cast.resolvePairing(true) }) { Text(tr("desk_approve")) } },
                            dismissButton = { OutlinedButton(onClick = { controller.cast.resolvePairing(false) }) { Text(tr("desk_reject")) } },
                        )
                    }
                }
            }
        }
    }
}
