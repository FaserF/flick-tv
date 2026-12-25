// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import de.faserf.common.FaserfLogger
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.privatedns.PrivateDnsState

/**
 * Android Quick Settings tile toggling Private DNS using [PrivateDnsTileController]
 * (defaults to Off <-> On with last-known hostname memory).
 */
class PrivateDnsTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tileController = PrivateDnsTileController.create(this)
        tileController.rememberCurrentHostname()
        refreshTile(tileController, tileController.currentState())
    }

    override fun onClick() {
        super.onClick()
        val tileController = PrivateDnsTileController.create(this)
        when (val result = tileController.toggleNext()) {
            is PrivateDnsApplyResult.Success -> refreshTile(tileController, result.state)
            is PrivateDnsApplyResult.ElevationRequired -> {
                FaserfLogger.i(TAG, "Private DNS tile needs WRITE_SECURE_SETTINGS: ${result.reason}")
                Toast.makeText(this, R.string.pdns_elevation_needed, Toast.LENGTH_LONG).show()
                updateTileStatus(
                    label = getString(R.string.pdns_title),
                    subtitle = getString(R.string.pdns_elevation_short),
                    iconState = PrivateDnsIconState.OFF,
                    active = false,
                )
                launchElevationTarget()
            }

            is PrivateDnsApplyResult.Failure -> {
                FaserfLogger.w(TAG, "Private DNS tile toggle failed: ${result.error}")
                updateTileStatus(
                    label = getString(R.string.pdns_title),
                    subtitle = result.error.take(28),
                    iconState = PrivateDnsIconState.OFF,
                    active = false,
                )
            }
        }
    }

    private fun refreshTile(tileController: PrivateDnsTileController, state: PrivateDnsState) {
        val subtitle = when (state.mode) {
            PrivateDnsMode.OFF -> getString(R.string.pdns_mode_off)
            PrivateDnsMode.OPPORTUNISTIC -> getString(R.string.pdns_mode_auto)
            PrivateDnsMode.HOSTNAME -> state.hostname.ifBlank { getString(R.string.pdns_mode_hostname) }
        }
        updateTileStatus(
            label = getString(R.string.pdns_title),
            subtitle = subtitle,
            iconState = tileController.resolveIconState(state),
            active = state.mode != PrivateDnsMode.OFF,
        )
    }

    private fun updateTileStatus(
        label: String,
        subtitle: String,
        iconState: PrivateDnsIconState,
        active: Boolean,
    ) {
        val tile = qsTile ?: return
        val iconRes = when (iconState) {
            PrivateDnsIconState.ON -> R.drawable.ic_qs_private_dns_on
            PrivateDnsIconState.OFF -> R.drawable.ic_qs_private_dns_off
            PrivateDnsIconState.AUTO -> R.drawable.ic_qs_private_dns_auto
        }
        tile.icon = Icon.createWithResource(this, iconRes)
        tile.label = label
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun launchElevationTarget() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Settings.ACTION_WIRELESS_SETTINGS)
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    REQUEST_OPEN_SETTINGS,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed launching Private DNS settings from tile", err)
        }
    }

    companion object {
        private const val TAG = "PrivateDnsTileService"
        private const val REQUEST_OPEN_SETTINGS = 4201

        fun requestUpdate(context: Context) {
            runCatching {
                val cn = ComponentName(context, PrivateDnsTileService::class.java)
                requestListeningState(context, cn)
            }.onFailure { err ->
                FaserfLogger.d(TAG, "requestListeningState failed: ${err.message}")
            }
        }
    }
}
