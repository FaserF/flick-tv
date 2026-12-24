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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.transport.CastSessionState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute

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
                        "back" -> if (state.playback != null) controller.stopPlayback() else controller.toggleCastSheet(false)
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
                    modifier = Modifier.fillMaxHeight().width(if (state.preferences.forceTvMode) 112.dp else 84.dp),
                    containerColor = DesktopColors.SurfaceElevated,
                ) {
                    Spacer(Modifier.weight(0.1f))
                    for (route in DesktopRoute.entries) {
                        val icon = when (route) {
                            DesktopRoute.CINEMA -> Icons.Default.Movie
                            DesktopRoute.MUSIC -> Icons.Default.MusicNote
                            DesktopRoute.OMNIDESK -> Icons.Default.Lightbulb
                            DesktopRoute.TV_REMOTE -> Icons.Default.Tv
                            DesktopRoute.HUB -> Icons.Default.Home
                            DesktopRoute.SETTINGS -> Icons.Default.Settings
                        }
                        val routeLabel = when (route) {
                            DesktopRoute.CINEMA -> tr("desk_route_cinema")
                            DesktopRoute.MUSIC -> tr("desk_route_music")
                            DesktopRoute.OMNIDESK -> "Lights & PC"
                            DesktopRoute.TV_REMOTE -> tr("desk_route_remote")
                            DesktopRoute.HUB -> tr("desk_route_hub")
                            DesktopRoute.SETTINGS -> tr("desk_route_settings")
                        }
                        NavigationRailItem(
                            selected = state.route == route,
                            onClick = { controller.navigate(route) },
                            icon = { Icon(icon, contentDescription = routeLabel) },
                            label = { Text(routeLabel) },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    NavigationRailItem(
                        selected = state.showCastSheet || senderState is CastSessionState.Connected,
                        onClick = { controller.toggleCastSheet(true) },
                        icon = { Icon(Icons.Default.Cast, contentDescription = "Cast") },
                        label = { Text("Cast") },
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (state.route) {
                        DesktopRoute.CINEMA -> CinemaView(state, controller)
                        DesktopRoute.MUSIC -> MusicView(state, controller)
                        DesktopRoute.OMNIDESK -> OmniDeskAndLightsView(controller)
                        DesktopRoute.TV_REMOTE -> TvRemoteView(state, controller)
                        DesktopRoute.HUB -> HermesHubView(controller)
                        DesktopRoute.SETTINGS -> SettingsView(state, controller)
                    }
                }
            }

            state.playback?.let { playback ->
                DesktopPlayerOverlay(playback = playback, controller = controller)
            }

            state.toast?.let { message ->
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    action = { TextButton(onClick = controller::clearToast) { Text("OK") } },
                ) { Text(message) }
            }

            if (state.showCastSheet) {
                AlertDialog(
                    onDismissRequest = { controller.toggleCastSheet(false) },
                    title = { Text(tr("desk_cast_devices")) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Status: ${senderState::class.simpleName}", color = DesktopColors.TextMuted)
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
                            Text("Device: ${req.peerName}")
                            Text("Verification code: ${req.verificationCode}", fontWeight = FontWeight.Bold)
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
