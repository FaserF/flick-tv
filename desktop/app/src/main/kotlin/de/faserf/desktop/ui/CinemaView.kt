// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState

private enum class SuperMediaHubTab(val label: String) {
    FOR_YOU("For You"),
    CINEMA("Cinema"),
    VIDEO("Video"),
    LIVE_TV("Live TV & DVR"),
    DOWNLOADS("Downloads"),
    WATCH_PARTY("Watch Party v2"),
    REQUESTS("Requests"),
}

/**
 * Unified Desktop Super-Media-Hub hosting `For You`, `Cinema` (Movies/Series/Collections/Playlists/Folders),
 * native `Video`, `Live TV & DVR`, `Downloads` (SyncRules), `Watch Party v2`, and `Requests`.
 */
@Composable
fun CinemaView(state: DesktopUiState, controller: DesktopAppController) {
    var tab by remember { mutableStateOf(SuperMediaHubTab.FOR_YOU) }
    var showAddServer by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag("route/cinema"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val defaultCinemaTitle = tr("desk_route_cinema")
        FaserfHeroBanner(
            title = "Super-Media-Hub",
            subtitle = state.vault.activeServer?.let { "${it.name} (${it.kind.wireName.uppercase()}) · Cinema, Video, Live TV & Watch Party" }
                ?: tr("desk_cinema_subtitle"),
            badge = state.vault.activeServer?.kind?.wireName?.uppercase() ?: "MEDIA HUB",
            leadingIcon = Icons.Default.Movie,
            actions = {
                for (srv in state.vault.servers) {
                    ProviderPill(
                        label = srv.name,
                        selected = srv.id == state.vault.activeServer?.id,
                        onClick = { controller.selectActiveServer(srv.id) },
                    )
                }
                OutlinedButton(
                    modifier = Modifier.testTag("action/jellyfin.connect"),
                    onClick = { showAddServer = true },
                ) { Text(tr("desk_add")) }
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
            },
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (t in SuperMediaHubTab.entries) {
                ProviderPill(label = t.label, selected = tab == t, onClick = { tab = t })
            }
        }

        when (tab) {
            SuperMediaHubTab.VIDEO -> DesktopVideoView(controller)
            SuperMediaHubTab.DOWNLOADS -> CinemaDownloadsTab(controller)
            SuperMediaHubTab.WATCH_PARTY -> CinemaWatchPartyTab(state, controller)
            SuperMediaHubTab.REQUESTS -> CinemaSeerrRequestsTab(state, controller)
            SuperMediaHubTab.FOR_YOU, SuperMediaHubTab.CINEMA, SuperMediaHubTab.LIVE_TV -> {
                if (state.vault.servers.isEmpty()) {
                    FaserfEmptyState(
                        icon = Icons.Default.Movie,
                        title = tr("desk_connect_server"),
                        description = tr("desk_cinema_subtitle"),
                        actionLabel = tr("desk_connect"),
                        onAction = { showAddServer = true },
                    )
                } else {
                    when (tab) {
                        SuperMediaHubTab.FOR_YOU -> CinemaDiscoverTab(state, controller)
                        SuperMediaHubTab.CINEMA -> CinemaLibraryTab(state, controller)
                        SuperMediaHubTab.LIVE_TV -> CinemaLiveTvEpgTab(state, controller)
                        else -> Unit
                    }
                }
            }
        }
    }

    if (showAddServer) {
        CinemaServerAuthDialog(controller = controller, onDismiss = { showAddServer = false })
    }
}
