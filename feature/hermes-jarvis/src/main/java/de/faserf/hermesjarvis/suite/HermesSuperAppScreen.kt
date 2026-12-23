package de.faserf.hermesjarvis.suite

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesMiniAppId
import kotlinx.coroutines.launch

enum class HermesHubTab(val label: String, val icon: ImageVector) {
    Chats("Chats", Icons.AutoMirrored.Filled.Chat),
    Monitor("Monitor", Icons.Default.MonitorHeart),
    Agy("AGY", Icons.Default.AutoAwesome),
    Remote("Remote", Icons.Default.SettingsRemote),
    Automations("Automations", Icons.Default.PlayArrow),
    Suite("Suite (9)", Icons.Default.Apps),
    Settings("Settings", Icons.Default.Settings),
}

/**
 * Adaptive TV + Phone native replacement for Flutter `hermes_super_app` (all 15 mini-apps).
 * Foreground-only `HermesHubClient` keeps background CPU strictly at `0%`.
 */
@Composable
fun HermesSuperAppScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val cfg = configStore.current
    val client = remember(cfg.hermesHubUrl, cfg.hermesToken) {
        HermesHubClient(
            baseUrlProvider = { configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } },
            tokenProvider = { configStore.current.hermesToken },
        )
    }
    val scope = rememberCoroutineScope()
    val entryFocus = remember { FocusRequester() }
    var activeTab by remember { mutableStateOf(HermesHubTab.Chats) }
    var statusText by remember { mutableStateOf("Ready • 15 mini-apps • 0% idle background drain") }

    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC060A11))
            .padding(start = 44.dp, end = 44.dp, top = 84.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Hermes Super App", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(statusText, color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
            Text("${HermesMiniAppId.entries.size} modules", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(HermesHubTab.entries) { idx, tab ->
                val active = tab == activeTab
                Surface(
                    onClick = {
                        if (tab == HermesHubTab.Settings) onOpenSettings() else activeTab = tab
                    },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) FaserfTvTokens.FocusFill else Color(0x55141822),
                        contentColor = if (active) FaserfTvTokens.FocusInverseText else Color.White,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                    border = ClickableSurfaceDefaults.border(
                        focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(tab.icon, tab.label)
                        Text(tab.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        when (activeTab) {
            HermesHubTab.Suite -> HermesDomainSuiteGrid(
                pendingOutbox = client.pendingOfflineCount(),
                onOpenMiniApp = { id ->
                    statusText = "Dispatching ${id.title}..."
                    scope.launch {
                        val resp = client.sendChat("Open summary for ${id.title}", id)
                        statusText = resp?.optString("reply")?.takeIf { it.isNotBlank() }
                            ?: "${id.title}: queued locally (server offline or unconfigured)"
                    }
                },
            )
            else -> HermesPrimaryTabContent(
                tab = activeTab,
                client = client,
                onStatus = { statusText = it },
            )
        }
    }
}
