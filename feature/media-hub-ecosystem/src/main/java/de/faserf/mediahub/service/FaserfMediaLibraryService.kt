// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.FaserfMediaSessionController
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaHubDspEngine
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified Media3 `MediaLibraryService` backed by [DualDeckPlayerEngine] (Deck A + Deck B)
 * for true gapless preload, smooth DJ crossfades, live Custom 10-band EQ + 24 DSP scenes +
 * AutoEq profiles, authenticated `OkHttpDataSource`, Android Auto browse/search/custom actions,
 * and `faserf-app://music` session launch intent.
 */
@UnstableApi
class FaserfMediaLibraryService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var dualDeck: DualDeckPlayerEngine? = null
    private var standbyController: FaserfMediaSessionController? = null
    private var standbyListenerPlayer: Player? = null
    private val standbyPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            standbyController?.notifyPlaybackState(isPlaying)
        }
    }
    private val urlHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private lateinit var configStore: EcosystemConfigStore

    override fun onCreate() {
        super.onCreate()
        configStore = EcosystemConfigStore.get(this)
        val okHttp = FaserfHttpPool.client(connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
            .newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val reqUrl = req.url.toString()
                val resolved = MusicStreamAuthPolicy.resolveHeadersForRequest(
                    requestUrl = reqUrl,
                    explicitHeaders = urlHeaders[reqUrl].orEmpty(),
                    hasExplicitAuthorization = req.header("Authorization") != null,
                    mediaHubUrl = configStore.current.mediaHubUrl,
                    mediaHubToken = configStore.current.mediaHubToken,
                    jellyfinUrl = configStore.current.jellyfinUrl,
                    jellyfinToken = configStore.current.jellyfinApiKey,
                )
                val builder = req.newBuilder()
                resolved.forEach { (k, v) -> builder.header(k, v) }
                chain.proceed(builder.build())
            }
            .build()

        val dataSourceFactory = MusicOfflineCacheProvider.wrapDataSourceFactory(
            context = this,
            upstream = OkHttpDataSource.Factory(okHttp),
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val engine = DualDeckPlayerEngine(this, mediaSourceFactory, audioAttributes)
        engine.initFlatIfNeeded()
        dualDeck = engine

        val initialPreset = MediaHubDspEngine.resolveEqPreset(
            presetName = configStore.current.eqPresetName,
            gainsJson = "",
        )
        engine.applyDsp(
            preset = initialPreset,
            enabled = initialPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 },
            skipSilence = configStore.current.skipSilence,
        )

        val controllerProvider = { FaserfPlaybackController.getOrCreate(this, configStore) }
        val forwardingPlayer = object : ForwardingPlayer(engine.activePlayer) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(COMMAND_SEEK_TO_NEXT)
                    .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(COMMAND_SEEK_TO_PREVIOUS)
                    .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                -> true
                else -> super.isCommandAvailable(command)
            }

            override fun seekToNext() {
                if (super.hasNextMediaItem()) super.seekToNext()
                else controllerProvider().skipNext()
            }

            override fun seekToNextMediaItem() {
                if (super.hasNextMediaItem()) super.seekToNextMediaItem()
                else controllerProvider().skipNext()
            }

            override fun seekToPrevious() {
                if (currentPosition > 3_000L) super.seekTo(0L)
                else if (super.hasPreviousMediaItem()) super.seekToPrevious()
                else controllerProvider().skipPrevious()
            }

            override fun seekToPreviousMediaItem() {
                if (super.hasPreviousMediaItem()) super.seekToPreviousMediaItem()
                else controllerProvider().skipPrevious()
            }
        }

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://music")).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val callback = FaserfLibraryCallback(
            controllerProvider = controllerProvider,
            onApplyDsp = { req ->
                val resolved = MediaHubDspEngine.resolveEqPreset(
                    presetName = req.presetName,
                    gainsJson = req.gainsJson,
                    preampDb = req.preampDb,
                    dspSceneId = req.dspSceneId,
                    autoEqId = req.autoEqId,
                )
                val ctrl = controllerProvider()
                val uiLab = ctrl.uiState.value.audioLab
                engine.applyDsp(
                    preset = resolved,
                    enabled = req.enabled,
                    skipSilence = req.skipSilence,
                    linearGain = req.linearGain,
                    dspSceneId = req.dspSceneId.ifBlank { uiLab.dspSceneId },
                    karaokeMode = req.karaokeMode.ifBlank { uiLab.karaokeMode.name },
                    lufsTargetDb = uiLab.lufsTarget,
                    hardwareOffload = uiLab.hardwareOffload,
                    onLiveSpectral = { report ->
                        ctrl._uiState.value = ctrl._uiState.value.copy(spectralReport = report)
                    },
                )
            },
            onRegisterHeaders = { url, headersJson ->
                runCatching {
                    val obj = JSONObject(headersJson)
                    val map = buildMap {
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            put(k, obj.optString(k))
                        }
                    }
                    if (urlHeaders.size > MAX_CACHED_URL_HEADERS) urlHeaders.clear()
                    urlHeaders[url] = map
                }.onFailure {
                    FaserfLogger.w(TAG, "Invalid headers JSON for $url", it)
                }
            },
            onSetVolume = { vol -> engine.setMasterVolume(vol) },
            onPreloadNext = { item, speed, pitch -> engine.preloadStandby(item, speed, pitch) },
            onStartCrossfade = { durationMs, styleName ->
                val style = runCatching { TransitionStyle.valueOf(styleName) }.getOrDefault(TransitionStyle.SMART)
                engine.startCrossfade(durationMs, style)
            },
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, forwardingPlayer, callback)
            .setSessionActivity(sessionActivityIntent)
            .build()
        standbyController = FaserfMediaSessionController(
            context = this,
            onPausePlayback = {
                dualDeck?.activePlayer?.pause()
                FaserfLogger.i(TAG, "Paused FaserfMediaLibraryService on TV standby/HDMI disconnect")
            },
            onSuspendPolling = {},
        ).also { it.start() }
        standbyListenerPlayer = engine.activePlayer
        engine.activePlayer.addListener(standbyPlayerListener)
        standbyController?.notifyPlaybackState(engine.activePlayer.isPlaying)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onDestroy() {
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = null
        standbyController?.stop()
        standbyController = null
        urlHeaders.clear()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        dualDeck?.release()
        dualDeck = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FaserfMediaLibSvc"
        private const val MAX_CACHED_URL_HEADERS = 64
        const val ROOT_ID = "faserf_media_root"

        const val CMD_SET_DSP = "de.faserf.mediahub.CMD_SET_DSP"
        const val EXTRA_DSP_ENABLED = "dsp_enabled"
        const val EXTRA_EQ_PRESET = "eq_preset"
        const val EXTRA_EQ_GAINS_JSON = "eq_gains_json"
        const val EXTRA_EQ_PREAMP_DB = "eq_preamp_db"
        const val EXTRA_DSP_SCENE_ID = "dsp_scene_id"
        const val EXTRA_AUTO_EQ_ID = "auto_eq_id"
        const val EXTRA_KARAOKE_MODE = "karaoke_mode"
        const val EXTRA_SKIP_SILENCE = "skip_silence"
        const val EXTRA_LINEAR_GAIN = "linear_gain"

        const val CMD_SET_HEADERS = "de.faserf.mediahub.CMD_SET_HEADERS"
        const val EXTRA_URL = "url"
        const val EXTRA_HEADERS_JSON = "headers_json"

        const val CMD_SET_VOLUME = "de.faserf.mediahub.CMD_SET_VOLUME"
        const val EXTRA_VOLUME = "volume"

        const val CMD_PRELOAD_NEXT = "de.faserf.mediahub.CMD_PRELOAD_NEXT"
        const val EXTRA_TRACK_ID = "track_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_ARTWORK_URL = "artwork_url"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_PITCH = "pitch"

        const val CMD_START_CROSSFADE = "de.faserf.mediahub.CMD_START_CROSSFADE"
        const val EXTRA_CROSSFADE_MS = "crossfade_ms"
        const val EXTRA_TRANSITION_STYLE = "transition_style"

        const val CMD_TOGGLE_LIKE = "de.faserf.mediahub.CMD_TOGGLE_LIKE"
        const val CMD_TOGGLE_SHUFFLE = "de.faserf.mediahub.CMD_TOGGLE_SHUFFLE"
        const val CMD_CYCLE_REPEAT = "de.faserf.mediahub.CMD_CYCLE_REPEAT"
        const val CMD_START_RADIO = "de.faserf.mediahub.CMD_START_RADIO"
    }
}
