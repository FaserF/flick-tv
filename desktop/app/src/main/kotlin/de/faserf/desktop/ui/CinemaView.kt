// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayCircle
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
import de.faserf.desktop.media.FaserfDesktopGlassAmbientStage
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfFloatingDesktopDock
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfNavItem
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

    val dockItems = remember {
        listOf(
            FaserfNavItem(SuperMediaHubTab.FOR_YOU.name, "For You", Icons.Rounded.AutoAwesome),
            FaserfNavItem(SuperMediaHubTab.CINEMA.name, "Cinema", Icons.Rounded.Movie),
            FaserfNavItem(SuperMediaHubTab.VIDEO.name, "Video", Icons.Rounded.PlayCircle),
            FaserfNavItem(SuperMediaHubTab.LIVE_TV.name, "Live TV", Icons.Rounded.LiveTv),
            FaserfNavItem(SuperMediaHubTab.DOWNLOADS.name, "Downloads", Icons.Rounded.Download),
            FaserfNavItem(SuperMediaHubTab.REQUESTS.name, "Seerr", Icons.Rounded.Explore),
            FaserfNavItem(SuperMediaHubTab.WATCH_PARTY.name, "Party", Icons.Rounded.Groups),
        )
    }

    FaserfDesktopGlassAmbientStage(modifier = Modifier.fillMaxSize().testTag("route/cinema")) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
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

        FaserfFloatingDesktopDock(
            items = dockItems,
            selectedId = tab.name,
            onSelect = { nav -> tab = SuperMediaHubTab.entries.firstOrNull { it.name == nav.id } ?: SuperMediaHubTab.FOR_YOU },
        )
    }
    }

    if (showAddServer) {
        CinemaServerAuthDialog(controller = controller, onDismiss = { showAddServer = false })
    }
}
