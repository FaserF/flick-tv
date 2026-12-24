// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import de.faserf.common.FaserfLogger

/**
 * Lightweight Android platform [MediaSession] bridge for [CinemaPlayerActivity].
 * Publishes now-playing metadata, playback position/state, and routes transport controls
 * (play, pause, seek, stop) back to the active Cinema player instance.
 */
class CinemaMediaSessionBridge(
    context: Context,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onStop: () -> Unit,
) {
    private val session: MediaSession? = runCatching {
        MediaSession(context.applicationContext, SESSION_TAG).apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = this@CinemaMediaSessionBridge.onPlay()
                    override fun onPause() = this@CinemaMediaSessionBridge.onPause()
                    override fun onSeekTo(pos: Long) = this@CinemaMediaSessionBridge.onSeekTo(pos.coerceAtLeast(0L))
                    override fun onStop() = this@CinemaMediaSessionBridge.onStop()
                },
            )
            isActive = true
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Failed initializing Cinema MediaSession", err)
    }.getOrNull()

    fun updateMetadata(
        title: String,
        subtitle: String = "",
        artworkUri: String? = null,
        durationMs: Long = 0L,
    ) {
        val activeSession = session ?: return
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
        if (subtitle.isNotBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            builder.putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
        }
        if (!artworkUri.isNullOrBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, artworkUri)
            builder.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artworkUri)
        }
        if (durationMs > 0L) {
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        runCatching { activeSession.setMetadata(builder.build()) }
            .onFailure { FaserfLogger.w(TAG, "Failed updating MediaSession metadata", it) }
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        speed: Float = 1.0f,
        isStopped: Boolean = false,
    ) {
        val activeSession = session ?: return
        val stateCode = when {
            isStopped -> PlaybackState.STATE_STOPPED
            isBuffering -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val state = PlaybackState.Builder()
            .setActions(SUPPORTED_ACTIONS)
            .setState(stateCode, positionMs.coerceAtLeast(0L), if (isPlaying) speed else 0f)
            .build()
        runCatching { activeSession.setPlaybackState(state) }
            .onFailure { FaserfLogger.w(TAG, "Failed updating MediaSession state", it) }
    }

    fun release() {
        val activeSession = session ?: return
        runCatching {
            activeSession.isActive = false
            activeSession.release()
        }.onFailure {
            FaserfLogger.w(TAG, "Failed releasing Cinema MediaSession", it)
        }
    }

    companion object {
        private const val TAG = "CinemaMediaSession"
        private const val SESSION_TAG = "FaserfCinemaPlayer"
        private const val SUPPORTED_ACTIONS =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
    }
}
