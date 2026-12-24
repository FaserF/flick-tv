// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.faserf.common.FaserfLogger
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.privatedns.PrivateDnsState

/**
 * Android Quick Settings tile cycling Private DNS modes (Off -> Auto -> configured DoT providers).
 */
class PrivateDnsTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile(PrivateDnsController.create(this).currentState())
    }

    override fun onClick() {
        super.onClick()
        val controller = PrivateDnsController.create(this)
        when (val result = controller.cycleNext()) {
            is PrivateDnsApplyResult.Success -> refreshTile(result.state)
            is PrivateDnsApplyResult.ElevationRequired -> {
                FaserfLogger.i(TAG, "Private DNS tile needs WRITE_SECURE_SETTINGS: ${result.reason}")
                updateTileStatus(
                    label = getString(R.string.pdns_title),
                    subtitle = getString(R.string.pdns_elevation_short),
                    active = false,
                )
            }
            is PrivateDnsApplyResult.Failure -> {
                FaserfLogger.w(TAG, "Private DNS tile cycle failed: ${result.error}")
                updateTileStatus(
                    label = getString(R.string.pdns_title),
                    subtitle = result.error.take(28),
                    active = false,
                )
            }
        }
    }

    private fun refreshTile(state: PrivateDnsState) {
        val subtitle = when (state.mode) {
            PrivateDnsMode.OFF -> getString(R.string.pdns_mode_off)
            PrivateDnsMode.OPPORTUNISTIC -> getString(R.string.pdns_mode_auto)
            PrivateDnsMode.HOSTNAME -> state.hostname.ifBlank { getString(R.string.pdns_mode_hostname) }
        }
        updateTileStatus(
            label = getString(R.string.pdns_title),
            subtitle = subtitle,
            active = state.mode != PrivateDnsMode.OFF,
        )
    }

    private fun updateTileStatus(label: String, subtitle: String, active: Boolean) {
        val tile = qsTile ?: return
        tile.label = label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        private const val TAG = "PrivateDnsTileService"
    }
}
