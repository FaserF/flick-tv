package de.faserf.cinema.engine.mpv

import com.edde746.mpv.EndFileReason
import com.edde746.mpv.MpvEvent
import com.edde746.mpv.MpvPlayer
import com.edde746.mpv.PropertyChange
import com.edde746.mpv.PropertyFormat

/**
 * Observes mpv property updates and translates them into ordered [EngineState] snapshots.
 */
internal class MpvPropertyObserver(
    private val onStateChanged: (EngineState) -> Unit,
    private val onFileOpened: (Long) -> Unit,
    private val onFirstFrame: () -> Unit,
    private val onVideoParamsChanged: (gamma: String?, doviProfile: Int?) -> Unit,
    private val onFormatRejected: () -> Unit,
    private val onPreloadedHook: (MpvPlayer, Long) -> Unit,
    private val currentLoadId: () -> Long,
    private val onOpenFailure: (errorCode: Int?, reason: String) -> Unit = { _, _ -> },
    private val onLogMessage: (prefix: String, level: String, redactedText: String) -> Unit = { _, _, _ -> },
) : MpvPlayer.Listener {

    @Volatile
    var state: EngineState = EngineState()
        private set

    private var reportedFirstFrameForLoad: Long = -1L
    private var lastGamma: String? = null
    private var lastDoviProfile: Int? = null

    fun registerProperties(player: MpvPlayer) {
        player.observeProperty("pause", PropertyFormat.Flag)
        player.observeProperty("paused-for-cache", PropertyFormat.Flag)
        player.observeProperty("eof-reached", PropertyFormat.Flag)
        player.observeProperty("time-pos", PropertyFormat.Double)
        player.observeProperty("duration", PropertyFormat.Double)
        player.observeProperty("speed", PropertyFormat.Double)
        player.observeProperty("volume", PropertyFormat.Double)
        player.observeProperty("mute", PropertyFormat.Flag)
        player.observeProperty("hwdec-current", PropertyFormat.String)
        player.observeProperty("current-vo", PropertyFormat.String)
        player.observeProperty("audio-codec-name", PropertyFormat.String)
        player.observeProperty("audio-params/channel-count", PropertyFormat.Int64)
        player.observeProperty("audio-params/samplerate", PropertyFormat.Int64)
        player.observeProperty("video-params/w", PropertyFormat.Int64)
        player.observeProperty("video-params/h", PropertyFormat.Int64)
        player.observeProperty("video-params/gamma", PropertyFormat.String)
        player.observeProperty("container-fps", PropertyFormat.Double)
        player.observeProperty("video-codec", PropertyFormat.String)
        player.observeProperty("track-list", PropertyFormat.String)
        player.observeProperty("demuxer-cache-state", PropertyFormat.String)
        player.observeProperty("vo-format-rejected", PropertyFormat.Flag)
    }

    fun update(transform: (EngineState) -> EngineState) {
        val next = synchronized(this) {
            val updated = transform(state)
            if (updated == state) return
            state = updated
            updated
        }
        onStateChanged(next)
    }

    override fun onHook(player: MpvPlayer, name: String, id: Long) {
        if (name == "on_preloaded") {
            onPreloadedHook(player, id)
        } else {
            player.continueHook(id)
        }
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.StartFile -> update {
                it.copy(loadId = currentLoadId(), loaded = false, eof = false, error = null)
            }
            is MpvEvent.FileLoaded -> {
                val loadId = currentLoadId()
                update { it.copy(loadId = loadId, loaded = true, error = null) }
                onFileOpened(loadId)
            }
            is MpvEvent.PlaybackRestart -> {
                val loadId = currentLoadId()
                if (reportedFirstFrameForLoad != loadId) {
                    reportedFirstFrameForLoad = loadId
                    onFirstFrame()
                }
            }
            is MpvEvent.EndFile -> {
                val rawMsg = if (event.reason == EndFileReason.Error) {
                    event.errorMessage ?: event.error?.let { err -> "Playback error: $err" } ?: "Playback error"
                } else {
                    null
                }
                val redactedMsg = rawMsg?.let(MpvRedactor::redact)
                update {
                    it.copy(
                        loaded = false,
                        eof = event.reason == EndFileReason.Eof,
                        error = redactedMsg,
                    )
                }
                if (redactedMsg != null) {
                    onOpenFailure(event.error?.code, redactedMsg)
                }
            }
            is MpvEvent.LogMessage -> onLogMessage(
                event.prefix,
                event.level.name,
                MpvRedactor.redact(event.text),
            )
        }
    }

    override fun onPropertyChange(change: PropertyChange) {
        when (change) {
            is PropertyChange.Flag -> handleFlag(change.name, change.value)
            is PropertyChange.Int64 -> handleInt64(change.name, change.value)
            is PropertyChange.Double -> handleDouble(change.name, change.value)
            is PropertyChange.Str -> handleString(change.name, change.value)
            is PropertyChange.None -> Unit
        }
    }

    private fun handleFlag(name: String, value: Boolean) {
        when (name) {
            "pause" -> update { it.copy(paused = value) }
            "paused-for-cache" -> update { it.copy(buffering = value) }
            "eof-reached" -> update { it.copy(eof = value) }
            "mute" -> update { it.copy(muted = value) }
            "vo-format-rejected" -> if (value) onFormatRejected()
        }
    }

    private fun handleInt64(name: String, value: Long) {
        when (name) {
            "audio-params/channel-count" -> update { s ->
                s.copy(audio = (s.audio ?: AudioInfo()).copy(channels = value.toInt()))
            }
            "audio-params/samplerate" -> update { s ->
                s.copy(audio = (s.audio ?: AudioInfo()).copy(sampleRate = value.toInt()))
            }
            "video-params/w" -> update { s ->
                s.copy(video = (s.video ?: VideoInfo()).copy(width = value.toInt()))
            }
            "video-params/h" -> update { s ->
                s.copy(video = (s.video ?: VideoInfo()).copy(height = value.toInt()))
            }
        }
    }

    private fun handleDouble(name: String, value: Double) {
        if (!value.isFinite()) return
        when (name) {
            "time-pos" -> update { it.copy(positionSeconds = value) }
            "duration" -> update { it.copy(durationSeconds = value) }
            "speed" -> update { it.copy(speed = value) }
            "volume" -> update { it.copy(volume = value) }
            "container-fps" -> update { s -> s.copy(video = (s.video ?: VideoInfo()).copy(fps = value)) }
        }
    }

    private fun handleString(name: String, value: String) {
        when (name) {
            "hwdec-current" -> update { it.copy(hwdec = value) }
            "current-vo" -> update { it.copy(currentVo = value) }
            "audio-codec-name" -> update { s -> s.copy(audio = (s.audio ?: AudioInfo()).copy(codec = value)) }
            "video-codec" -> update { s -> s.copy(video = (s.video ?: VideoInfo()).copy(codec = value)) }
            "video-params/gamma" -> {
                lastGamma = value
                val dr = MpvStateParser.dynamicRange(lastGamma, lastDoviProfile)
                update { s -> s.copy(video = (s.video ?: VideoInfo()).copy(dynamicRange = dr), outputDynamicRange = dr) }
                onVideoParamsChanged(lastGamma, lastDoviProfile)
            }
            "track-list" -> {
                val tracks = MpvStateParser.trackList(value)
                lastDoviProfile = tracks.firstOrNull { it.type == "video" && it.selected }?.dolbyVisionProfile
                val dr = MpvStateParser.dynamicRange(lastGamma, lastDoviProfile)
                update { s ->
                    s.copy(
                        tracks = tracks,
                        video = (s.video ?: VideoInfo()).copy(dynamicRange = dr, dolbyVisionProfile = lastDoviProfile),
                    )
                }
                onVideoParamsChanged(lastGamma, lastDoviProfile)
            }
            "demuxer-cache-state" -> {
                val (start, end) = MpvStateParser.cacheBounds(value)
                update { it.copy(cacheStartSeconds = start, cacheEndSeconds = end) }
            }
        }
    }
}
