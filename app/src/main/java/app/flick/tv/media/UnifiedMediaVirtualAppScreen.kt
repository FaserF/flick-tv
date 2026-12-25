// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.ui.CinemaCastSheet
import de.faserf.cinema.ui.CinemaDetailScreen
import de.faserf.cinema.ui.CrossServerSearchScreen
import de.faserf.cinema.ui.DiscoverTab
import de.faserf.cinema.ui.ExploreRequestsTab
import de.faserf.cinema.ui.LibraryBrowseTab
import de.faserf.cinema.ui.LiveTvEpgTab
import de.faserf.cinema.ui.OfflineDownloadsTab
import de.faserf.cinema.ui.ServerVaultWizard
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.videohub.ui.NativeVideoHubScreen

enum class UnifiedMediaTab(val id: String) {
    DISCOVER("discover"),
    CINEMA("cinema"),
    VIDEOS("videos"),
    LIVE_OFFLINE("live_offline");

    companion object {
        fun fromRaw(raw: String?): UnifiedMediaTab = when (raw?.trim()?.lowercase()) {
            "cinema", "library", "libraries", "movies" -> CINEMA
            "video", "videos", "youtube" -> VIDEOS
            "live", "live_tv", "downloads", "offline", "live_offline" -> LIVE_OFFLINE
            else -> DISCOVER
        }
    }
}

/**
 * Specialized `Media` Virtual App built on the shared [FaserfMediaShell] foundation
 * (same chrome, navigation, and source-picker system as `Music`).
 * Unifies Cinema/Jellyfin, Video/YouTube, Live TV, Streaming Watchlist, and Offline Downloads.
 */
