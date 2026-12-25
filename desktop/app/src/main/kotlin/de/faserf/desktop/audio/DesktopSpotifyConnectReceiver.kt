// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.audio

import com.spotify.connectstate.Connect
import de.faserf.desktop.DesktopLog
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

/** Live state exposed by the embedded Windows Desktop Spotify Connect receiver. */
data class DesktopSpotifyConnectState(
    val running: Boolean = false,
    val deviceName: String = "",
    val connectedUser: String = "",
    val lastError: String = "",
)

/**
 * Embedded on-device Spotify Connect receiver for Windows Desktop (`librespot-java` `ZeroconfServer`
 * using the native JVM audio mixer sink). No external server or standalone Spotify app required.
 */
class DesktopSpotifyConnectReceiver(
    private val dataDir: File,
    private val deviceNameProvider: () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val credsFile = File(dataDir, "spotify-connect-creds.json")

    private val _state = MutableStateFlow(DesktopSpotifyConnectState(deviceName = resolveDeviceName()))
    val state: StateFlow<DesktopSpotifyConnectState> = _state.asStateFlow()

    @Volatile
    private var server: ZeroconfServer? = null

    @Volatile
    private var player: Player? = null

    fun start() {
        if (server != null) return
        scope.launch {
            runCatching {
                dataDir.mkdirs()
                val devName = resolveDeviceName()
                val sessionCfg = Session.Configuration.Builder()
                    .setStoreCredentials(true)
                    .setStoredCredentialsFile(credsFile)
                    .setCacheEnabled(false)
                    .build()
                val playerCfg = PlayerConfiguration.Builder()
                    .setOutput(PlayerConfiguration.AudioOutput.MIXER)
                    .setPreferredQuality(AudioQuality.VERY_HIGH)
                    .setEnableNormalisation(true)
                    .setVolumeSteps(64)
                    .build()
                val zc = ZeroconfServer.Builder(sessionCfg)
                    .setDeviceName(devName)
                    .setDeviceType(Connect.DeviceType.COMPUTER)
                    .setPreferredLocale("en")
                    .create()

                zc.addSessionListener(object : ZeroconfServer.SessionListener {
                    override fun sessionClosing(session: Session) {
                        player?.close()
                        player = null
                        _state.value = _state.value.copy(connectedUser = "")
                    }

                    override fun sessionChanged(session: Session) {
                        val nextPlayer = runCatching { Player(playerCfg, session) }.getOrNull()
                        player?.close()
                        player = nextPlayer
                        _state.value = _state.value.copy(connectedUser = session.username().orEmpty(), lastError = "")
                    }
                })

                server = zc
                _state.value = DesktopSpotifyConnectState(running = true, deviceName = devName)
                DesktopLog.i("SpotifyConnect") { "Receiver started as '$devName'" }
            }.onFailure { ex ->
                DesktopLog.w("SpotifyConnect") { "Failed to start receiver: ${ex.message}" }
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
            _state.value = _state.value.copy(running = false, connectedUser = "")
        }
    }

    private fun resolveDeviceName(): String =
        deviceNameProvider().trim().ifBlank { "Smart Home Launcher PC" }
}
