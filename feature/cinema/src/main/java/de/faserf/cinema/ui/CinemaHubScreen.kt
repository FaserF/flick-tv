package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.common.DeviceModeHelper
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.TvStreamerAmbientBackdrop
import de.faserf.designsystem.components.TvStreamerCategoryHeader
import de.faserf.designsystem.components.TvStreamerPillTabBar
import de.faserf.designsystem.components.TvStreamerTabItem

enum class CinemaTab(val label: String, val icon: ImageVector) {
    DISCOVER("Discover", Icons.Rounded.Home),
    LIBRARIES("Libraries", Icons.Rounded.VideoLibrary),
    LIVE_TV("Live TV", Icons.Rounded.LiveTv),
    EXPLORE("Explore", Icons.Rounded.Explore),
    DOWNLOADS("Downloads", Icons.Rounded.Download),
    SEARCH("Search", Icons.Rounded.Search),
}

/**
 * Top-level Cinema Virtual App screen (`TV_TONAL_GLASS` left rail on TV, top pills on Phone).
 * Hosts all tabs, Detail screen overlay, Server/Profile Vault wizard + PIN gate, and Cast sheet.
 */
@Composable
fun CinemaHubScreen(
    coordinator: CinemaSessionCoordinator,
    offlineStore: CinemaOfflineStore,
    initialItemId: String? = null,
    initialServerId: String? = null,
    onBackToLauncher: () -> Unit = {},
) {
    val context = LocalContext.current
    val isTv = remember { DeviceModeHelper.isTvHardware(context) }
    val vault by coordinator.vaultManager.vault.collectAsState()
    val castState by coordinator.castSender.sessionState.collectAsState()
    val pairingPrompt by coordinator.pendingPairing.collectAsState()

    var activeTab by remember { mutableStateOf(CinemaTab.DISCOVER) }
    var selectedItem by remember { mutableStateOf<MediaItem?>(null) }
    var showVaultWizard by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    var pinTargetServer by remember { mutableStateOf<MediaServerConfig?>(null) }

    var vaultReady by remember { mutableStateOf(false) }

    androidx.activity.compose.BackHandler {
        when {
            showCastSheet -> showCastSheet = false
            pinTargetServer != null -> pinTargetServer = null
            showVaultWizard -> showVaultWizard = false
            selectedItem != null -> selectedItem = null
            activeTab != CinemaTab.DISCOVER -> activeTab = CinemaTab.DISCOVER
            else -> onBackToLauncher()
        }
    }

    LaunchedEffect(Unit) {
        coordinator.vaultManager.syncFromEcosystemConfig()
        coordinator.vaultManager.ensureAllUserIdsResolved()
        vaultReady = true
        if (coordinator.vaultManager.vault.value.servers.isEmpty()) {
            showVaultWizard = true
        }
    }

    LaunchedEffect(vaultReady, initialItemId, initialServerId, vault.activeServerId) {
        if (!vaultReady || initialItemId.isNullOrBlank()) return@LaunchedEffect
        val srv = coordinator.vaultManager.ensureUserIdResolved(initialServerId)
        val client = srv?.let(coordinator.vaultManager::clientFor)
            ?: coordinator.vaultManager.clientForServerId(initialServerId)
            ?: return@LaunchedEffect
        runCatching { client.browse.getItemDetails(initialItemId) }
            .onSuccess { selectedItem = it }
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

    val castConnected = castState is CastSessionState.Connected

    Box(modifier = Modifier.fillMaxSize().background(CinemaColors.Bg)) {
        if (isTv) {
            TvStreamerAmbientBackdrop(accentColor = CinemaColors.Accent) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TvStreamerCategoryHeader(
                        title = "Cinema",
                        subtitle = vault.activeServer?.name ?: "No Server Configured",
                        statusPill = if (castConnected) "Casting" else "TV Streamer",
                        accentColor = CinemaColors.Accent,
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { showVaultWizard = true }) { Text("Servers") } // i18n-ignore
                                TextButton(onClick = { showCastSheet = true }) { Text(if (castConnected) "Cast Active" else "Cast") }
                            }
                        },
                    )
                    TvStreamerPillTabBar(
                        tabs = CinemaTab.entries.map { TvStreamerTabItem(it.name, it.label) },
                        selectedIndex = activeTab.ordinal,
                        onSelect = { idx -> activeTab = CinemaTab.entries[idx]; selectedItem = null },
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        CinemaTabContent(
                            activeTab = activeTab,
                            coordinator = coordinator,
                            offlineStore = offlineStore,
                            onOpenItem = { selectedItem = it },
                            onPlayItem = { item, sourceId ->
                                launchItem(item, sourceId, item.playbackPositionMs, false)
                            },
                            onPlayChannel = launchChannel,
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .navigationBarsPadding(),
            ) {
                PhoneTopBar(
                    activeTab = activeTab,
                    activeServerName = vault.activeServer?.name ?: "Servers",
                    castConnected = castConnected,
                    onSelectTab = { activeTab = it; selectedItem = null },
                    onOpenServers = { showVaultWizard = true },
                    onOpenCast = { showCastSheet = true },
                    onBack = onBackToLauncher,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    CinemaTabContent(
                        activeTab = activeTab,
                        coordinator = coordinator,
                        offlineStore = offlineStore,
                        onOpenItem = { selectedItem = it },
                        onPlayItem = { item, sourceId ->
                            launchItem(item, sourceId, item.playbackPositionMs, false)
                        },
                        onPlayChannel = launchChannel,
                    )
                }
            }
        }

        selectedItem?.let { detailItem ->
            CinemaDetailScreen(
                item = detailItem,
                coordinator = coordinator,
                offlineStore = offlineStore,
                onPlay = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, false) },
                onPlayExternally = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, true) },
                onOpenCast = { showCastSheet = true },
                onBack = { selectedItem = null },
            )
        }

        if (showVaultWizard) {
            ServerVaultWizard(
                vaultManager = coordinator.vaultManager,
                onSwitchProfile = { server ->
                    if (server.hasPin) pinTargetServer = server else { coordinator.vaultManager.selectActiveServer(server.id); showVaultWizard = false }
                },
                onDismiss = { showVaultWizard = false },
            )
        }

        pinTargetServer?.let { server ->
            PinPromptDialog(
                serverName = server.name,
                onVerify = { pin -> coordinator.vaultManager.verifyProfilePin(server.id, pin) },
                onSuccess = {
                    coordinator.vaultManager.selectActiveServer(server.id)
                    pinTargetServer = null
                    showVaultWizard = false
                },
                onDismiss = { pinTargetServer = null },
            )
        }

        if (showCastSheet || pairingPrompt != null) {
            CinemaCastSheet(
                coordinator = coordinator,
                activeItem = selectedItem,
                onDismiss = { showCastSheet = false },
            )
        }
    }
}

