// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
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
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfNavItem
import de.faserf.desktop.shell.FaserfNavSection
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopUiState
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.streaming.StreamingConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private fun routeRequirementHint(
    route: DesktopRoute,
    prefs: DesktopPreferences,
    omniDeskPluginActive: Boolean = true,
    switchCraftPluginActive: Boolean = false,
    nexScorePluginActive: Boolean = false,
): String? {
    val isMinimal = prefs.activePreset.equals("minimal_standalone", ignoreCase = true)
    val hasHub = prefs.launcherAccountBaseUrl.isNotBlank() || prefs.mediaHubBaseUrl.isNotBlank()
    val hasHa = prefs.haUrl.isNotBlank()
    return when (route) {
        DesktopRoute.OMNIDESK -> if (!omniDeskPluginActive || !prefs.omnideskEnabled) "Off" else null
        DesktopRoute.SWITCHCRAFT -> if (!switchCraftPluginActive) "Opt-in" else null
        DesktopRoute.NEXSCORE -> if (!nexScorePluginActive) "Opt-in" else null
        DesktopRoute.GOOGLE_HOME, DesktopRoute.ROUTINES, DesktopRoute.TV_REMOTE ->
            if (!hasHa && isMinimal) "HA" else null
        DesktopRoute.HERMES_CHAT, DesktopRoute.AGENTS ->
            if (!hasHub && !prefs.activePreset.equals("faserf_default", ignoreCase = true)) "Hub" else null
        else -> null
    }
}

@Composable
internal fun desktopNavSections(
    prefs: DesktopPreferences = DesktopPreferences(),
    omniDeskPluginActive: Boolean = true,
    switchCraftPluginActive: Boolean = false,
    nexScorePluginActive: Boolean = false,
): List<FaserfNavSection> {
    @Composable
    fun buildItems(routes: List<DesktopRoute>): List<FaserfNavItem> = routes.mapNotNull { route ->
        val req = routeRequirementHint(route, prefs, omniDeskPluginActive, switchCraftPluginActive, nexScorePluginActive)
        if (req != null && prefs.hideUnavailableFeatures) null else navItemFor(route, req)
    }

    return listOf(
        FaserfNavSection(
            id = "media",
            title = "Media",
            items = buildItems(listOf(DesktopRoute.CINEMA, DesktopRoute.MUSIC, DesktopRoute.VIDEO, DesktopRoute.STREAMING)),
        ),
        FaserfNavSection(
            id = "smarthome",
            title = "Smart Home",
            items = buildItems(listOf(DesktopRoute.GOOGLE_HOME, DesktopRoute.ROUTINES, DesktopRoute.OMNIDESK, DesktopRoute.TV_REMOTE)),
        ),
        FaserfNavSection(
            id = "connectivity",
            title = "Connectivity",
            items = buildItems(listOf(DesktopRoute.PHONE_LINK, DesktopRoute.MESSAGING, DesktopRoute.STORE, DesktopRoute.SWITCHCRAFT, DesktopRoute.NEXSCORE)),
        ),
        FaserfNavSection(
            id = "ai_hub",
            title = "AI & Hub",
            items = buildItems(listOf(DesktopRoute.HUB, DesktopRoute.HERMES_CHAT, DesktopRoute.AGENTS)),
        ),
    ).filter { it.items.isNotEmpty() }
}

