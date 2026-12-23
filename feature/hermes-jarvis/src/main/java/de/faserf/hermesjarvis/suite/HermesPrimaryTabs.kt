package de.faserf.hermesjarvis.suite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesMiniAppId
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun HermesPrimaryTabContent(
    tab: HermesHubTab,
    client: HermesHubClient,
    onStatus: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val actions: List<Pair<String, String>> = when (tab) {
        HermesHubTab.Chats -> listOf(
            "Evening Briefing" to "Give me a concise evening briefing across Home Assistant and fleet.",
            "Energy Summary" to "Summarize today's solar and household power usage.",
            "Pending PRs" to "List open pull requests needing review across my repos.",
        )
        HermesHubTab.Monitor -> listOf(
            "Fleet Status" to "fleet_status",
            "Flush Outbox" to "flush_outbox",
        )
        HermesHubTab.Agy -> listOf(
            "List AGY Tasks" to "List active Antigravity headless tasks and status.",
            "Dispatch Verification" to "Summarize last CI verification status across active repos.",
        )
        HermesHubTab.Remote -> listOf(
            "Play / Pause TV" to "Toggle media playback on the paired Living Room TV.",
            "Start Screensaver" to "Activate ambient screensaver on the paired TV.",
        )
        HermesHubTab.Automations -> listOf(
            "Good Night Scene" to "Run the Good Night Home Assistant routine.",
            "Movie Mode" to "Dim living room lights for movie playback.",
        )
        else -> emptyList()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(tab.label, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            actions.forEach { (title, prompt) ->
                Surface(
                    onClick = {
                        scope.launch {
                            when (prompt) {
                                "fleet_status" -> {
                                    val st = client.fetchFleetStatus()
                                    onStatus(st?.toString()?.take(180) ?: "Fleet offline — check Hermes Hub URL")
                                }
                                "flush_outbox" -> {
                                    val sent = client.flushOutbox()
                                    onStatus("Flushed $sent queued offline command(s)")
                                }
                                else -> {
                                    val app = runCatching { HermesMiniAppId.valueOf(tab.name.uppercase()) }
                                        .getOrDefault(HermesMiniAppId.CHATS)
                                    val resp = client.sendChat(prompt, app) ?: JSONObject()
                                    onStatus(resp.optString("reply").ifBlank { "$title sent (or queued offline)" })
                                }
                            }
                        }
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x88141822),
                        contentColor = Color.White,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                ) {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(tab.label, fontSize = 11.sp, color = Color(0xAA94A3B8))
                    }
                }
            }
        }
    }
}