@Composable
private fun TvLeftRail(
    activeTab: CinemaTab,
    activeServerName: String,
    castConnected: Boolean,
    onSelectTab: (CinemaTab) -> Unit,
    onOpenServers: () -> Unit,
    onOpenCast: () -> Unit,
) {
    Column(
        modifier = Modifier.width(196.dp).fillMaxHeight().background(CinemaColors.SurfaceGlass).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.cinema_title), color = CinemaColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(activeServerName, color = CinemaColors.TextMuted, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onOpenServers))
        Spacer(Modifier.height(10.dp))
        CinemaTab.entries.forEach { tab ->
            val selected = tab == activeTab
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onSelectTab(tab) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) CinemaColors.AccentSoft else androidx.compose.ui.graphics.Color.Transparent,
            ) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(tab.icon, tab.label, tint = if (selected) CinemaColors.Accent else CinemaColors.TextMuted)
                    Text(tab.label, color = if (selected) CinemaColors.TextPrimary else CinemaColors.TextMuted, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onOpenServers) { Icon(Icons.Rounded.SwitchAccount, "Switch Server", tint = CinemaColors.TextPrimary) }
            IconButton(onClick = onOpenCast) { Icon(if (castConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast, "Cast", tint = if (castConnected) CinemaColors.Accent else CinemaColors.TextPrimary) }
        }
    }
}

@Composable
private fun PhoneTopBar(
    activeTab: CinemaTab,
    activeServerName: String,
    castConnected: Boolean,
    onSelectTab: (CinemaTab) -> Unit,
    onOpenServers: () -> Unit,
    onOpenCast: () -> Unit,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().background(CinemaColors.SurfaceGlass).padding(top = 12.dp, start = 12.dp, end = 12.dp, bottom = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = CinemaColors.TextPrimary)
            }
            Text(stringResource(R.string.cinema_title), color = CinemaColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable(onClick = onBack))
            TextButton(onClick = onOpenServers) { Text(activeServerName, color = CinemaColors.Accent, fontSize = 12.sp) }
            IconButton(onClick = onOpenCast) { Icon(if (castConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast, "Cast", tint = if (castConnected) CinemaColors.Accent else CinemaColors.TextPrimary) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CinemaTab.entries) { tab ->
                FaserfGlassChip(
                    label = tab.label,
                    selected = tab == activeTab,
                    onClick = { onSelectTab(tab) },
                    icon = tab.icon,
                    accentColor = CinemaColors.Accent,
                )
            }
        }
    }
}

@Composable
private fun CinemaTabContent(
    activeTab: CinemaTab,
    coordinator: CinemaSessionCoordinator,
    offlineStore: CinemaOfflineStore,
    onOpenItem: (MediaItem) -> Unit,
    onPlayItem: (MediaItem, String?) -> Unit,
    onPlayChannel: (String, String, String) -> Unit,
) {
    when (activeTab) {
        CinemaTab.DISCOVER -> DiscoverTab(coordinator, onOpenItem = onOpenItem, onPlayItem = onPlayItem)
        CinemaTab.LIBRARIES -> LibraryBrowseTab(coordinator, onOpenItem = onOpenItem, onShufflePlay = { onPlayItem(it, null) })
        CinemaTab.LIVE_TV -> LiveTvEpgTab(coordinator, onTuneChannel = onPlayChannel)
        CinemaTab.EXPLORE -> ExploreRequestsTab(coordinator, onOpenLocalItem = onOpenItem)
        CinemaTab.DOWNLOADS -> OfflineDownloadsTab(offlineStore)
        CinemaTab.SEARCH -> CrossServerSearchScreen(coordinator, onOpenItem = onOpenItem)
    }
}

@Composable
private fun PinPromptDialog(
    serverName: String,
    onVerify: (String) -> Boolean,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text(stringResource(R.string.cinema_enter_pin_for, serverName), color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it; failed = false },
                    label = { Text(stringResource(R.string.cinema_profile_pin)) },
                    visualTransformation = PasswordVisualTransformation(),
                    isError = failed,
                )
                if (failed) Text(stringResource(R.string.cinema_incorrect_pin), color = androidx.compose.ui.graphics.Color(0xFFFFB4AB), fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = { if (onVerify(pin)) onSuccess() else failed = true }) { Text(stringResource(R.string.cinema_unlock)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_cancel)) } },
    )
}
