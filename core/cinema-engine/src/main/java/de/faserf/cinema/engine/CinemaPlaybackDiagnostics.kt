package de.faserf.cinema.engine

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import de.faserf.cinema.engine.mpv.EngineState
import java.util.concurrent.Executors

/**
 * Persists allowlisted playback metadata on a background writer thread so native crashes
 * or low-memory kills expose active codec/route context on the next launch.
 */
class CinemaPlaybackDiagnostics(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private var normalization = false
    private var downmix = false
    private var last: Snapshot? = null
    private var playing = false

    @Synchronized
    fun opened() {
        playing = true
        last = null
        write { clearPlayback().putString(KEY_UI_STATE, UI_PLAYER).putString(KEY_PLAYER, PLAYER_MPV) }
    }

    @Synchronized
    fun audio(normalization: Boolean, downmix: Boolean) {
        this.normalization = normalization
        this.downmix = downmix
        last?.let { record(it.copy(normalization = normalization, downmix = downmix)) }
    }

    @Synchronized
    fun update(state: EngineState) {
        if (!playing || !state.loaded) return
        record(Snapshot.of(state, normalization, downmix))
    }

    @Synchronized
    fun released() {
        playing = false
        last = null
        write { clearPlayback().putString(KEY_UI_STATE, UI_PLAYER_DISPOSED) }
    }

    private fun record(snapshot: Snapshot) {
        if (!playing || snapshot == last) return
        last = snapshot
        write {
            snapshot.codecContext?.let { putString(KEY_CODEC_CONTEXT, it) }
            snapshot.channelCount?.let { putInt(KEY_CHANNEL_COUNT, it) }
            snapshot.sampleRate?.let { putInt(KEY_SAMPLE_RATE, it) }
            snapshot.decoder?.let { putString(KEY_SELECTED_DECODER, it) }
            putBoolean(KEY_PASSTHROUGH, snapshot.passthrough)
            putBoolean(KEY_DOWNMIX, snapshot.downmix)
            putBoolean(KEY_NORMALIZATION, snapshot.normalization)
            putString(KEY_UI_STATE, UI_PLAYER)
            putString(KEY_PLAYER, PLAYER_MPV)
        }
    }

    private fun write(change: SharedPreferences.Editor.() -> SharedPreferences.Editor) {
        writer.execute {
            if (!preferences.edit().change().commit()) {
                Log.w(TAG, "Playback diagnostics not stored")
            }
        }
    }

    private fun SharedPreferences.Editor.clearPlayback(): SharedPreferences.Editor = apply {
        for (key in PLAYBACK_KEYS) remove(key)
    }

    data class Snapshot(
        val codecContext: String?,
        val channelCount: Int?,
        val sampleRate: Int?,
        val decoder: String?,
        val passthrough: Boolean,
        val downmix: Boolean,
        val normalization: Boolean,
    ) {
        companion object {
            private val DECODER_NAME = Regex("[A-Za-z0-9_.:-]{1,96}")

            fun of(state: EngineState, normalization: Boolean, downmix: Boolean): Snapshot = Snapshot(
                codecContext = state.audio?.codec?.let(::codecContext),
                channelCount = state.audio?.channels?.takeIf { it in 1..32 },
                sampleRate = state.audio?.sampleRate?.takeIf { it in 1..768_000 },
                decoder = state.hwdec?.let { if (DECODER_NAME.matches(it)) it else "unknown" },
                passthrough = state.audioPassthrough,
                downmix = downmix,
                normalization = normalization,
            )

            fun codecContext(codec: String): String = when {
                codec == "aac" -> "audio:aac"
                codec == "ac3" -> "audio:ac3"
                codec == "eac3" -> "audio:eac3"
                codec == "dts" || codec == "dca" -> "audio:dts"
                codec == "truehd" || codec == "mlp" -> "audio:truehd"
                codec == "flac" -> "audio:flac"
                codec.startsWith("pcm") -> "audio:pcm"
                else -> "audio:other"
            }
        }
    }

    companion object {
        private const val TAG = "CinemaDiagnostics"
        const val PLAYER_MPV = "mpv"
        private const val UI_PLAYER = "player"
        private const val UI_PLAYER_DISPOSED = "player_disposed"
        private const val PREFERENCES = "cinema_runtime_diagnostics"

        private const val KEY_CODEC_CONTEXT = "codec_context"
        private const val KEY_CHANNEL_COUNT = "channel_count"
        private const val KEY_SAMPLE_RATE = "sample_rate"
        private const val KEY_SELECTED_DECODER = "selected_decoder"
        private const val KEY_PASSTHROUGH = "passthrough_enabled"
        private const val KEY_DOWNMIX = "downmix_enabled"
        private const val KEY_NORMALIZATION = "normalization_enabled"
        private const val KEY_UI_STATE = "ui_state"
        private const val KEY_PLAYER = "player"
        private val PLAYBACK_KEYS = listOf(
            KEY_CODEC_CONTEXT, KEY_CHANNEL_COUNT, KEY_SAMPLE_RATE, KEY_SELECTED_DECODER,
            KEY_PASSTHROUGH, KEY_DOWNMIX, KEY_NORMALIZATION, KEY_PLAYER,
        )

        private val writer = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "cinema-playback-diagnostics").apply { isDaemon = true }
        }

        fun read(context: Context): Map<String, Any> {
            val stored = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).all
            return buildMap {
                (stored[KEY_CODEC_CONTEXT] as? String)?.let { put("codecContext", it) }
                (stored[KEY_CHANNEL_COUNT] as? Int)?.let { put("channelCount", it) }
                (stored[KEY_SAMPLE_RATE] as? Int)?.let { put("sampleRate", it) }
                (stored[KEY_SELECTED_DECODER] as? String)?.let { put("selectedDecoder", it) }
                (stored[KEY_PASSTHROUGH] as? Boolean)?.let { put("passthroughEnabled", it) }
                (stored[KEY_DOWNMIX] as? Boolean)?.let { put("downmixEnabled", it) }
                (stored[KEY_NORMALIZATION] as? Boolean)?.let { put("normalizationEnabled", it) }
                (stored[KEY_UI_STATE] as? String)?.let { put("uiState", it) }
                (stored[KEY_PLAYER] as? String)?.let { put("player", it) }
            }
        }
    }
}
