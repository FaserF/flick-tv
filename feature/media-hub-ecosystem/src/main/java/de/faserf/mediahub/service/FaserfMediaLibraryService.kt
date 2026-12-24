package de.faserf.mediahub.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.CrossfadeFilterAudioProcessor
import de.faserf.mediahub.controller.FaserfPlaybackController
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Unified Media3 `MediaLibraryService` exposing authenticated playback via `OkHttpDataSource`,
 * per-URL header forwarding, `ForwardingPlayer` lockscreen/Bluetooth Next & Previous commands,
 * Android Auto (`<uses name="media"/>`), `faserf-app://music` session launch intent,
 * and live DSP via [CrossfadeFilterAudioProcessor].
 */
@UnstableApi
class FaserfMediaLibraryService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null
    private val dspProcessor = CrossfadeFilterAudioProcessor()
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
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(dspProcessor))
                .build()
        }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val initialPreset = FaserfPlaybackController.EQ_PRESETS.firstOrNull {
            it.name.equals(configStore.current.eqPresetName, ignoreCase = true)
        } ?: BiquadFilterMath.flat10Band()
        dspProcessor.eqPreset = initialPreset
        dspProcessor.enabled = initialPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 }
        exoPlayer.skipSilenceEnabled = configStore.current.skipSilence

        val controllerProvider = { FaserfPlaybackController.getOrCreate(this, configStore) }
        val forwardingPlayer = object : ForwardingPlayer(exoPlayer) {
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
            onApplyDsp = { enabled, presetName, skipSilence, linearGain ->
                val preset = FaserfPlaybackController.EQ_PRESETS.firstOrNull {
                    it.name.equals(presetName, ignoreCase = true)
                } ?: dspProcessor.eqPreset
                dspProcessor.eqPreset = preset
                dspProcessor.linearGain = linearGain.coerceIn(0.0, 2.0)
                dspProcessor.enabled = enabled || preset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 }
                exoPlayer.skipSilenceEnabled = skipSilence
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
            onSetVolume = { vol ->
                exoPlayer.volume = vol.coerceIn(0f, 1f)
            },
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, forwardingPlayer, callback)
            .setSessionActivity(sessionActivityIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onDestroy() {
        urlHeaders.clear()
        mediaLibrarySession?.run {
            player.release()
            release()
        }
        mediaLibrarySession = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FaserfMediaLibSvc"
        private const val MAX_CACHED_URL_HEADERS = 64
        const val ROOT_ID = "faserf_media_root"

        const val CMD_SET_DSP = "de.faserf.mediahub.CMD_SET_DSP"
        const val EXTRA_DSP_ENABLED = "dsp_enabled"
        const val EXTRA_EQ_PRESET = "eq_preset"
        const val EXTRA_SKIP_SILENCE = "skip_silence"
        const val EXTRA_LINEAR_GAIN = "linear_gain"

        const val CMD_SET_HEADERS = "de.faserf.mediahub.CMD_SET_HEADERS"
        const val EXTRA_URL = "url"
        const val EXTRA_HEADERS_JSON = "headers_json"

        const val CMD_SET_VOLUME = "de.faserf.mediahub.CMD_SET_VOLUME"
        const val EXTRA_VOLUME = "volume"
    }
}
