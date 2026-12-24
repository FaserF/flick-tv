package de.faserf.cinema.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.PlayerEngineListener
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.state.CinemaHttpClients
import okhttp3.OkHttpClient

/**
 * Platform-native Media3/ExoPlayer fallback engine (`PlaybackEngine.PLATFORM_NATIVE`)
 * emitting compatible [EngineState] snapshots into [CinemaPlayerActivity].
 */
@OptIn(UnstableApi::class)
class CinemaMedia3Player(
    context: Context,
    private val httpClient: OkHttpClient = CinemaHttpClients.base,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null
    private var surfaceView: SurfaceView? = null
    private var listener: PlayerEngineListener? = null
    private var lastRequest: LoadRequest? = null
    private var currentState = EngineState()
    private val audioGroups = LinkedHashMap<Long, Pair<Tracks.Group, Int>>()
    private val subGroups = LinkedHashMap<Long, Pair<Tracks.Group, Int>>()
    private var polling = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            emitCurrentState()
            if (polling) mainHandler.postDelayed(this, 500L)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                currentState = currentState.copy(eof = true, paused = true, buffering = false)
            }
            emitCurrentState()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = emitCurrentState()

        override fun onTracksChanged(tracks: Tracks) {
            rebuildTracks(tracks)
            emitCurrentState()
        }

        override fun onPlayerError(error: PlaybackException) {
            currentState = currentState.copy(error = error.message ?: "Media3 playback error", buffering = false)
            listener?.onState(currentState)
        }
    }

    fun attach(view: SurfaceView) {
        surfaceView = view
        exoPlayer?.setVideoSurfaceView(view)
    }

    fun setListener(listener: PlayerEngineListener?) {
        this.listener = listener
        listener?.onState(currentState)
    }

    fun load(request: LoadRequest) {
        lastRequest = request
        val dsFactory = OkHttpDataSource.Factory(httpClient).apply {
            if (request.headers.isNotEmpty()) setDefaultRequestProperties(request.headers)
        }
        val player = exoPlayer ?: ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
            .build()
            .also {
                it.addListener(playerListener)
                surfaceView?.let(it::setVideoSurfaceView)
                exoPlayer = it
            }
        val mime = when {
            request.url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            request.url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        val item = MediaItem.Builder()
            .setUri(Uri.parse(request.url))
            .apply { mime?.let(::setMimeType) }
            .build()
        currentState = EngineState(loaded = true, eof = false, error = null)
        player.setMediaItem(item, (request.startSeconds * 1000.0).toLong().coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = request.autoPlay
        startPolling()
    }

    fun setPaused(paused: Boolean) {
        exoPlayer?.playWhenReady = !paused
        emitCurrentState()
    }

    fun seek(seconds: Double) {
        exoPlayer?.seekTo((seconds * 1000.0).toLong().coerceAtLeast(0L))
        emitCurrentState()
    }

    fun setSpeed(speed: Double) {
        val clamped = speed.coerceIn(0.25, 8.0).toFloat()
        exoPlayer?.playbackParameters = PlaybackParameters(clamped)
        emitCurrentState()
    }

    fun selectAudioTrack(id: Long) {
        val (group, trackIndex) = audioGroups[id] ?: return
        val player = exoPlayer ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
    }

    fun selectSubtitleTrack(id: Long?) {
        val player = exoPlayer ?: return
        val builder = player.trackSelectionParameters.buildUpon()
        if (id == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val (group, trackIndex) = subGroups[id] ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        }
        player.trackSelectionParameters = builder.build()
    }

    fun addExternalSubtitle(localOrRemoteUrl: String, title: String?, language: String?) {
        val player = exoPlayer ?: return
        val current = player.currentMediaItem ?: return
        val ext = localOrRemoteUrl.substringBefore('?').substringAfterLast('.').lowercase()
        val mime = when (ext) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            else -> MimeTypes.TEXT_VTT
        }
        val sub = MediaItem.SubtitleConfiguration.Builder(Uri.parse(localOrRemoteUrl))
            .setMimeType(mime)
            .setLanguage(language)
            .setLabel(title)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val pos = player.currentPosition
        val play = player.playWhenReady
        player.setMediaItem(
            current.buildUpon().setSubtitleConfigurations(current.localConfiguration?.subtitleConfigurations.orEmpty() + sub).build(),
            pos,
        )
        player.prepare()
        player.playWhenReady = play
    }

    fun release() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        mainHandler.post(pollRunnable)
    }

    private fun rebuildTracks(tracks: Tracks) {
        audioGroups.clear()
        subGroups.clear()
        val parsed = mutableListOf<TrackInfo>()
        var nextId = 1L
        for (group in tracks.groups) {
            val typeStr = when (group.type) {
                C.TRACK_TYPE_AUDIO -> "audio"
                C.TRACK_TYPE_TEXT -> "sub"
                else -> continue
            }
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val id = nextId++
                if (typeStr == "audio") audioGroups[id] = group to i else subGroups[id] = group to i
                parsed.add(
                    TrackInfo(
                        id = id,
                        type = typeStr,
                        title = fmt.label,
                        language = fmt.language,
                        codec = fmt.sampleMimeType,
                        selected = group.isTrackSelected(i),
                    ),
                )
            }
        }
        currentState = currentState.copy(tracks = parsed)
    }

    private fun emitCurrentState() {
        val player = exoPlayer ?: return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        currentState = currentState.copy(
            loaded = player.playbackState != Player.STATE_IDLE,
            paused = !player.playWhenReady || player.playbackState == Player.STATE_ENDED,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            eof = player.playbackState == Player.STATE_ENDED,
            positionSeconds = player.currentPosition.coerceAtLeast(0L) / 1000.0,
            durationSeconds = dur / 1000.0,
            speed = player.playbackParameters.speed.toDouble(),
        )
        listener?.onState(currentState)
    }
}
