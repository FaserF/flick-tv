package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute

private data class HubTile(val id: String, val title: String, val subtitle: String, val route: DesktopRoute)

private val CoreSixTiles = listOf(
    HubTile("cinema", "Cinema", "Movies, series, Live TV & Seerr requests", DesktopRoute.CINEMA),
    HubTile("music", "Music", "Spotify, YouTube Music, SoundCloud & Radio", DesktopRoute.MUSIC),
    HubTile("video", "Video", "Subscriptions, feeds & instant search", DesktopRoute.CINEMA),
    HubTile("tv_remote", "TV Remote", "Control Android TVs over LAN/Tailscale", DesktopRoute.TV_REMOTE),
    HubTile("hermes", "Hermes & Rules", "Automations, briefings & fleet status", DesktopRoute.HUB),
    HubTile("settings", "Settings", "Display, HDR, shaders, Cast & updates", DesktopRoute.SETTINGS),
)

/** Virtual Apps hub launcher mirroring the Core-6 ecosystem on Windows Desktop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HermesHubView(controller: DesktopAppController) {
    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        SectionHeader("Smart Home Hub", "Core-6 Virtual Apps & automations")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            for (tile in CoreSixTiles) {
                GlassCard(
                    modifier = Modifier.width(260.dp),
                    onClick = { controller.navigate(tile.route) },
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tile.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Text(tile.subtitle, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                    }
                }
            }
        }
    }
}
