// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.ui.LiveTvEpgTab
import de.faserf.cinema.ui.ModularLibraryMode
import de.faserf.cinema.ui.ModularLibraryView
import de.faserf.cinema.ui.SeerrHubScreen
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.common.FaserfLogger

/**
 * Direct-launch helper for native Cinema playback with authenticated server & settings snapshots.
 * Used across modular tabs (`Movies`, `Series`, `Collections`, `Seerr`, `Live TV`) and Start rails.
 */
internal fun launchNativeCinemaItem(
    context: Context,
    ecosystem: FaserfEcosystemHost,
    itemId: String,
    serverId: String = "",
    title: String = "",
    startMs: Long = 0L,
    mediaSourceId: String? = null,
) {
    val vault = ecosystem.cinemaVaultManager.vault.value
    val targetServer = if (serverId.isNotBlank()) vault.findById(serverId) else vault.activeServer
    val srvJson = targetServer?.toJson()?.toString()
    val cfgJson = ecosystem.cinemaSettingsStore.current.exportJson(0)
    val intent = CinemaPlayerIntentBuilder.playItem(
        context = context,
        serverId = targetServer?.id ?: serverId,
        itemId = itemId,
        title = title,
        mediaSourceId = mediaSourceId,
        startMs = startMs,
        serverSnapshotJson = srvJson,
        settingsSnapshotJson = cfgJson,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { FaserfLogger.w("TvCinemaHost", "Native Cinema launch failed for $itemId", it) }
}

internal fun launchNativeCinemaChannel(
    context: Context,
    ecosystem: FaserfEcosystemHost,
    serverId: String,
    channelId: String,
    title: String,
) {
    val vault = ecosystem.cinemaVaultManager.vault.value
    val targetServer = vault.findById(serverId) ?: vault.activeServer
    val srvJson = targetServer?.toJson()?.toString()
    val cfgJson = ecosystem.cinemaSettingsStore.current.exportJson(0)
    val intent = CinemaPlayerIntentBuilder.playLiveChannel(
        context = context,
        serverId = targetServer?.id ?: serverId,
        channelId = channelId,
        title = title,
        serverSnapshotJson = srvJson,
        settingsSnapshotJson = cfgJson,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { FaserfLogger.w("TvCinemaHost", "Live TV launch failed for $channelId", it) }
}

@Composable
internal fun TvModularMediaTabContent(
    tab: LauncherTab,
    context: Context,
    ecosystem: FaserfEcosystemHost,
    topContentInset: Dp,
    onBindFocusAction: ((() -> Unit) -> Unit)?,
    onOpenExternalStream: (title: String, url: String) -> Unit,
) {
    val openDetail: (MediaItem) -> Unit = { item ->
        ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = item.id, serverId = item.serverId))
    }
    val playDirect: (MediaItem) -> Unit = { item ->
        launchNativeCinemaItem(
            context = context,
            ecosystem = ecosystem,
            itemId = item.id,
            serverId = item.serverId,
            title = item.name,
            startMs = item.playbackPositionMs,
        )
    }

    when (tab) {
        LauncherTab.Movies -> ModularLibraryView(
            mode = ModularLibraryMode.MOVIES,
            coordinator = ecosystem.cinemaCoordinator,
            onOpenItem = openDetail,
            onPlayRandom = playDirect,
            topContentInset = topContentInset,
            onBindFocusAction = onBindFocusAction,
        )
        LauncherTab.Series -> ModularLibraryView(
            mode = ModularLibraryMode.SERIES,
            coordinator = ecosystem.cinemaCoordinator,
            onOpenItem = openDetail,
            onPlayRandom = playDirect,
            topContentInset = topContentInset,
            onBindFocusAction = onBindFocusAction,
        )
        LauncherTab.Collections -> ModularLibraryView(
            mode = ModularLibraryMode.COLLECTIONS,
            coordinator = ecosystem.cinemaCoordinator,
            onOpenItem = openDetail,
            onPlayRandom = playDirect,
            topContentInset = topContentInset,
            onBindFocusAction = onBindFocusAction,
        )
        LauncherTab.Seerr -> SeerrHubScreen(
            coordinator = ecosystem.cinemaCoordinator,
            onOpenLocalItem = openDetail,
            onPlayStreamHub = onOpenExternalStream,
            topContentInset = topContentInset,
            onBindFocusAction = onBindFocusAction,
        )
        LauncherTab.LiveTv -> Box(modifier = Modifier.fillMaxSize().padding(top = topContentInset)) {
            LiveTvEpgTab(
                coordinator = ecosystem.cinemaCoordinator,
                onTuneChannel = { srvId, chId, title ->
                    launchNativeCinemaChannel(context, ecosystem, srvId, chId, title)
                },
            )
        }
        else -> Unit
    }
}
