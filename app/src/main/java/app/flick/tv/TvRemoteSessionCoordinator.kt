// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.media3.common.Player
import de.faserf.designsystem.tv.TvInAppPipState
import de.faserf.designsystem.tv.TvPipCorner
import de.faserf.hamqtt.HaMqttBridgeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Process-scoped coordinator hoisted above overlay unmount so both the translucent
 * Quick-Remote drawer and TV In-App PiP surface survive navigation transitions.
 */
object TvRemoteSessionCoordinator {
    private val _floatingRemoteVisible = MutableStateFlow(false)
    val floatingRemoteVisible: StateFlow<Boolean> = _floatingRemoteVisible.asStateFlow()

    private val _dockedVideoPip = MutableStateFlow<TvInAppPipState?>(null)
    val dockedVideoPip: StateFlow<TvInAppPipState?> = _dockedVideoPip.asStateFlow()

    private val _dockedVideoId = MutableStateFlow<String?>(null)
    val dockedVideoId: StateFlow<String?> = _dockedVideoId.asStateFlow()

    private val _activePipPlayer = MutableStateFlow<Player?>(null)
    val activePipPlayer: StateFlow<Player?> = _activePipPlayer.asStateFlow()

    fun openFloatingRemote() {
        _floatingRemoteVisible.value = true
    }

    fun closeFloatingRemote() {
        _floatingRemoteVisible.value = false
    }

    fun toggleFloatingRemote() {
        _floatingRemoteVisible.value = !_floatingRemoteVisible.value
    }

    fun dockVideoPip(
        videoId: String?,
        title: String = "Video Hub",
        subtitle: String = "In-App PiP",
        isPlaying: Boolean = true,
        corner: TvPipCorner = TvPipCorner.BOTTOM_RIGHT,
    ) {
        _dockedVideoId.value = videoId
        _dockedVideoPip.value = TvInAppPipState(
            visible = true,
            corner = corner,
            isPlaying = isPlaying,
            title = title,
            subtitle = subtitle,
        )
    }

    fun updateDockedPip(state: TvInAppPipState?) {
        _dockedVideoPip.value = state
    }

    fun dismissDockedPip() {
        _dockedVideoPip.value = null
        _dockedVideoId.value = null
        _activePipPlayer.value = null
    }

    fun attachPipPlayer(player: Player?) {
        _activePipPlayer.value = player
    }

    fun sendRemoteKey(keyCode: String) {
        val payload = JSONObject().put("key", keyCode).put("source", "floating_remote")
        HaMqttBridgeService.publishToPairedTv("remote/command", payload.toString())
    }

    fun sendMediaCommand(action: String) {
        val payload = JSONObject().put("action", action).put("source", "floating_remote")
        HaMqttBridgeService.publishToPairedTv("media_player/command", payload.toString())
    }
}
