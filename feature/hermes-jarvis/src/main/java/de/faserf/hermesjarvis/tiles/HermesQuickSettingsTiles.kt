package de.faserf.hermesjarvis.tiles

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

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

/**
 * Quick Settings Tiles ported from standalone `hermes_super_app`:
 * 1. `PrivateDnsTileService` -> opens Private DNS / Hermes DNS settings
 * 2. `MusicRecognitionTileService` -> deep-links into Media Hub search/recognition
 * 3. `AodModeTileService` -> launches ambient Dream/Screensaver
 */
class PrivateDnsTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = "Hermes DNS"
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        launchAndCollapseCompat(Intent(Settings.ACTION_WIRELESS_SETTINGS))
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

/** Quick Settings tile toggling Tailscale On-Demand via explicit BroadcastReceiver intent (Android 17 QPR2). */
class TailscaleOnDemandTileService : TileService() {
    private var vpnRequested: Boolean = false

    override fun onStartListening() {
        qsTile?.apply {
            label = "Tailscale Auto"
            state = if (vpnRequested) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        vpnRequested = !vpnRequested
        val action = if (vpnRequested) {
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
            android.widget.Toast.makeText(this, "Tailscale broadcast unavailable", android.widget.Toast.LENGTH_SHORT).show()
        }
        qsTile?.apply {
            state = if (vpnRequested) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