@Composable
internal fun DesktopRouteContent(
    state: DesktopUiState,
    controller: DesktopAppController,
    scope: CoroutineScope,
    onOpenSetupWizard: () -> Unit = {},
    remoteAgentState: RemoteAgentPanelState = RemoteAgentPanelState(),
    remoteAgentCallbacks: RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(),
) {
    val pluginStore by controller.pluginHost.state.collectAsState()
    val relayThreads by controller.relayClient.messagingThreads.collectAsState()
    val relayHomeSnapshot by controller.relayClient.googleHomeSnapshot.collectAsState()
    when (state.route) {
        DesktopRoute.CINEMA -> CinemaView(state, controller)
        DesktopRoute.MUSIC -> MusicView(state, controller)
        DesktopRoute.VIDEO -> DesktopVideoView(controller)
        DesktopRoute.PHONE_LINK -> de.faserf.desktop.ui.phonelink.PhoneLinkView(
            client = controller.phoneLink,
            onHandoff = { kind, title, url ->
                controller.openHandoff(
                    de.faserf.cast.handoff.UniversalHandoffPayload(
                        kind = kind,
                        title = title,
                        streamUrl = url,
                        virtualAppId = "phone_link",
                        virtualAppRoute = "phone_link",
                    ),
                )
            },
        )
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
                onHandoff = {
                    controller.openHandoff(
                        de.faserf.cast.handoff.UniversalHandoffPayload(
                            kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                            title = "Streaming Hub",
                            virtualAppId = "streaming",
                            virtualAppRoute = "streaming",
                        ),
                    )
                },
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
                onHandoff = { threadId ->
                    controller.openHandoff(
                        de.faserf.cast.handoff.UniversalHandoffPayload(
                            kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                            title = "Messages",
                            virtualAppId = "messaging",
                            virtualAppRoute = "messaging",
                            virtualAppStateJson = org.json.JSONObject().put("threadId", threadId.orEmpty()).toString(),
                        ),
                    )
                },
            )
        }
        DesktopRoute.GOOGLE_HOME -> DesktopGoogleHomePanel(
            snapshot = relayHomeSnapshot.takeIf { it.structures.isNotEmpty() || it.automations.isNotEmpty() } ?: GoogleHomeSnapshot(),
            onSendCommand = { cmd -> scope.launch { controller.relayClient.sendGoogleHomeCommand(cmd) } },
            onTriggerAutomation = { id -> scope.launch { controller.relayClient.triggerGoogleHomeAutomation(id) } },
            llmConfig = resolveGeminiLlmConfig(controller),
            onHandoff = {
                controller.openHandoff(
                    de.faserf.cast.handoff.UniversalHandoffPayload(
                        kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                        title = "Google Home",
                        virtualAppId = "google_home",
                        virtualAppRoute = "google_home",
                    ),
                )
            },
        )
        DesktopRoute.STORE -> DesktopStoreHubView(controller)
        DesktopRoute.ROUTINES -> RoutineStudioView(controller)
        DesktopRoute.AGENTS -> DesktopAgentsPanel(
            haUrl = state.preferences.haUrl,
            haToken = controller.getSecret("ha_access_token"),
            hubApi = controller.hubApi,
            onHandoff = {
                controller.openHandoff(
                    de.faserf.cast.handoff.UniversalHandoffPayload(
                        kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                        title = "Antigravity",
                        virtualAppId = "agents",
                        virtualAppRoute = "agents",
                    ),
                )
            },
        )
        DesktopRoute.HERMES_CHAT -> DesktopHermesChatView(controller)
        DesktopRoute.OMNIDESK -> {
            if (controller.pluginHost.isPluginActive("omnidesk-peripherals")) {
                OmniDeskAndLightsView(controller)
            } else {
                GlassCard(modifier = androidx.compose.ui.Modifier.padding(24.dp)) {
                    androidx.compose.foundation.layout.Column(
                        modifier = androidx.compose.ui.Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.Text(
                            tr("desk_plugin_omnidesk_disabled"),
                            color = de.faserf.desktop.ui.DesktopColors.TextMuted,
                        )
                        androidx.compose.material3.OutlinedButton(onClick = { controller.navigate(DesktopRoute.STORE) }) {
                            androidx.compose.material3.Text(tr("desk_store_tab_plugins"))
                        }
                    }
                }
            }
        }
        DesktopRoute.SWITCHCRAFT -> {
            if (controller.pluginHost.isPluginActive("switchcraft")) {
                SwitchCraftView(controller)
            } else {
                GlassCard(modifier = androidx.compose.ui.Modifier.padding(24.dp)) {
                    androidx.compose.foundation.layout.Column(
                        modifier = androidx.compose.ui.Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.Text(
                            tr("desk_plugin_switchcraft_disabled"),
                            color = de.faserf.desktop.ui.DesktopColors.TextMuted,
                        )
                        androidx.compose.material3.OutlinedButton(onClick = { controller.navigate(DesktopRoute.STORE) }) {
                            androidx.compose.material3.Text(tr("desk_store_tab_plugins"))
                        }
                    }
                }
            }
        }
        DesktopRoute.NEXSCORE -> NexScoreDesktopView(controller)
        DesktopRoute.TV_REMOTE -> TvRemoteView(state, controller)
        DesktopRoute.HUB -> HermesHubView(controller)
        DesktopRoute.SETTINGS -> SettingsView(
            state = state,
            controller = controller,
            onOpenSetupWizard = onOpenSetupWizard,
            remoteAgentState = remoteAgentState,
            remoteAgentCallbacks = remoteAgentCallbacks,
        )
    }
}

