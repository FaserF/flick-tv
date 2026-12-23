package de.faserf.mediahub.service

import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.engine.CrossfadeFilterAudioProcessor
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Unified Media3 `MediaLibraryService` exposing authenticated `/api/v1/audio/stream`
 * playback via OkHttpDataSource, live browse trees for Android Auto / System UI,
 * and DSP via [CrossfadeFilterAudioProcessor].
 */
@UnstableApi
class FaserfMediaLibraryService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null
    private val dspProcessor = CrossfadeFilterAudioProcessor()
    private lateinit var configStore: EcosystemConfigStore

    override fun onCreate() {
        super.onCreate()
        configStore = EcosystemConfigStore(this)
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val token = configStore.current.mediaHubToken.trim()
                val req = if (token.isNotBlank() && chain.request().header("Authorization") == null) {
                    chain.request().newBuilder().header("Authorization", "Bearer $token").build()
                } else {
                    chain.request()
                }
                chain.proceed(req)
            }
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(okHttp)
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
        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.skipSilenceEnabled = configStore.current.skipSilence
        mediaLibrarySession = MediaLibrarySession.Builder(
            this,
            player,
            FaserfLibraryCallback { FaserfPlaybackController.getOrCreate(this, configStore) },
        ).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onDestroy() {
        mediaLibrarySession?.run {
            player.release()
            release()
        }
        mediaLibrarySession = null
        super.onDestroy()
    }

    private class FaserfLibraryCallback(
        private val controllerProvider: () -> FaserfPlaybackController,
    ) : MediaLibrarySession.Callback {
        private val rootItem = MediaItem.Builder()
            .setMediaId(ROOT_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("FaserF Media Hub")
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build(),
            )
            .build()

        private val rootChildren = ImmutableList.of(
            folder("for_you", "For You"),
            folder("liked_songs", "Liked Songs"),
            folder("queue", "Up Next Queue"),
            folder("offline_downloads", "Offline Downloads"),
        )

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (parentId == ROOT_ID) {
                return Futures.immediateFuture(LibraryResult.ofItemList(rootChildren, params))
            }
            val ctrl = controllerProvider()
            val ui = ctrl.uiState.value
            val tracks: List<PlaybackTrack> = when (parentId) {
                "for_you" -> ui.homeShelves.flatMap { it.items }.ifEmpty { ui.queue }
                "liked_songs" -> ui.libraryTracks
                "queue" -> ui.queue
                else -> emptyList()
            }
            val items = ImmutableList.copyOf(tracks.take(pageSize.coerceIn(1, 100)).map { track ->
                val streamUri = ctrl.api.audioStreamUrl(track.id)
                MediaItem.Builder()
                    .setMediaId(track.id)
                    .setUri(streamUri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(track.title)
                            .setArtist(track.artist)
                            .setAlbumTitle(track.album)
                            .setArtworkUri(track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .build(),
                    )
                    .build()
            })
            return Futures.immediateFuture(LibraryResult.ofItemList(items, params))
        }

        private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .build(),
            )
            .build()
    }

    companion object {
        const val ROOT_ID = "faserf_media_root"
    }
}
