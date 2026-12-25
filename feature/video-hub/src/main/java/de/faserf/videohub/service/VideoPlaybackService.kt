// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.service

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.FaserfMediaSessionController
import java.lang.ref.WeakReference

/**
 * Foreground Media3 [MediaSessionService] keeping video audio alive in background playback,
 * exposing system media notification & lock-screen controls, and supporting Auto-PiP handoff.
 */
@OptIn(UnstableApi::class)
class VideoPlaybackService : MediaSessionService() {

    private var ownedPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var standbyController: FaserfMediaSessionController? = null
    private var standbyListenerPlayer: Player? = null
    private val standbyPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            standbyController?.notifyPlaybackState(isPlaying)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val player = externalPlayerRef?.get() ?: buildDefaultPlayer().also { ownedPlayer = it }
        mediaSession = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .build()
        activeSessionRef = WeakReference(mediaSession)
        standbyController = FaserfMediaSessionController(
            context = this,
            onPausePlayback = {
                mediaSession?.player?.pause()
                FaserfLogger.i(TAG, "Paused VideoPlaybackService on TV standby/HDMI disconnect")
            },
            onSuspendPolling = {},
        ).also { it.start() }
        attachStandbyListener(player)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                mediaSession?.player?.pause()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC_PLAYER -> {
                val external = externalPlayerRef?.get()
                if (external != null && mediaSession?.player !== external) {
                    rebindSessionPlayer(external)
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepAlive = backgroundAudioEnabled &&
            player != null &&
            player.playWhenReady &&
            player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED
        if (!keepAlive) {
            player?.pause()
            stopSelf()
        }
    }

    override fun onDestroy() {
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = null
        standbyController?.stop()
        standbyController = null
        activeSessionRef = null
        mediaSession?.run {
            release()
        }
        mediaSession = null
        ownedPlayer?.release()
        ownedPlayer = null
        super.onDestroy()
    }

    private fun attachStandbyListener(player: Player) {
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = player
        player.addListener(standbyPlayerListener)
        standbyController?.notifyPlaybackState(player.isPlaying)
    }

    private fun rebindSessionPlayer(player: Player) {
        runCatching {
            mediaSession?.release()
            mediaSession = MediaSession.Builder(this, player)
                .setId(SESSION_ID)
                .build()
            activeSessionRef = WeakReference(mediaSession)
            attachStandbyListener(player)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed rebinding MediaSession player: ${err.message}", err)
        }
    }

    private fun buildDefaultPlayer(): ExoPlayer {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        return ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    companion object {
        private const val TAG = "VideoPlaybackService"
        private const val SESSION_ID = "faserf_video_hub_session"
        const val ACTION_SYNC_PLAYER = "de.faserf.videohub.action.SYNC_PLAYER"
        const val ACTION_STOP = "de.faserf.videohub.action.STOP_PLAYBACK"

        @Volatile
        var backgroundAudioEnabled: Boolean = true

        @Volatile
        private var externalPlayerRef: WeakReference<Player>? = null

        @Volatile
        private var activeSessionRef: WeakReference<MediaSession>? = null

        fun attachPlayer(context: Context, player: Player?, allowBackgroundAudio: Boolean) {
            backgroundAudioEnabled = allowBackgroundAudio
            externalPlayerRef = player?.let(::WeakReference)
            if (player != null && allowBackgroundAudio) {
                startServiceSafe(context, ACTION_SYNC_PLAYER)
            }
        }

        fun detachPlayer(context: Context, player: Player?) {
            val current = externalPlayerRef?.get()
            if (current === player) {
                externalPlayerRef = null
            }
            if (!backgroundAudioEnabled) {
                stopServiceSafe(context)
            }
        }

        fun updateMediaMetadata(player: Player?, title: String, channelName: String, artworkUri: String = "") {
            if (player == null || player.mediaItemCount == 0) return
            runCatching {
                val meta = MediaMetadata.Builder()
                    .setTitle(title.ifBlank { "Video" })
                    .setArtist(channelName)
                    .apply {
                        if (artworkUri.isNotBlank()) {
                            setArtworkUri(android.net.Uri.parse(artworkUri))
                        }
                    }
                    .build()
                val current = player.currentMediaItem ?: MediaItem.EMPTY
                player.replaceMediaItem(
                    player.currentMediaItemIndex,
                    current.buildUpon().setMediaMetadata(meta).build(),
                )
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Metadata update skipped: ${err.message}")
            }
        }

        fun stopServiceSafe(context: Context) {
            runCatching {
                context.applicationContext.stopService(Intent(context.applicationContext, VideoPlaybackService::class.java))
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Stop service skipped: ${err.message}")
            }
        }

        private fun startServiceSafe(context: Context, action: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, VideoPlaybackService::class.java).setAction(action)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Unable to start foreground VideoPlaybackService: ${err.message}", err)
            }
        }
    }
}
