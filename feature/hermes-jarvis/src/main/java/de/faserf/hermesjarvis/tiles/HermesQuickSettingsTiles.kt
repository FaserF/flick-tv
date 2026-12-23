package de.faserf.hermesjarvis.tiles

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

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
        val intent = Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivityAndCollapse(intent) }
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
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("mediahub://recognize"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivityAndCollapse(intent) }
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
        val dream = Intent(Intent.ACTION_MAIN)
            .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivityAndCollapse(dream) }
    }
}
