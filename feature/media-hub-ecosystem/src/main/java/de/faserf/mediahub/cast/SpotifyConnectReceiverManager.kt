// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import com.spotify.connectstate.Connect
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.gianlu.librespot.ZeroconfServer
import xyz.gianlu.librespot.audio.decoders.AudioQuality
import xyz.gianlu.librespot.core.Session
import xyz.gianlu.librespot.player.Player
import xyz.gianlu.librespot.player.PlayerConfiguration
import java.io.File

/** Live state exposed by the embedded on-device Spotify Connect receiver. */
data class SpotifyConnectState(
    val enabled: Boolean = true,
    val running: Boolean = false,
    val deviceName: String = "",
    val deviceType: String = "TV",
    val connectedUser: String = "",
    val isPlaying: Boolean = false,
    val lastError: String = "",
)

/**
 * Embedded on-device Spotify Connect receiver powered by `librespot-java` (`ZeroconfServer` +
 * `Player` + [AndroidAudioTrackSink]). Advertises `_spotify-connect._tcp.local.` directly from
 * Android TV / Phone so users can stream straight from Spotify without an external server or app.
 */
class SpotifyConnectReceiverManager(
    private val context: Context,
    private val deviceNameProvider: () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val credsFile = File(context.applicationContext.filesDir, "spotify-connect-creds.json")

    private val _state = MutableStateFlow(
        SpotifyConnectState(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            deviceName = resolveDeviceName(),
            deviceType = resolveDeviceType().name,
        ),
    )
    val state: StateFlow<SpotifyConnectState> = _state.asStateFlow()

    @Volatile
    private var server: ZeroconfServer? = null

    @Volatile
    private var player: Player? = null

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.value = _state.value.copy(enabled = enabled)
        if (enabled) start() else stop()
    }

    fun start() {
        if (!isEnabled() || server != null) return
        scope.launch {
            runCatching {
                val devName = resolveDeviceName()
                val devType = resolveDeviceType()
                val sessionCfg = Session.Configuration.Builder()
                    .setStoreCredentials(true)
                    .setStoredCredentialsFile(credsFile)
                    .setCacheEnabled(false)
                    .build()
                val playerCfg = PlayerConfiguration.Builder()
                    .setOutput(PlayerConfiguration.AudioOutput.CUSTOM)
                    .setOutputClass(AndroidAudioTrackSink::class.java.name)
                    .setPreferredQuality(AudioQuality.VERY_HIGH)
                    .setEnableNormalisation(true)
                    .setVolumeSteps(64)
                    .build()

                val zc = ZeroconfServer.Builder(sessionCfg)
                    .setDeviceName(devName)
                    .setDeviceType(devType)
                    .setPreferredLocale("en")
                    .create()

                zc.addSessionListener(object : ZeroconfServer.SessionListener {
                    override fun sessionClosing(session: Session) {
                        player?.close()
                        player = null
                        _state.value = _state.value.copy(connectedUser = "", isPlaying = false)
                    }

                    override fun sessionChanged(session: Session) {
                        val newPlayer = runCatching { Player(playerCfg, session) }.getOrNull()
                        player?.close()
                        player = newPlayer
                        _state.value = _state.value.copy(
                            connectedUser = session.username().orEmpty(),
                            lastError = "",
                        )
                    }
                })

                server = zc
                _state.value = SpotifyConnectState(
                    enabled = true,
                    running = true,
                    deviceName = devName,
                    deviceType = devType.name,
                )
                FaserfLogger.i(TAG, "Spotify Connect receiver started as '$devName' (${devType.name})")
            }.onFailure { ex ->
                FaserfLogger.w(TAG, "Spotify Connect receiver failed to start", ex)
                _state.value = _state.value.copy(running = false, lastError = ex.message.orEmpty())
            }
        }
    }

    fun stop() {
        val oldPlayer = player
        val oldServer = server
        player = null
        server = null
        scope.launch {
            runCatching { oldPlayer?.close() }
            runCatching { oldServer?.close() }
            _state.value = _state.value.copy(running = false, connectedUser = "", isPlaying = false)
        }
    }

    fun disconnectSession() {
        scope.launch {
            runCatching { player?.close() }
            player = null
            if (credsFile.isFile) runCatching { credsFile.delete() }
            _state.value = _state.value.copy(connectedUser = "", isPlaying = false)
        }
    }

    internal fun resolveDeviceName(): String =
        deviceNameProvider().trim().ifBlank { "Smart Home Launcher" }

    internal fun resolveDeviceType(): Connect.DeviceType {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            Connect.DeviceType.TV
        } else {
            Connect.DeviceType.SMARTPHONE
        }
    }

    companion object {
        private const val TAG = "SpotifyConnect"
        private const val PREFS_NAME = "faserf_spotify_connect_prefs"
        private const val KEY_ENABLED = "spotify_connect_enabled"

        @Volatile
        private var shared: SpotifyConnectReceiverManager? = null

        fun get(context: Context, deviceNameProvider: () -> String = { "Smart Home Launcher" }): SpotifyConnectReceiverManager =
            shared ?: synchronized(this) {
                shared ?: SpotifyConnectReceiverManager(context.applicationContext, deviceNameProvider)
                    .also { shared = it }
            }
    }
}
