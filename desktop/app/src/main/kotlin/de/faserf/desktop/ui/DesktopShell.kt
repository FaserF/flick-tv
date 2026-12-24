// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.transport.CastSessionState
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.streaming.StreamingConfig
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** Root adaptive Desktop / Force 10-ft TV Mode shell hosting all Super-App views and Cast dialogs. */
@Composable
fun DesktopShell(
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit = {},
) {
    val state by controller.state.collectAsState()
    val castPeers by controller.cast.discoveredPeers.collectAsState()
    val senderState by controller.cast.senderState.collectAsState()
    val pendingPair by controller.cast.pendingPairing.collectAsState()
    val pluginStore by controller.pluginHost.state.collectAsState()
    val relayThreads by controller.relayClient.messagingThreads.collectAsState()
    val relayHomeSnapshot by controller.relayClient.googleHomeSnapshot.collectAsState()
    val phoneLinkState by controller.phoneLink.state.collectAsState()
    val scope = rememberCoroutineScope()

    val bundle = remember(state.preferences.language) { DesktopI18n.bundleFor(state.preferences.language) }

    CompositionLocalProvider(LocalDesktopI18n provides bundle) {
        DesktopSuperAppTheme {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DesktopColors.Backdrop)
                    .onPreviewKeyEvent { event ->
                        val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                        val action = resolveHotkeyAction(combo, state.preferences.hotkeys) ?: return@onPreviewKeyEvent false
                        when (action) {
                            "playPause" -> controller.togglePause()
                            "toggleFullscreen" -> onToggleFullscreen()
                            "seekBackward" -> controller.seekBy(-10.0)
                            "seekForward" -> controller.seekBy(30.0)
                            "volumeUp" -> controller.adjustVolume(5.0)
                            "volumeDown" -> controller.adjustVolume(-5.0)
                            "toggleMute" -> controller.toggleMute()
                            "back" -> when {
                                state.showQuickSearch -> controller.toggleQuickSearch(false)
                                state.playback != null -> controller.stopPlayback()
                                else -> controller.toggleCastSheet(false)
                            }
                            "openSearch" -> controller.toggleQuickSearch(true)
                            "openSettings" -> controller.navigate(DesktopRoute.SETTINGS)
                            "toggleTvMode" -> controller.toggleForceTvMode()
                            "toggleCast" -> controller.toggleCastSheet(!state.showCastSheet)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(if (state.preferences.forceTvMode) 118.dp else 92.dp)
                            .verticalScroll(rememberScrollState()),
                        containerColor = DesktopColors.SurfaceElevated,
                    ) {
                        for (route in DesktopRoute.entries) {
                            val icon = when (route) {
                                DesktopRoute.CINEMA -> Icons.Default.Movie
                                DesktopRoute.MUSIC -> Icons.Default.MusicNote
                                DesktopRoute.PHONE_LINK -> Icons.Default.Smartphone
                                DesktopRoute.STREAMING -> Icons.Default.PlayCircle
                                DesktopRoute.MESSAGING -> Icons.Default.Chat
                                DesktopRoute.GOOGLE_HOME -> Icons.Default.Apps
                                DesktopRoute.STORE -> Icons.Default.Store
                                DesktopRoute.AGENTS -> Icons.Default.SmartToy
                                DesktopRoute.HERMES_CHAT -> Icons.Default.Forum
                                DesktopRoute.OMNIDESK -> Icons.Default.Lightbulb
                                DesktopRoute.TV_REMOTE -> Icons.Default.Tv
                                DesktopRoute.HUB -> Icons.Default.Home
                                DesktopRoute.SETTINGS -> Icons.Default.Settings
                            }
                            val label = routeLabelFor(route)
                            NavigationRailItem(
                                selected = state.route == route,
                                onClick = { controller.navigate(route) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                            )
                        }
                        Spacer(Modifier.padding(top = 8.dp))
                        NavigationRailItem(
                            selected = state.showCastSheet || senderState is CastSessionState.Connected,
                            onClick = { controller.toggleCastSheet(true) },
                            icon = { Icon(Icons.Default.Cast, contentDescription = tr("desk_cast")) },
                            label = { Text(tr("desk_cast")) },
                        )
                    }

                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        de.faserf.desktop.ui.phonelink.IncomingCallBanner(
                            alert = phoneLinkState.incomingCall,
                            client = controller.phoneLink,
                            autoMuteOnCall = state.preferences.autoMuteOnCall,
                            onDismiss = { controller.phoneLink.clearIncomingCall() },
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (state.route) {
                            DesktopRoute.CINEMA -> CinemaView(state, controller)
                            DesktopRoute.MUSIC -> MusicView(state, controller)
                            DesktopRoute.PHONE_LINK -> de.faserf.desktop.ui.phonelink.PhoneLinkView(controller.phoneLink)
                            DesktopRoute.STREAMING -> {
                                val opts = pluginStore.configs["streaming-hub"]?.options.orEmpty()
                                DesktopStreamingPanel(
                                    config = StreamingConfig(
                                        enabled = pluginStore.configs["streaming-hub"]?.enabled ?: true,
                                        enableDisneyPlus = opts["enable_disney_plus"] as? Boolean ?: true,
                                        enablePrimeVideo = opts["enable_prime_video"] as? Boolean ?: true,
                                        enableNetflix = opts["enable_netflix"] as? Boolean ?: true,
                                        regionCode = (opts["region_code"] as? String)?.trim().orEmpty().ifEmpty { "DE" },
                                        useSeerrProxy = opts["use_seerr_proxy"] as? Boolean ?: true,
                                        enableTvContract = false,
                                        tmdbApiToken = controller.pluginHost.getPluginSecret("streaming-hub", "tmdb_api_token"),
                                    ),
                                )
                            }
                            DesktopRoute.MESSAGING -> {
                                val enabled = pluginStore.configs["messaging-hub"]?.options?.get("enable_cross_device_relay") as? Boolean ?: true
                                DesktopMessagingPanel(
                                    threads = relayThreads,
                                    isRelayEnabled = enabled,
                                    onSendReply = { id, text ->
                                        val app = relayThreads.firstOrNull { it.threadId == id }?.app ?: MessengerApp.WHATSAPP
                                        scope.launch { controller.relayClient.sendMessagingReply(id, app, text) }
                                    },
                                    onMarkRead = { id ->
                                        val app = relayThreads.firstOrNull { it.threadId == id }?.app ?: MessengerApp.WHATSAPP
                                        scope.launch { controller.relayClient.sendMessagingMarkRead(id, app) }
                                    },
                                )
                            }
                            DesktopRoute.GOOGLE_HOME -> DesktopGoogleHomePanel(
                                snapshot = relayHomeSnapshot.takeIf { it.structures.isNotEmpty() || it.automations.isNotEmpty() } ?: GoogleHomeSnapshot(),
                                onSendCommand = { cmd -> scope.launch { controller.relayClient.sendGoogleHomeCommand(cmd) } },
                                onTriggerAutomation = { id -> scope.launch { controller.relayClient.triggerGoogleHomeAutomation(id) } },
                                llmConfig = resolveGeminiLlmConfig(controller),
                            )
                            DesktopRoute.STORE -> DesktopStoreHubView(controller)
                            DesktopRoute.AGENTS -> DesktopAgentsPanel(
                                haUrl = state.preferences.haUrl,
                                haToken = controller.getSecret("ha_access_token"),
                            )
                            DesktopRoute.HERMES_CHAT -> DesktopHermesChatView(controller)
                            DesktopRoute.OMNIDESK -> OmniDeskAndLightsView(controller)
                            DesktopRoute.TV_REMOTE -> TvRemoteView(state, controller)
                            DesktopRoute.HUB -> HermesHubView(controller)
                            DesktopRoute.SETTINGS -> SettingsView(state, controller)
                            }
                        }
                    }
                }

                state.playback?.let { playback ->
                    DesktopPlayerOverlay(playback = playback, controller = controller)
                }

                state.toast?.let { message ->
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        action = { TextButton(onClick = controller::clearToast) { Text(tr("desk_ok")) } },
                    ) { Text(message) }
                }

                if (state.showQuickSearch) {
                    QuickSearchDialog(
                        controller = controller,
                        onDismiss = { controller.toggleQuickSearch(false) },
                    )
                }

                if (state.showCastSheet) {
                    AlertDialog(
                        onDismissRequest = { controller.toggleCastSheet(false) },
                        title = { Text(tr("desk_cast_devices")) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${tr("desk_status")}: ${senderState::class.simpleName}", color = DesktopColors.TextMuted)
                                if (castPeers.isEmpty()) {
                                    Text(tr("desk_searching_cast"))
                                } else {
                                    for (peer in castPeers) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("${peer.name} (${peer.host})", fontWeight = FontWeight.Medium)
                                            Button(onClick = {
                                                controller.cast.connectTo(peer)
                                                controller.toggleCastSheet(false)
                                            }) { Text(tr("desk_connect")) }
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            if (senderState is CastSessionState.Connected) {
                                OutlinedButton(onClick = controller.cast::disconnectSender) { Text(tr("desk_disconnect")) }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { controller.toggleCastSheet(false) }) { Text(tr("desk_close")) }
                        },
                    )
                }

                pendingPair?.let { req ->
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

@Composable
private fun routeLabelFor(route: DesktopRoute): String = when (route) {
    DesktopRoute.CINEMA -> tr("desk_route_cinema")
    DesktopRoute.MUSIC -> tr("desk_route_music")
    DesktopRoute.PHONE_LINK -> "Phone Link"
    DesktopRoute.STREAMING -> tr("desk_route_streaming")
    DesktopRoute.MESSAGING -> tr("desk_route_messaging")
    DesktopRoute.GOOGLE_HOME -> tr("desk_route_google_home")
    DesktopRoute.STORE -> tr("desk_route_store")
    DesktopRoute.AGENTS -> tr("desk_route_agents")
    DesktopRoute.HERMES_CHAT -> tr("desk_route_hermes_chat")
    DesktopRoute.OMNIDESK -> tr("desk_route_omnidesk")
    DesktopRoute.TV_REMOTE -> tr("desk_route_remote")
    DesktopRoute.HUB -> tr("desk_route_hub")
    DesktopRoute.SETTINGS -> tr("desk_route_settings")
}

@Composable
private fun QuickSearchDialog(controller: DesktopAppController, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("desk_quick_search_title")) },
        text = {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(tr("desk_cross_search_hint")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(enabled = query.isNotBlank(), onClick = {
                controller.searchMusic(query)
                controller.navigate(DesktopRoute.MUSIC)
                onDismiss()
            }) { Text(tr("desk_search")) }
        },
        dismissButton = {
            TextButton(onClick = {
                controller.navigate(DesktopRoute.CINEMA)
                onDismiss()
            }) { Text(tr("desk_route_cinema")) }
        },
    )
}
