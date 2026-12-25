// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.googlehome.GeminiLlmConfig
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.streaming.StreamingConfig
import kotlinx.coroutines.launch

/** Resolves [GeminiLlmConfig] from saved `google-home` plugin options and DPAPI secret vault. */
fun resolveGeminiLlmConfig(controller: DesktopAppController): GeminiLlmConfig {
    val opts = controller.pluginHost.state.value.configs["google-home"]?.options.orEmpty()
    val apiKey = controller.pluginHost.getPluginSecret("google-home", "gemini_api_key")
        .ifBlank { controller.getSecret("gemini_api_key") }
    val model = (opts["gemini_model"] as? String)?.trim().orEmpty().ifEmpty { "auto/fast" }
    val endpoint = (opts["gemini_endpoint"] as? String)?.trim().orEmpty()
    return GeminiLlmConfig(
        endpointUrl = endpoint,
        apiKey = apiKey,
        model = model,
    )
}

/**
 * Host switcher exposing the built-in Desktop plugin panels wired to live [DesktopRelayClient]:
 * Streaming, Messaging, App Store, Google Home, and Agents.
 */
@Composable
fun DesktopPluginHubsView(
    controller: DesktopAppController,
    modifier: Modifier = Modifier,
) {
    val store by controller.pluginHost.state.collectAsState()
    val threads by controller.relayClient.messagingThreads.collectAsState()
    val homeSnapshot by controller.relayClient.googleHomeSnapshot.collectAsState()
    val transport by controller.relayClient.transportStatus.collectAsState()
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    val scope = rememberCoroutineScope()
    var activeHub by remember { mutableStateOf("streaming") }

    val streamingCfg = remember(store.configs["streaming-hub"]) {
        val opts = store.configs["streaming-hub"]?.options.orEmpty()
        StreamingConfig(
            enabled = store.configs["streaming-hub"]?.enabled ?: true,
            enableDisneyPlus = opts["enable_disney_plus"] as? Boolean ?: true,
            enablePrimeVideo = opts["enable_prime_video"] as? Boolean ?: true,
            enableNetflix = opts["enable_netflix"] as? Boolean ?: true,
            regionCode = (opts["region_code"] as? String)?.trim().orEmpty().ifEmpty { "DE" },
            useSeerrProxy = opts["use_seerr_proxy"] as? Boolean ?: true,
            enableTvContract = false,
            tmdbApiToken = controller.pluginHost.getPluginSecret("streaming-hub", "tmdb_api_token"),
        )
    }

    val messagingRelayEnabled = store.configs["messaging-hub"]?.options?.get("enable_cross_device_relay") as? Boolean ?: true
    val appStoreWingetEnabled = store.configs["app-store"]?.options?.get("enable_winget_desktop") as? Boolean ?: true
    val tabs = listOf(
        "streaming" to tr("desk_route_streaming"),
        "messaging" to tr("desk_route_messaging"),
        "appstore" to tr("desk_app_store_title"),
        "googlehome" to tr("desk_route_google_home"),
        "agents" to tr("desk_route_agents"),
    )

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, label) in tabs) {
                ProviderPill(label = label, selected = activeHub == id, onClick = { activeHub = id })
            }
            Text(
                text = tr("desk_relay_transport", transport.name),
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(520.dp)) {
            when (activeHub) {
                "streaming" -> DesktopStreamingPanel(config = streamingCfg)
                "messaging" -> DesktopMessagingPanel(
                    threads = threads,
                    isRelayEnabled = messagingRelayEnabled,
                    onSendReply = { id, text ->
                        val app = threads.firstOrNull { it.threadId == id }?.app ?: MessengerApp.WHATSAPP
                        scope.launch { controller.relayClient.sendMessagingReply(id, app, text) }
                    },
                    onMarkRead = { id ->
                        val app = threads.firstOrNull { it.threadId == id }?.app ?: MessengerApp.WHATSAPP
                        scope.launch { controller.relayClient.sendMessagingMarkRead(id, app) }
                    },
                )
                "appstore" -> DesktopAppStorePanel(
                    enableWinget = appStoreWingetEnabled,
                    pairedDevices = pairedPeers.map { it.peerId to it.peerName },
                    onSendRemoteInstall = { target, payload -> controller.relayClient.sendRemoteInstall(target, payload) },
                )
                "googlehome" -> DesktopGoogleHomePanel(
                    snapshot = homeSnapshot,
                    onSendCommand = { cmd -> scope.launch { controller.relayClient.sendGoogleHomeCommand(cmd) } },
                    onTriggerAutomation = { id -> scope.launch { controller.relayClient.triggerGoogleHomeAutomation(id) } },
                    llmConfig = resolveGeminiLlmConfig(controller),
                )
                "agents" -> DesktopAgentsPanel(
                    haUrl = controller.state.value.preferences.haUrl,
                    haToken = controller.getSecret("ha_access_token"),
                    hubApi = controller.hubApi,
                )
            }
        }
    }
}
