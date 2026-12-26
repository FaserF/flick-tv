// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.tokens.FaserfEcoAccents
import kotlinx.coroutines.launch

/**
 * Adaptive Phone touch + Android TV D-Pad screen for Companion v2 Windows PC remote control,
 * hosted inside the unified [FaserfVirtualAppShell] and Material 3 design tokens.
 */
@Composable
fun WindowsPcRemoteScreen(
    isTv: Boolean = false,
    initialHost: String? = null,
    onBack: () -> Unit,
    controller: WindowsPcRemoteController? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ownedController = remember(context, controller) {
        controller ?: WindowsPcRemoteController(store = SharedPrefsPcEndpointStore(context))
    }
    val state by ownedController.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showPairingDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialHost) {
        val cleanHost = initialHost?.trim().orEmpty()
        if (cleanHost.isNotEmpty()) {
            val match = state.endpoints.firstOrNull { it.host.equals(cleanHost, ignoreCase = true) }
            if (match != null) {
                ownedController.selectEndpoint(match.id)
            } else {
                ownedController.configureDraftHost(cleanHost)
                showPairingDialog = true
            }
        }
    }

    LaunchedEffect(state.isPaired) {
        if (!state.isPaired) {
            showPairingDialog = true
        }
    }

    DisposableEffect(lifecycleOwner, ownedController) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY ->
                    ownedController.stopLivePolling()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ownedController.stopLivePolling()
            if (controller == null) {
                ownedController.close()
            }
        }
    }

    val tabs = remember {
        PcRemoteTab.entries.map { tab ->
            FaserfVirtualTab(
                id = tab.name,
                label = tab.label,
                icon = when (tab) {
                    PcRemoteTab.SCREEN -> Icons.Rounded.Monitor
                    PcRemoteTab.WINDOWS -> Icons.Rounded.Apps
                    PcRemoteTab.SHELL_FILES -> Icons.Rounded.Terminal
                    PcRemoteTab.SYSTEM -> Icons.Rounded.Settings
                },
            )
        }
    }
    val cs = MaterialTheme.colorScheme

    FaserfVirtualAppShell(
        title = "Windows PC Remote",
        subtitle = state.selectedEndpoint?.let { "${it.deviceName} · ${it.host}:${it.port}" } ?: "No PC paired",
        accentColor = FaserfEcoAccents.Infra.accent,
        isTv = isTv,
        onBack = onBack,
        tabs = tabs,
        selectedTabId = state.activeTab.name,
        onSelectTab = { id ->
            PcRemoteTab.entries.firstOrNull { it.name == id }?.let(ownedController::selectTab)
        },
        headerBadgeSlot = if (state.actionFeedback.isNotBlank()) {
            { PcRemoteBadge(state.actionFeedback.take(28), cs.primary) }
        } else null,
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PcRemoteButton(
                    text = if (state.isPaired) "Pair / Add" else "Pair PC",
                    isTv = isTv,
                    containerColor = cs.primaryContainer,
                    accentBorder = cs.primary,
                    contentColor = cs.onPrimaryContainer,
                    onClick = { showPairingDialog = true },
                )
            }
        },
    ) {
        if (state.endpoints.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.endpoints, key = { it.id }) { ep ->
                    val active = ep.id == state.selectedEndpointId
                    PcRemoteButton(
                        text = "${ep.deviceName}${if (ep.isPaired) " ●" else " ○"}",
                        isTv = isTv,
                        containerColor = if (active) cs.primaryContainer else cs.surfaceContainerHigh,
                        accentBorder = if (active) cs.primary else cs.outlineVariant,
                        contentColor = if (active) cs.onPrimaryContainer else cs.onSurface,
                        onClick = { ownedController.selectEndpoint(ep.id) },
                    )
                }
            }
        }

        state.banner?.let { banner ->
            PcRemoteBannerView(
                banner = banner,
                isTv = isTv,
                onDismiss = ownedController::dismissBanner,
                onRepair = { showPairingDialog = true },
            )
        }

        when (state.activeTab) {
            PcRemoteTab.SCREEN -> ScreenAndMouseTab(ownedController, state, isTv)
            PcRemoteTab.WINDOWS -> AppsAndWindowsTab(ownedController, state, isTv)
            PcRemoteTab.SHELL_FILES -> ShellAndFilesTab(ownedController, state, isTv)
            PcRemoteTab.SYSTEM -> SystemAndVitalsTab(ownedController, state, isTv)
        }
    }

    if (showPairingDialog) {
        PcRemotePairingDialog(
            initialHost = initialHost.orEmpty(),
            initialEndpoint = state.selectedEndpoint,
            pairingInProgress = state.pairingInProgress,
            pairingStatus = state.pairingStatus,
            onDismiss = { showPairingDialog = false },
            onPair = { host, port, mcpPort, name, useTls, pin ->
                scope.launch {
                    val result = ownedController.pair(
                        pin = pin,
                        hostOverride = host,
                        portOverride = port,
                        mcpPortOverride = mcpPort,
                        deviceNameOverride = name,
                        useTlsOverride = useTls,
                    )
                    if (result.isSuccess) {
                        showPairingDialog = false
                    }
                }
            },
        )
    }
}
