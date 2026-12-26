// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

/**
 * Adaptive Phone touch + Android TV D-Pad screen for Companion v2 Windows PC remote control.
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

    BackHandler(onBack = onBack)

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
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> ownedController.stopLivePolling()
                Lifecycle.Event.ON_DESTROY -> ownedController.stopLivePolling()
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PcRemotePalette.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PcRemotePalette.Surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PcRemoteButton("Back", isTv = isTv, onClick = onBack)
                Column {
                    Text(
                        "Windows PC Remote",
                        color = PcRemotePalette.TextPrimary,
                        fontSize = if (isTv) 20.sp else 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        state.selectedEndpoint?.let { "${it.deviceName} · ${it.host}:${it.port}" } ?: "No PC paired",
                        color = PcRemotePalette.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.actionFeedback.isNotBlank()) {
                    PcRemoteBadge(state.actionFeedback.take(28), PcRemotePalette.Accent)
                }
                PcRemoteButton(
                    text = if (state.isPaired) "Pair / Add PC" else "Pair PC",
                    isTv = isTv,
                    containerColor = PcRemotePalette.Accent.copy(alpha = 0.22f),
                    accentBorder = PcRemotePalette.Accent,
                    onClick = { showPairingDialog = true },
                )
            }
        }

        if (state.endpoints.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PcRemotePalette.Background),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.endpoints, key = { it.id }) { ep ->
                    val active = ep.id == state.selectedEndpointId
                    PcRemoteButton(
                        text = "${ep.deviceName}${if (ep.isPaired) " ●" else " ○"}",
                        isTv = isTv,
                        containerColor = if (active) PcRemotePalette.Accent.copy(alpha = 0.25f) else PcRemotePalette.Surface,
                        accentBorder = if (active) PcRemotePalette.Accent else PcRemotePalette.Border,
                        onClick = { ownedController.selectEndpoint(ep.id) },
                    )
                }
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(PcRemoteTab.entries) { tab ->
                val active = state.activeTab == tab
                PcRemoteButton(
                    text = tab.label,
                    isTv = isTv,
                    containerColor = if (active) PcRemotePalette.Accent.copy(alpha = 0.28f) else PcRemotePalette.Surface,
                    accentBorder = if (active) PcRemotePalette.Accent else PcRemotePalette.Border,
                    onClick = { ownedController.selectTab(tab) },
                )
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