@Composable
fun UnifiedMediaVirtualAppScreen(
    ecosystem: FaserfEcosystemHost,
    isTv: Boolean,
    initialTab: String? = null,
    initialItemId: String? = null,
    initialServerId: String? = null,
    initialVideoId: String? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val coordinator = ecosystem.cinemaCoordinator
    val offlineStore = ecosystem.cinemaOfflineStore
    val vault by coordinator.vaultManager.vault.collectAsState()
    val castState by coordinator.castSender.sessionState.collectAsState()

    var activeTab by remember(initialTab, initialVideoId, initialItemId) {
        mutableStateOf(
            when {
                !initialVideoId.isNullOrBlank() -> UnifiedMediaTab.VIDEOS
                !initialItemId.isNullOrBlank() -> UnifiedMediaTab.CINEMA
                else -> UnifiedMediaTab.fromRaw(initialTab)
            },
        )
    }
    var cinemaSubMode by remember { mutableStateOf("library") }
    var liveOfflineMode by remember { mutableStateOf("live") }
    var showSearch by remember { mutableStateOf(false) }
    var selectedItem by remember { mutableStateOf<MediaItem?>(null) }
    var showVaultWizard by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        coordinator.vaultManager.syncFromEcosystemConfig()
        coordinator.vaultManager.ensureAllUserIdsResolved()
    }
    LaunchedEffect(initialItemId, initialServerId, vault.activeServerId) {
        if (initialItemId.isNullOrBlank()) return@LaunchedEffect
        val srv = coordinator.vaultManager.ensureUserIdResolved(initialServerId)
        val client = srv?.let(coordinator.vaultManager::clientFor)
            ?: coordinator.vaultManager.clientForServerId(initialServerId)
            ?: return@LaunchedEffect
        runCatching { client.browse.getItemDetails(initialItemId) }.onSuccess { selectedItem = it }
    }

    BackHandler {
        when {
            showCastSheet -> showCastSheet = false
            showVaultWizard -> showVaultWizard = false
            selectedItem != null -> selectedItem = null
            showSearch -> showSearch = false
            activeTab != UnifiedMediaTab.DISCOVER -> activeTab = UnifiedMediaTab.DISCOVER
            else -> onBack()
        }
    }

    val launchItem: (MediaItem, String?, Long, Boolean) -> Unit = { target, sourceId, startMs, forceExt ->
        val srvJson = coordinator.vaultManager.vault.value.findById(target.serverId)?.toJson()?.toString()
        val cfgJson = coordinator.settingsStore.current.exportJson(0)
        context.startActivity(
            CinemaPlayerIntentBuilder.playItem(
                context = context,
                serverId = target.serverId,
                itemId = target.id,
                title = target.name,
                mediaSourceId = sourceId,
                startMs = startMs,
                serverSnapshotJson = srvJson,
                settingsSnapshotJson = cfgJson,
                forceExternal = forceExt,
            ),
        )
    }
    val launchChannel: (String, String, String) -> Unit = { serverId, channelId, title ->
        val srvJson = coordinator.vaultManager.vault.value.findById(serverId)?.toJson()?.toString()
        val cfgJson = coordinator.settingsStore.current.exportJson(0)
        context.startActivity(
            CinemaPlayerIntentBuilder.playLiveChannel(
                context = context,
                serverId = serverId,
                channelId = channelId,
                title = title,
                serverSnapshotJson = srvJson,
                settingsSnapshotJson = cfgJson,
            ),
        )
    }

    if (selectedItem != null) {
        CinemaDetailScreen(
            item = selectedItem!!,
            coordinator = coordinator,
            offlineStore = offlineStore,
            onPlay = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, false) },
            onPlayExternally = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, true) },
            onOpenCast = { showCastSheet = true },
            onBack = { selectedItem = null },
        )
        return
    }

    val serverSources = remember(vault.servers) {
        buildList {
            vault.servers.forEach { srv ->
                add(MediaSourceOption(id = srv.id, label = srv.name, subtitle = srv.preferredUrl ?: srv.normalizedBaseUrls.firstOrNull().orEmpty(), accentColor = Color(0xFF818CF8)))
            }
            add(MediaSourceOption(id = "_manage_servers", label = "Manage servers…", subtitle = "Add Jellyfin / Emby or configure sources", accentColor = Color(0xFFA78BFA)))
        }
    }
    val tabs = listOf(
        FaserfVirtualTab(UnifiedMediaTab.DISCOVER.id, stringResource(R.string.media_tab_discover), Icons.Rounded.Explore),
        FaserfVirtualTab(UnifiedMediaTab.CINEMA.id, stringResource(R.string.media_tab_library), Icons.Rounded.Movie),
        FaserfVirtualTab(UnifiedMediaTab.VIDEOS.id, stringResource(R.string.media_tab_videos), Icons.Rounded.PlayCircle),
        FaserfVirtualTab(UnifiedMediaTab.LIVE_OFFLINE.id, stringResource(R.string.media_tab_live_offline), Icons.Rounded.LiveTv),
    )
    val castConnected = castState is CastSessionState.Connected

    FaserfMediaShell(
        title = "Media",
        accentColor = Color(0xFF818CF8),
        isTv = isTv,
        onBack = { if (showSearch) showSearch = false else onBack() },
        tabs = tabs,
        selectedTabId = activeTab.id,
        onSelectTab = { id ->
            showSearch = false
            activeTab = UnifiedMediaTab.fromRaw(id)
        },
        sources = if (vault.servers.isNotEmpty()) serverSources else emptyList(),
        selectedSourceId = vault.activeServerId,
        onSelectSource = { sid ->
            if (sid == "_manage_servers") showVaultWizard = true
            else coordinator.vaultManager.selectActiveServer(sid)
        },
        sourceSheetTitle = "Media server",
        actions = {
            IconButton(onClick = { showSearch = !showSearch }) {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = { showCastSheet = true }) {
                Icon(
                    imageVector = if (castConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                    contentDescription = "Cast",
                    tint = if (castConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        },
        overflowMenuContent = { dismiss ->
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.Storage, null) },
                text = { Text("Servers & Vault") },
                onClick = { dismiss(); showVaultWizard = true },
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null) },
                text = { Text("Requests (Seerr)") },
                onClick = {
                    dismiss()
                    activeTab = UnifiedMediaTab.CINEMA
                    cinemaSubMode = "explore"
                },
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Rounded.Download, null) },
                text = { Text(stringResource(R.string.media_downloads)) },
                onClick = {
                    dismiss()
                    activeTab = UnifiedMediaTab.LIVE_OFFLINE
                    liveOfflineMode = "downloads"
                },
            )
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (showSearch) {
                CrossServerSearchScreen(coordinator, onOpenItem = { selectedItem = it })
            } else {
                when (activeTab) {
                    UnifiedMediaTab.DISCOVER -> DiscoverTab(
                        coordinator = coordinator,
                        onOpenItem = { selectedItem = it },
                        onPlayItem = { item, sourceId -> launchItem(item, sourceId, item.playbackPositionMs, false) },
                        isTv = isTv,
                        onConnectServer = { showVaultWizard = true },
                        onOpenDownloads = {
                            activeTab = UnifiedMediaTab.LIVE_OFFLINE
                            liveOfflineMode = "downloads"
                        },
                    )
                    UnifiedMediaTab.CINEMA -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(selected = cinemaSubMode == "library", onClick = { cinemaSubMode = "library" }, label = { Text(stringResource(R.string.media_tab_library)) })
                            FilterChip(selected = cinemaSubMode == "explore", onClick = { cinemaSubMode = "explore" }, label = { Text("Requests") })
                        }
                        if (cinemaSubMode == "explore") {
                            ExploreRequestsTab(coordinator, onOpenLocalItem = { selectedItem = it })
                        } else {
                            LibraryBrowseTab(coordinator, onOpenItem = { selectedItem = it }, onShufflePlay = { launchItem(it, null, it.playbackPositionMs, false) })
                        }
                    }
                    UnifiedMediaTab.VIDEOS -> NativeVideoHubScreen(
                        controller = ecosystem.videoHubController,
                        configStore = ecosystem.configStore,
                        isTv = isTv,
                        onBack = { activeTab = UnifiedMediaTab.DISCOVER },
                        onOpenSettings = onOpenSettings,
                        onPlayAudioOnly = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                        initialVideoId = initialVideoId,
                    )
                    UnifiedMediaTab.LIVE_OFFLINE -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(selected = liveOfflineMode == "live", onClick = { liveOfflineMode = "live" }, label = { Text(stringResource(R.string.media_live_tv)) })
                            FilterChip(selected = liveOfflineMode == "downloads", onClick = { liveOfflineMode = "downloads" }, label = { Text(stringResource(R.string.media_downloads)) })
                        }
                        if (liveOfflineMode == "downloads") {
                            OfflineDownloadsTab(offlineStore)
                        } else {
                            LiveTvEpgTab(coordinator, onTuneChannel = launchChannel)
                        }
                    }
                }
            }
        }
    }

    if (showVaultWizard) {
        ServerVaultWizard(
            vaultManager = coordinator.vaultManager,
            onSwitchProfile = { server ->
                coordinator.vaultManager.selectActiveServer(server.id)
                showVaultWizard = false
            },
            onDismiss = { showVaultWizard = false },
        )
    }
    if (showCastSheet) {
        CinemaCastSheet(coordinator = coordinator, activeItem = selectedItem, onDismiss = { showCastSheet = false })
    }
}
