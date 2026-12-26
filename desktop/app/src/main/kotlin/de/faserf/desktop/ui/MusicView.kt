// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.media.FaserfDesktopGlassAmbientStage
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfDesktopDockOrb
import de.faserf.desktop.shell.FaserfFloatingDesktopDock
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfNavItem
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopMusicProvider
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.music.MusicDiscoverPanel
import de.faserf.desktop.ui.music.MusicLibraryPanel
import de.faserf.desktop.ui.music.MusicPodcastsPanel
import de.faserf.desktop.ui.music.MusicRadioPanel
import de.faserf.desktop.ui.music.MusicRadioTunerPanel
import de.faserf.desktop.ui.music.MusicRightDockPanel
import de.faserf.desktop.ui.music.MusicSamplesPanel
import de.faserf.desktop.ui.music.MusicStatsReplayDialog
import de.faserf.desktop.ui.music.MusicTogetherPanel
import de.faserf.desktop.ui.music.MusicVaultPanel
import kotlinx.coroutines.launch

private enum class MusicMainTab(val label: String) {
    DISCOVER("Discover"),
    SAMPLES("Samples"),
    LIBRARY("Library"),
    RADIO("Live Radio"),
    PODCASTS("Podcasts"),
    TOGETHER("Together"),
    VAULT("Provider Vault"),
}

/**
 * Full Companion Desktop Music view with Discover + AI Moods, Library (Playlists/Albums/Artists/Liked/Downloads/Local Folders),
 * Live Radio, Together Room, Provider Vault, Karaoke Lyrics (Word-by-word + Romanization + Translation + Genius Meaning),
 * Audio Lab DSP (10-band EQ + 24 FX scenes + LUFS + AutoMix), Listening Stats/Replay, and 1-tap Audio ↔ Video switch.
 */
