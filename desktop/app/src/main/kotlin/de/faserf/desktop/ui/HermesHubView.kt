// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.ui.miniapps.MiniAppAutomationsPanel
import de.faserf.desktop.ui.miniapps.MiniAppCodingFleetPanel
import de.faserf.desktop.ui.miniapps.MiniAppFinancePanel
import de.faserf.desktop.ui.miniapps.MiniAppGameSeerrPanel
import de.faserf.desktop.ui.miniapps.MiniAppKnowledgePanel
import de.faserf.desktop.ui.miniapps.MiniAppMonitorPanel
import de.faserf.desktop.ui.miniapps.MiniAppNewsPanel
import de.faserf.desktop.ui.miniapps.MiniAppShopStudioPanel
import de.faserf.desktop.ui.miniapps.MiniAppSmartHomePanel
import de.faserf.desktop.ui.miniapps.MiniAppTeamAgoraPanel

private data class MiniAppTile(
    val id: String,
    val title: String,
    val subtitle: String,
    val directRoute: DesktopRoute? = null,
)

/** All 14 former Jarvis Mini-Apps + OmniDesk & ecosystem surfaces on Windows Desktop. */
private val AllMiniApps = listOf(
    MiniAppTile("chats", "Chats", "Main & specialist Telegram threads", DesktopRoute.HERMES_CHAT),
    MiniAppTile("monitor", "Monitor & Cron", "Live services, watchdogs & scheduled jobs"),
    MiniAppTile("remote_devices", "Remote & Phone Link", "Notifications, SMS, calls, photos, files & screen", DesktopRoute.PHONE_LINK),
    MiniAppTile("agy_headless", "Antigravity", "Unified sessions, fleet quotas & Code Agents", DesktopRoute.AGENTS),
    MiniAppTile("automations", "Routine Studio", "Cross-device rules, scenes, Hermes AI & triggers", DesktopRoute.ROUTINES),
    MiniAppTile("briefings_news", "News & Briefings", "Personalized reader & daily briefing"),
    MiniAppTile("central_settings", "Settings & Pairing", "Devices, pairing, themes & updates", DesktopRoute.SETTINGS),
    MiniAppTile("smart_home_media", "Home & Media", "HA rooms, entity toggles & timers"),
    MiniAppTile("coding_fleet", "Code Agents", "Opens unified Antigravity app (Paseo)", DesktopRoute.AGENTS),
    MiniAppTile("team_agora", "Team Agora", "Specialists, Kanban board & motions"),
    MiniAppTile("knowledge_memory", "Knowledge & Memory", "Hybrid RAG search & action receipts"),
    MiniAppTile("finance", "Wealth & Finance", "Net worth, cashflow & bank sync"),
    MiniAppTile("shop_studio", "Shop Studio", "Digital product drafts & publishing"),
    MiniAppTile("game_seerr", "GameSeerr", "PC/Switch discovery & requests"),
    MiniAppTile("omnidesk", "OmniDesk", "8000 Hz keyboard, Ambilight & Desk Glow", DesktopRoute.OMNIDESK),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HermesHubView(controller: DesktopAppController) {
    var activeMiniApp by remember { mutableStateOf<String?>(null) }

    if (activeMiniApp != null) {
        val current = AllMiniApps.firstOrNull { it.id == activeMiniApp }
        Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionHeader(current?.title ?: activeMiniApp!!, current?.subtitle.orEmpty())
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { activeMiniApp = null }) { Text(tr("desk_pl_back_to_hub")) }
            }
            when (activeMiniApp) {
                "monitor" -> MiniAppMonitorPanel(controller.hubApi)
                "automations" -> MiniAppAutomationsPanel(controller.hubApi)
                "briefings_news" -> MiniAppNewsPanel(controller.hubApi)
                "smart_home_media" -> MiniAppSmartHomePanel(controller.hubApi)
                "coding_fleet" -> MiniAppCodingFleetPanel(controller.hubApi)
                "team_agora" -> MiniAppTeamAgoraPanel(controller.hubApi)
                "knowledge_memory" -> MiniAppKnowledgePanel(controller.hubApi)
                "finance" -> MiniAppFinancePanel(controller.hubApi)
                "shop_studio" -> MiniAppShopStudioPanel(controller.hubApi)
                "game_seerr" -> MiniAppGameSeerrPanel(controller.hubApi)
            }
        }
        return
    }

    FaserfScrollableColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
    ) {
        SectionHeader("Super-App Hub", "Unified mini-apps, Phone Link & OmniDesk")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            for (tile in AllMiniApps) {
                FaserfContextMenuArea(
                    items = {
                        desktopContextMenuItems(
                            copyLabel = "Copy Name",
                            copyText = tile.title,
                            openLabel = "Open",
                            onOpen = {
                                if (tile.directRoute != null) controller.navigate(tile.directRoute)
                                else activeMiniApp = tile.id
                            },
                        )
                    },
                ) {
                    GlassCard(
                        modifier = Modifier.width(250.dp),
                        onClick = {
                            if (tile.directRoute != null) controller.navigate(tile.directRoute)
                            else activeMiniApp = tile.id
                        },
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tile.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                            Text(tile.subtitle, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                        }
                    }
                }
            }
        }
    }
}