@Composable
internal fun SidebarBrandHeader(expanded: Boolean) {
    val palette = LocalFaserfPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Home,
                contentDescription = "Smart Home Launcher",
                tint = palette.accent,
                modifier = Modifier.size(16.dp),
            )
        }
        if (expanded) {
            Text(
                text = "Smart Home",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FooterNavRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    expanded: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val bg = if (selected) palette.selectedPill else Color.Transparent
    val fg = if (selected) palette.text else palette.textMuted
    FaserfTooltipBox(text = if (expanded) "" else label) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .faserfPointerHand()
                .testTag(tag)
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = if (expanded) 10.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) palette.accent else fg,
                modifier = Modifier.size(20.dp),
            )
            if (expanded) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun navItemFor(route: DesktopRoute, requirementHint: String? = null): FaserfNavItem {
    val icon = when (route) {
        DesktopRoute.CINEMA -> Icons.Default.Movie
        DesktopRoute.MUSIC -> Icons.Default.MusicNote
        DesktopRoute.VIDEO -> Icons.Default.VideoLibrary
        DesktopRoute.PHONE_LINK -> Icons.Default.Smartphone
        DesktopRoute.STREAMING -> Icons.Default.PlayCircle
        DesktopRoute.MESSAGING -> Icons.Default.Chat
        DesktopRoute.GOOGLE_HOME -> Icons.Default.Apps
        DesktopRoute.ROUTINES -> Icons.Default.AutoAwesome
        DesktopRoute.STORE -> Icons.Default.Store
        DesktopRoute.AGENTS -> Icons.Default.SmartToy
        DesktopRoute.HERMES_CHAT -> Icons.Default.Forum
        DesktopRoute.OMNIDESK -> Icons.Default.Lightbulb
        DesktopRoute.SWITCHCRAFT -> Icons.Default.Build
        DesktopRoute.NEXSCORE -> Icons.Default.SportsEsports
        DesktopRoute.TV_REMOTE -> Icons.Default.Tv
        DesktopRoute.HUB -> Icons.Default.Home
        DesktopRoute.SETTINGS -> Icons.Default.Settings
    }
    val baseLabel = routeLabelFor(route)
    val label = if (requirementHint != null) "$baseLabel · $requirementHint" else baseLabel
    return FaserfNavItem(
        id = route.name,
        label = label,
        icon = icon,
        testTag = "route/${route.name.lowercase()}",
    )
}

@Composable
private fun routeLabelFor(route: DesktopRoute): String = when (route) {
    DesktopRoute.CINEMA -> tr("desk_route_cinema")
    DesktopRoute.MUSIC -> tr("desk_route_music")
    DesktopRoute.VIDEO -> tr("desk_route_video")
    DesktopRoute.PHONE_LINK -> "Phone Link"
    DesktopRoute.STREAMING -> tr("desk_route_streaming")
    DesktopRoute.MESSAGING -> tr("desk_route_messaging")
    DesktopRoute.GOOGLE_HOME -> tr("desk_route_google_home")
    DesktopRoute.ROUTINES -> "Routine Studio"
    DesktopRoute.STORE -> tr("desk_route_store")
    DesktopRoute.AGENTS -> tr("desk_route_agents")
    DesktopRoute.HERMES_CHAT -> tr("desk_route_hermes_chat")
    DesktopRoute.OMNIDESK -> tr("desk_route_omnidesk")
    DesktopRoute.SWITCHCRAFT -> tr("desk_route_switchcraft")
    DesktopRoute.NEXSCORE -> tr("desk_route_nexscore")
    DesktopRoute.TV_REMOTE -> tr("desk_route_remote")
    DesktopRoute.HUB -> tr("desk_route_hub")
    DesktopRoute.SETTINGS -> tr("desk_route_settings")
}

@Composable
internal fun QuickSearchDialog(controller: DesktopAppController, onDismiss: () -> Unit) {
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