@Composable
fun MusicView(state: DesktopUiState, controller: DesktopAppController) {
    val musicCtl = controller.musicController
    val musicState by musicCtl.state.collectAsState()
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(MusicMainTab.DISCOVER) }
    var query by remember(state.searchQuery) { mutableStateOf(state.searchQuery) }
    val positionMs = (musicState.positionSec * 1000.0).toLong()

    val dockItems = remember {
        listOf(
            FaserfNavItem(MusicMainTab.DISCOVER.name, MusicMainTab.DISCOVER.label, Icons.Rounded.Explore),
            FaserfNavItem(MusicMainTab.SAMPLES.name, MusicMainTab.SAMPLES.label, Icons.Rounded.PlayCircle),
            FaserfNavItem(MusicMainTab.LIBRARY.name, MusicMainTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
            FaserfNavItem(MusicMainTab.RADIO.name, MusicMainTab.RADIO.label, Icons.Rounded.Radio),
            FaserfNavItem(MusicMainTab.PODCASTS.name, MusicMainTab.PODCASTS.label, Icons.Rounded.Podcasts),
            FaserfNavItem(MusicMainTab.TOGETHER.name, MusicMainTab.TOGETHER.label, Icons.Rounded.Groups),
            FaserfNavItem(MusicMainTab.VAULT.name, MusicMainTab.VAULT.label, Icons.Rounded.Key),
        )
    }

    FaserfDesktopGlassAmbientStage(modifier = Modifier.fillMaxSize().testTag("route/music")) {
    Column(
        modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val meshDevices by controller.deviceMeshManager.devices.collectAsState()
        val selectedConnectId by controller.deviceMeshManager.activeConnectTargetId.collectAsState()
        val remotePlayback by controller.deviceMeshManager.activePlayback.collectAsState()
        val activeSession by controller.sharedSessionHost.activeSession.collectAsState()
        val sessionDialogOpen by controller.sharedSessionHost.createDialogOpen.collectAsState()
        activeSession?.let { sess ->
            de.faserf.desktop.shell.DesktopActiveSessionBanner(
                state = sess,
                shareUrl = controller.sharedSessionHost.shareUrlFor(sess),
                onCopyLink = { url -> controller.clipboardSync.applyRemoteText(url, "session") },
                onApproveGuest = { gid -> scope.launch { controller.sharedSessionHost.approveGuest(sess.sessionId, gid) } },
                onKickGuest = { gid -> scope.launch { controller.sharedSessionHost.kickGuest(sess.sessionId, gid) } },
                onRotateLink = { scope.launch { controller.sharedSessionHost.rotateLink(sess.sessionId) } },
                onEndSession = { scope.launch { controller.sharedSessionHost.endSession(sess.sessionId) } },
            )
        }
        if (sessionDialogOpen) {
            de.faserf.desktop.shell.DesktopCreateSessionDialog(
                initialTitle = musicState.currentTrack?.let { "${it.title} Jam" } ?: "Music Jam",
                onDismiss = controller.sharedSessionHost::closeCreateDialog,
                onCreate = { title, cfg, pw ->
                    scope.launch { controller.sharedSessionHost.createSession(title, cfg, pw) }
                },
            )
        }
        if (meshDevices.isNotEmpty()) {
            de.faserf.desktop.shell.DesktopMeshDeviceStrip(
                devices = meshDevices,
                selectedDeviceId = selectedConnectId,
                onSelectDevice = { dev ->
                    controller.deviceMeshManager.selectConnectTarget(if (dev.isLocal) null else dev.deviceId)
                },
            )
            de.faserf.desktop.shell.DesktopContinueHereBar(
                devices = meshDevices,
                onPullHere = { dev ->
                    scope.launch {
                        controller.deviceMeshManager.pullFromDevice(dev.deviceId).getOrNull()?.let { env ->
                            controller.deviceMeshBridge.executeIncomingHandoff(env)
                        }
                    }
                },
            )
            val remoteTarget = meshDevices.firstOrNull { !it.isLocal && it.deviceId == selectedConnectId }
            val pb = remotePlayback
            if (remoteTarget != null && pb != null) {
                de.faserf.desktop.shell.DesktopMeshConnectMiniBar(
                    targetDevice = remoteTarget,
                    playback = pb,
                    onCommand = { action, num, boolVal, strVal ->
                        scope.launch {
                            controller.deviceMeshManager.sendConnectCommand(
                                de.faserf.mesh.MeshConnectCommand(
                                    targetDeviceId = remoteTarget.deviceId,
                                    action = action,
                                    numberValue = num,
                                    boolValue = boolVal,
                                    stringValue = strVal,
                                ),
                            )
                        }
                    },
                    onTransferHere = {
                        scope.launch {
                            controller.deviceMeshManager.pullFromDevice(remoteTarget.deviceId).getOrNull()?.let { env ->
                                controller.deviceMeshBridge.executeIncomingHandoff(env)
                                controller.deviceMeshManager.selectConnectTarget(null)
                            }
                        }
                    },
                )
            }
        }
        FaserfContextMenuArea(
            items = {
                val track = musicState.currentTrack
                desktopContextMenuItems(
                    copyLabel = if (track != null) "Copy Track Info" else null,
                    copyText = track?.let { "${it.title} — ${it.artist}" },
                    refreshLabel = if (query.isNotBlank()) "Refresh Search" else null,
                    onRefresh = if (query.isNotBlank()) ({ controller.searchMusic(query) }) else null,
                )
            },
        ) {
            FaserfHeroBanner(
            title = tr("desk_route_music"),
            subtitle = musicState.currentTrack?.let { "${it.title} — ${it.artist} · Deck ${musicState.activeDeck}" }
                ?: tr("desk_music_subtitle"),
            badge = state.selectedMusicProvider.label,
            leadingIcon = Icons.Default.MusicNote,
            actions = {
                if (state.musicSkipSegments.isNotEmpty()) {
                    Text(
                        tr("desk_sponsorblock_active", state.musicSkipSegments.size),
                        color = palette.success,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (musicState.currentTrack != null) {
                    FaserfTooltipBox(text = "Switch current track to video playback") {
                        OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = musicCtl::switchCurrentToVideo) {
                            Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Watch Video")
                        }
                    }
                }
                FaserfTooltipBox(text = "Open 30-day listening stats & replay") {
                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = {
                        musicCtl.setStatsModalOpen(true)
                        scope.launch {
                            musicCtl.refreshStats(state.preferences.mediaHubBaseUrl, "30d", controller.getSecret("launcher_bearer_token"))
                        }
                    }) {
                        Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stats")
                    }
                }
                FaserfTooltipBox(text = "Toggle 10-band EQ & Audio Lab DSP") {
                    OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { musicCtl.setAudioLabOpen(!musicState.audioLabOpen) }) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Audio Lab")
                    }
                }
                FaserfTooltipBox(text = "Start a shareable Music Jam session via expiring link") {
                    Button(modifier = Modifier.faserfPointerHand(), onClick = controller.sharedSessionHost::openCreateDialog) {
                        Icon(Icons.Rounded.Groups, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Start Session")
                    }
                }
                if (musicState.pendingOutbox.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            musicCtl.flushOutbox(state.preferences.mediaHubBaseUrl, controller.getSecret("launcher_bearer_token"))
                        }
                    }) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sync (${musicState.pendingOutbox.size})")
                    }
                }
                OutlinedButton(
                    modifier = Modifier.testTag("action/cast.start"),
                    onClick = controller::castCurrentMusicQueue,
                ) { Text(tr("desk_cast_queue")) }
                de.faserf.desktop.ui.handoff.HandoffActionButton(
                    onClick = {
                        val active = state.activeTrack
                        val queue = state.musicQueue.ifEmpty { listOfNotNull(active) }
                        controller.openHandoff(
                            de.faserf.cast.handoff.UniversalHandoffPayload(
                                kind = de.faserf.cast.handoff.HandoffContentKind.MUSIC_AUDIO,
                                title = active?.title ?: musicState.currentTrack?.title ?: "Desktop Queue",
                                subtitle = active?.artist ?: musicState.currentTrack?.artist.orEmpty(),
                                streamUrl = active?.let { controller.musicApi.resolveStreamUrl(state.preferences.mediaHubBaseUrl, it) }
                                    ?: musicState.currentTrack?.streamUrl.orEmpty(),
                                trackIds = queue.map { it.id },
                                positionMs = positionMs,
                                provider = active?.provider?.wire ?: musicState.currentTrack?.provider,
                            ),
                        )
                    },
                )
            },
        )
        }

        if (activeTab == MusicMainTab.DISCOVER) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (provider in DesktopMusicProvider.entries) {
                    ProviderPill(provider.label, state.selectedMusicProvider == provider) {
                        controller.selectMusicProvider(provider)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(tr("desk_search_music_hint")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    modifier = Modifier.testTag("action/music.search"),
                    onClick = { controller.searchMusic(query) },
                ) { Text(tr("desk_search")) }
            }
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(modifier = Modifier.weight(0.58f).fillMaxSize()) {
                when (activeTab) {
                    MusicMainTab.DISCOVER -> MusicDiscoverPanel(state, musicState, controller, musicCtl)
                    MusicMainTab.SAMPLES -> MusicSamplesPanel(state.preferences.mediaHubBaseUrl, musicCtl)
                    MusicMainTab.LIBRARY -> MusicLibraryPanel(state, musicState, controller, musicCtl)
                    MusicMainTab.RADIO -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MusicRadioTunerPanel(state.preferences.mediaHubBaseUrl, musicCtl)
                        MusicRadioPanel(musicState, musicCtl)
                    }
                    MusicMainTab.PODCASTS -> MusicPodcastsPanel(state.preferences.mediaHubBaseUrl, musicCtl)
                    MusicMainTab.TOGETHER -> MusicTogetherPanel(state, musicState, musicCtl)
                    MusicMainTab.VAULT -> MusicVaultPanel(state, controller)
                }
            }

            MusicRightDockPanel(
                state = state,
                musicState = musicState,
                controller = controller,
                musicCtl = musicCtl,
                positionMs = positionMs,
                modifier = Modifier.weight(0.42f).fillMaxSize(),
            )
        }

        FaserfFloatingDesktopDock(
            items = dockItems,
            selectedId = activeTab.name,
            onSelect = { nav -> activeTab = MusicMainTab.entries.firstOrNull { it.name == nav.id } ?: MusicMainTab.DISCOVER },
            trailingOrb = FaserfDesktopDockOrb(
                icon = Icons.Rounded.Search,
                contentDescription = tr("desk_search"),
                selected = activeTab == MusicMainTab.DISCOVER && query.isNotBlank(),
                onClick = { activeTab = MusicMainTab.DISCOVER },
            ),
        )
    }
    }

    if (musicState.statsModalOpen) {
        MusicStatsReplayDialog(
            stats = musicState.statsSummary,
            onChangeRange = { range ->
                scope.launch {
                    musicCtl.refreshStats(state.preferences.mediaHubBaseUrl, range, controller.getSecret("launcher_bearer_token"))
                }
            },
            onDismiss = { musicCtl.setStatsModalOpen(false) },
        )
    }
}
