package de.faserf.hermesjarvis.tiles

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode

private fun TileService.launchAndCollapseCompat(intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

private fun Context.hasActiveVpnTransport(): Boolean = runCatching {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching false
    val active = cm.activeNetwork ?: return@runCatching false
    cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}.getOrDefault(false)

/**
 * Quick Settings Tiles:
 * 1. `PrivateDnsTileService` -> cycles Off / Auto / custom DoT providers (`privatedns-core`)
 * 2. `MusicRecognitionTileService` -> deep-links into Media Hub search/recognition
 * 3. `AodModeTileService` -> launches ambient Dream/Screensaver
 * 4. `TailscaleOnDemandTileService` -> live VPN state + explicit Tailscale broadcast
 */
class PrivateDnsTileService : TileService() {
    private val controller by lazy { PrivateDnsController.create(this) }

    override fun onStartListening() {
        syncTileState()
    }

    override fun onClick() {
        when (val result = controller.cycleNext()) {
            is PrivateDnsApplyResult.Success -> syncTileState()
            is PrivateDnsApplyResult.ElevationRequired -> {
                Toast.makeText(this, "Grant WRITE_SECURE_SETTINGS via ADB/Shizuku", Toast.LENGTH_LONG).show()
                launchAndCollapseCompat(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            }
            is PrivateDnsApplyResult.Failure -> {
                Toast.makeText(this, result.error, Toast.LENGTH_SHORT).show()
                syncTileState()
            }
        }
    }

    private fun syncTileState() {
        val current = controller.currentState()
        qsTile?.apply {
            label = "Private DNS"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = current.displayLabel()
            }
            state = when (current.mode) {
                PrivateDnsMode.OFF -> Tile.STATE_INACTIVE
                PrivateDnsMode.OPPORTUNISTIC, PrivateDnsMode.HOSTNAME -> Tile.STATE_ACTIVE
            }
            updateTile()
        }
    }
}

class MusicRecognitionTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = "Identify Song"
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        launchAndCollapseCompat(Intent(Intent.ACTION_VIEW, Uri.parse("mediahub://recognize")))
    }
}

class AodModeTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = "AOD Ambient"
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        launchAndCollapseCompat(
            Intent(Intent.ACTION_MAIN)
                .setClassName("com.android.systemui", "com.android.systemui.Somnambulator"),
        )
    }
}

/** Quick Settings tile toggling Tailscale On-Demand with live TRANSPORT_VPN state reflection. */
class TailscaleOnDemandTileService : TileService() {
    override fun onStartListening() {
        syncState(hasActiveVpnTransport())
    }

    override fun onClick() {
        val currentlyActive = hasActiveVpnTransport()
        val action = if (!currentlyActive) {
            "com.tailscale.ipn.CONNECT_VPN"
        } else {
            "com.tailscale.ipn.DISCONNECT_VPN"
        }
        val intent = Intent(action).apply {
            setClassName("com.tailscale.ipn", "com.tailscale.ipn.IPNReceiver")
        }
        runCatching {
            sendBroadcast(intent)
        }.onFailure { err ->
            de.faserf.common.FaserfLogger.w("TailscaleTile", "Broadcast failed for $action", err)
            Toast.makeText(this, "Tailscale broadcast unavailable", Toast.LENGTH_SHORT).show()
        }
        syncState(!currentlyActive)
    }

    private fun syncState(active: Boolean) {
        qsTile?.apply {
            label = "Tailscale"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (active) "Connected" else "Disconnected"
            }
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}

/** Quick Settings tile toggling opt-out dynamic media screensaver/lockscreen wallpapers in 1 tap. */
class MediaWallpaperTileService : TileService() {
    override fun onStartListening() = syncTile()

    override fun onClick() {
        val store = de.faserf.common.EcosystemConfigStore.get(this)
        val next = !store.current.dynamicWallpaper.dynamicMediaWallpaperEnabled
        store.update { cfg ->
            cfg.copy(dynamicWallpaper = cfg.dynamicWallpaper.copy(dynamicMediaWallpaperEnabled = next))
        }
        syncTile()
    }

    private fun syncTile() {
        val enabled = de.faserf.common.EcosystemConfigStore.get(this).current.dynamicWallpaper.dynamicMediaWallpaperEnabled
        val activeMedia = de.faserf.common.NowPlayingDreamBus.state.value
        qsTile?.apply {
            label = "Media Wallpaper"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = when {
                    !enabled -> "Off"
                    activeMedia != null && activeMedia.title.isNotBlank() -> activeMedia.title.take(28)
                    else -> "Auto"
                }
            }
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
