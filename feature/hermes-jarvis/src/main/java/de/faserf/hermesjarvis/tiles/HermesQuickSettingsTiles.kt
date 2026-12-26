package de.faserf.hermesjarvis.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.NowPlayingDreamBus
import de.faserf.hermesjarvis.R
import java.util.concurrent.TimeUnit

@SuppressLint("StartActivityAndCollapseDeprecated")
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
 * Reusable helper for reading and toggling Android's `doze_always_on` Secure setting.
 * Exposed for both [AodModeTileService] and ADB debug commands.
 */
object AodTileHelper {
    private const val SETTING_KEY = "doze_always_on"

    fun readEnabled(context: Context): Boolean = runCatching {
        Settings.Secure.getInt(context.contentResolver, SETTING_KEY, 1) == 1
    }.getOrDefault(true)

    fun toggle(context: Context): Result<Boolean> {
        val target = !readEnabled(context)
        val rawValue = if (target) 1 else 0
        val directError = runCatching {
            val written = Settings.Secure.putInt(context.contentResolver, SETTING_KEY, rawValue)
            if (!written) error("Settings.Secure.putInt returned false")
            return Result.success(target)
        }.exceptionOrNull()

        val shellOk = runShellPutSetting(rawValue)
        if (shellOk) return Result.success(target)

        return Result.failure(directError ?: SecurityException("WRITE_SECURE_SETTINGS required"))
    }

    private fun runShellPutSetting(rawValue: Int): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "settings put secure $SETTING_KEY $rawValue")
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(2, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching false
        }
        process.exitValue() == 0
    }.getOrDefault(false)
}

class MusicRecognitionTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            icon = Icon.createWithResource(this@MusicRecognitionTileService, R.drawable.ic_qs_music_recognize)
            label = getString(R.string.qs_music_recognize_label)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val pm = packageManager
        val primary = Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://music?action=recognize"))
            .setPackage(packageName)
        val legacyHub = Intent(Intent.ACTION_VIEW, Uri.parse("mediahub://recognize"))
        val googleSoundSearch = Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH")
            .setPackage("com.google.android.googlequicksearchbox")

        val resolved = sequenceOf(primary, legacyHub, googleSoundSearch)
            .firstOrNull { it.resolveActivity(pm) != null }
            ?: primary
        launchAndCollapseCompat(resolved)
    }
}

class AodModeTileService : TileService() {
    override fun onStartListening() {
        syncTile(AodTileHelper.readEnabled(this))
    }

    override fun onClick() {
        AodTileHelper.toggle(this)
            .onSuccess { enabled -> syncTile(enabled) }
            .onFailure { err ->
                FaserfLogger.w("AodTile", "Failed to toggle doze_always_on", err)
                Toast.makeText(this, getString(R.string.qs_aod_permission_toast), Toast.LENGTH_LONG).show()
                launchAndCollapseCompat(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            }
    }

    private fun syncTile(enabled: Boolean) {
        qsTile?.apply {
            icon = Icon.createWithResource(
                this@AodModeTileService,
                if (enabled) R.drawable.ic_qs_aod_on else R.drawable.ic_qs_aod_off,
            )
            label = getString(R.string.qs_aod_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = getString(if (enabled) R.string.qs_state_on else R.string.qs_state_off)
            }
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}

/** Quick Settings tile toggling Tailscale On-Demand with live TRANSPORT_VPN state reflection. */
class TailscaleOnDemandTileService : TileService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recheckRunnable = Runnable {
        if (isTailscaleInstalled()) syncState(hasActiveVpnTransport()) else syncUnavailable()
    }

    override fun onStartListening() {
        if (!isTailscaleInstalled()) {
            syncUnavailable()
        } else {
            syncState(hasActiveVpnTransport())
        }
    }

    override fun onStopListening() {
        mainHandler.removeCallbacks(recheckRunnable)
    }

    override fun onClick() {
        if (!isTailscaleInstalled()) {
            syncUnavailable()
            Toast.makeText(this, getString(R.string.qs_tailscale_not_installed), Toast.LENGTH_SHORT).show()
            return
        }
        val currentlyActive = hasActiveVpnTransport()
        val action = if (!currentlyActive) ACTION_CONNECT else ACTION_DISCONNECT
        val broadcastIntent = Intent(action).apply {
            setClassName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        val sent = runCatching {
            sendBroadcast(broadcastIntent)
        }.onFailure { err ->
            FaserfLogger.w("TailscaleTile", "Broadcast failed for $action", err)
        }.isSuccess

        if (!sent) {
            val fallback = Intent(action).apply {
                setClassName(TAILSCALE_PKG, TAILSCALE_AUTOMATION_ACTIVITY)
            }
            launchAndCollapseCompat(fallback)
        }

        syncState(!currentlyActive)
        mainHandler.removeCallbacks(recheckRunnable)
        mainHandler.postDelayed(recheckRunnable, RECHECK_DELAY_MS)
    }

    private fun isTailscaleInstalled(): Boolean = runCatching {
        packageManager.getPackageInfo(TAILSCALE_PKG, 0)
        true
    }.getOrDefault(false)

    private fun syncUnavailable() {
        qsTile?.apply {
            icon = Icon.createWithResource(this@TailscaleOnDemandTileService, R.drawable.ic_qs_tailscale)
            label = getString(R.string.qs_tailscale_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = getString(R.string.qs_tailscale_not_installed)
            }
            state = Tile.STATE_UNAVAILABLE
            updateTile()
        }
    }

    private fun syncState(active: Boolean) {
        qsTile?.apply {
            icon = Icon.createWithResource(this@TailscaleOnDemandTileService, R.drawable.ic_qs_tailscale)
            label = getString(R.string.qs_tailscale_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = getString(if (active) R.string.qs_state_connected else R.string.qs_state_disconnected)
            }
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    private companion object {
        const val TAILSCALE_PKG = "com.tailscale.ipn"
        const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
        const val TAILSCALE_AUTOMATION_ACTIVITY = "com.tailscale.ipn.AutomationActivity"
        const val ACTION_CONNECT = "com.tailscale.ipn.CONNECT_VPN"
        const val ACTION_DISCONNECT = "com.tailscale.ipn.DISCONNECT_VPN"
        const val RECHECK_DELAY_MS = 1200L
    }
}

/** Quick Settings tile toggling opt-out dynamic media screensaver/lockscreen wallpapers in 1 tap. */
class MediaWallpaperTileService : TileService() {
    override fun onStartListening() = syncTile()

    override fun onClick() {
        val store = EcosystemConfigStore.get(this)
        val next = !store.current.dynamicWallpaper.dynamicMediaWallpaperEnabled
        store.update { cfg ->
            cfg.copy(dynamicWallpaper = cfg.dynamicWallpaper.copy(dynamicMediaWallpaperEnabled = next))
        }
        syncTile()
    }

    private fun syncTile() {
        val enabled = EcosystemConfigStore.get(this).current.dynamicWallpaper.dynamicMediaWallpaperEnabled
        val activeMedia = NowPlayingDreamBus.state.value
        qsTile?.apply {
            icon = Icon.createWithResource(this@MediaWallpaperTileService, R.drawable.ic_qs_media_wallpaper)
            label = getString(R.string.qs_media_wallpaper_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = when {
                    !enabled -> getString(R.string.qs_state_off)
                    activeMedia != null && activeMedia.title.isNotBlank() -> activeMedia.title.take(28)
                    else -> getString(R.string.qs_state_auto)
                }
            }
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
