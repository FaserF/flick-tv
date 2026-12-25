// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Base Quick Settings Tile triggering a configurable Automation/Routine slot (`1..3`).
 */
abstract class BaseAutomationQuickTileService(private val slot: Int) : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Routine $slot"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        AutomationRuntimeBridge.dispatchQuickTileTapped(slot)
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            updateTile()
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }
}

class AutomationQuickTile1Service : BaseAutomationQuickTileService(1)
class AutomationQuickTile2Service : BaseAutomationQuickTileService(2)
class AutomationQuickTile3Service : BaseAutomationQuickTileService(3)
