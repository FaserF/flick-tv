// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState

private enum class CinemaTab(val labelKey: String) {
    DISCOVER("desk_cinema_tab_discover"),
    LIBRARIES("desk_cinema_tab_libraries"),
    LIVE_TV("desk_cinema_tab_live_tv"),
    REQUESTS("desk_cinema_tab_requests"),
    DOWNLOADS("desk_cinema_tab_downloads"),
    SEARCH("desk_cinema_tab_search"),
}

/** Cinema Super-App view delegating to cohesive sub-tabs with full Jellyfin & Emby parity. */
@Composable
fun CinemaView(state: DesktopUiState, controller: DesktopAppController) {
    var tab by remember { mutableStateOf(CinemaTab.DISCOVER) }
    var showAddServer by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp).testTag("route/cinema"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = tr("desk_route_cinema"),
                subtitle = state.vault.activeServer?.let { "${it.name} (${it.kind.wireName.uppercase()})" }
                    ?: tr("desk_cinema_subtitle"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (srv in state.vault.servers) {
                    ProviderPill(
                        label = srv.name,
                        selected = srv.id == state.vault.activeServer?.id,
                        onClick = { controller.selectActiveServer(srv.id) },
                    )
                }
                OutlinedButton(modifier = Modifier.testTag("action/jellyfin.connect"), onClick = { showAddServer = true }) { Text(tr("desk_add")) }
                val defaultCinemaTitle = tr("desk_route_cinema")
                de.faserf.desktop.ui.handoff.HandoffActionButton(
                    onClick = {
                        controller.openHandoff(
                            de.faserf.cast.handoff.UniversalHandoffPayload(
                                kind = de.faserf.cast.handoff.HandoffContentKind.CINEMA_VIDEO,
                                title = state.playback?.title ?: defaultCinemaTitle,
                                streamUrl = state.playback?.streamUrl.orEmpty(),
                                positionMs = ((state.playback?.positionSeconds ?: 0.0) * 1000.0).toLong(),
                            ),
                        )
                    },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in CinemaTab.entries) {
                ProviderPill(label = tr(t.labelKey), selected = tab == t, onClick = { tab = t })
            }
        }

        if (state.vault.servers.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("desk_connect_server"), color = DesktopColors.TextPrimary)
                    Button(onClick = { showAddServer = true }) { Text(tr("desk_connect")) }
                }
            }
        }

        when (tab) {
            CinemaTab.DISCOVER, CinemaTab.LIBRARIES -> CinemaDiscoverTab(state, controller)
            CinemaTab.LIVE_TV -> CinemaLiveTvEpgTab(state, controller)
            CinemaTab.REQUESTS -> CinemaSeerrRequestsTab(state, controller)
            CinemaTab.DOWNLOADS -> CinemaDownloadsTab(controller)
            CinemaTab.SEARCH -> CinemaSearchTab(state, controller)
        }
    }

    if (showAddServer) {
        CinemaServerAuthDialog(controller = controller, onDismiss = { showAddServer = false })
    }
}
