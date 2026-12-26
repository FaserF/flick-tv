// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.toPlaybackTrack
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

internal data class DspCommandRequest(
    val enabled: Boolean,
    val presetName: String,
    val gainsJson: String,
    val preampDb: Double,
    val dspSceneId: String,
    val autoEqId: String,
    val karaokeMode: String,
    val skipSilence: Boolean,
    val linearGain: Double,
)

/**
 * Enhanced Media3 `MediaLibrarySession.Callback` powering Android Auto (`<uses name="media"/>`):
 * - Browse root including Radio & Local Audio folders
 * - Voice/text search via `onSearch` & `onGetSearchResult`
 * - Custom actions: Like, Shuffle, Repeat, Start Radio, Preload Next, Crossfade, and full Custom EQ DSP
 */
@UnstableApi
internal class FaserfLibraryCallback(
    private val controllerProvider: () -> FaserfPlaybackController,
    private val onApplyDsp: (DspCommandRequest) -> Unit,
    private val onRegisterHeaders: (url: String, headersJson: String) -> Unit,
    private val onSetVolume: (Float) -> Unit,
    private val onPreloadNext: (item: MediaItem, speed: Float, pitch: Float) -> Unit = { _, _, _ -> },
    private val onStartCrossfade: (durationMs: Long, styleName: String) -> Unit = { _, _ -> },
) : MediaLibraryService.MediaLibrarySession.Callback {

    private val rootItem = MediaItem.Builder()
        .setMediaId(FaserfMediaLibraryService.ROOT_ID)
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
        folder("server_music", "Jellyfin & Emby"),
        folder("radio", "Live Radio"),
        folder("local_audio", "Local Audio"),
        folder("queue", "Up Next Queue"),
        folder("offline_downloads", "Offline Downloads"),
    )

    private fun aggregateAllTracks(ctrl: FaserfPlaybackController): List<PlaybackTrack> {
        val ui = ctrl.uiState.value
        val radioTracks = ui.radioStations.map { st ->
            PlaybackTrack(
                id = "radio:${st.stationUuid}",
                uri = st.streamUrl,
                title = st.name,
                artist = st.country.ifBlank { "Live Radio" },
                album = "Radio",
                artworkUrl = st.favicon,
                source = "radio",
            )
        }
        val localTracks = ui.localTracks.map { loc ->
            PlaybackTrack(
                id = loc.id,
                uri = loc.uri,
                title = loc.title,
                artist = loc.artist,
                album = "Local Audio",
                durationMs = loc.durationMs,
                source = "local",
            )
        }
        return (ui.queue + ui.libraryTracks + ui.serverMusic.tracks + ui.searchResults +
            ui.homeShelves.flatMap { it.items } + radioTracks + localTracks)
            .distinctBy { it.id }
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
        .setAvailableSessionCommands(
            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_DSP, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_HEADERS, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_VOLUME, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_PRELOAD_NEXT, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_START_CROSSFADE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_TOGGLE_LIKE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_CYCLE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_START_RADIO, Bundle.EMPTY))
                .build(),
        )
        .build()

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val ctrl = controllerProvider()
        when (customCommand.customAction) {
            FaserfMediaLibraryService.CMD_SET_DSP -> onApplyDsp(
                DspCommandRequest(
                    enabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_DSP_ENABLED, false),
                    presetName = args.getString(FaserfMediaLibraryService.EXTRA_EQ_PRESET).orEmpty(),
                    gainsJson = args.getString(FaserfMediaLibraryService.EXTRA_EQ_GAINS_JSON).orEmpty(),
                    preampDb = args.getDouble(FaserfMediaLibraryService.EXTRA_EQ_PREAMP_DB, 0.0),
                    dspSceneId = args.getString(FaserfMediaLibraryService.EXTRA_DSP_SCENE_ID).orEmpty(),
                    autoEqId = args.getString(FaserfMediaLibraryService.EXTRA_AUTO_EQ_ID).orEmpty(),
                    karaokeMode = args.getString(FaserfMediaLibraryService.EXTRA_KARAOKE_MODE).orEmpty(),
                    skipSilence = args.getBoolean(FaserfMediaLibraryService.EXTRA_SKIP_SILENCE, false),
                    linearGain = args.getDouble(FaserfMediaLibraryService.EXTRA_LINEAR_GAIN, 1.0),
                ),
            )
            FaserfMediaLibraryService.CMD_SET_HEADERS -> {
                val url = args.getString(FaserfMediaLibraryService.EXTRA_URL).orEmpty()
                val json = args.getString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON).orEmpty()
                if (url.isNotBlank() && json.isNotBlank()) onRegisterHeaders(url, json)
            }
            FaserfMediaLibraryService.CMD_SET_VOLUME -> onSetVolume(args.getFloat(FaserfMediaLibraryService.EXTRA_VOLUME, 1f))
            FaserfMediaLibraryService.CMD_PRELOAD_NEXT -> {
                val url = args.getString(FaserfMediaLibraryService.EXTRA_URL).orEmpty()
                if (url.isNotBlank()) {
                    val item = MediaItem.Builder()
                        .setMediaId(args.getString(FaserfMediaLibraryService.EXTRA_TRACK_ID).orEmpty())
                        .setUri(url)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(args.getString(FaserfMediaLibraryService.EXTRA_TITLE).orEmpty())
                                .setArtist(args.getString(FaserfMediaLibraryService.EXTRA_ARTIST).orEmpty())
                                .setArtworkUri(args.getString(FaserfMediaLibraryService.EXTRA_ARTWORK_URL)?.takeIf { it.isNotBlank() }?.let(Uri::parse))
                                .build(),
                        )
                        .build()
                    onPreloadNext(
                        item,
                        args.getFloat(FaserfMediaLibraryService.EXTRA_SPEED, 1f),
                        args.getFloat(FaserfMediaLibraryService.EXTRA_PITCH, 1f),
                    )
                }
            }
            FaserfMediaLibraryService.CMD_START_CROSSFADE -> onStartCrossfade(
                args.getLong(FaserfMediaLibraryService.EXTRA_CROSSFADE_MS, 4_000L),
                args.getString(FaserfMediaLibraryService.EXTRA_TRANSITION_STYLE).orEmpty(),
            )
            FaserfMediaLibraryService.CMD_TOGGLE_LIKE -> ctrl.toggleLikeTrack()
            FaserfMediaLibraryService.CMD_TOGGLE_SHUFFLE -> ctrl.toggleShuffle()
            FaserfMediaLibraryService.CMD_CYCLE_REPEAT -> ctrl.cycleRepeatMode()
            FaserfMediaLibraryService.CMD_START_RADIO -> {
                val first = ctrl.uiState.value.radioStations.firstOrNull()
                if (first != null) {
                    val tr = PlaybackTrack("radio:${first.stationUuid}", first.streamUrl, first.name, first.country.ifBlank { "Live Radio" }, "Radio", first.favicon, 0L, "radio")
                    ctrl.playTrack(tr, listOf(tr))
                } else {
                    ctrl.refreshRadioTop()
                }
            }
            else -> return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId == FaserfMediaLibraryService.ROOT_ID) {
            return Futures.immediateFuture(LibraryResult.ofItemList(rootChildren, params))
        }
        val ctrl = controllerProvider()
        val ui = ctrl.uiState.value
        val tracks: List<PlaybackTrack> = when (parentId) {
            "for_you" -> ui.homeShelves.flatMap { it.items }.ifEmpty { ui.queue }
            "liked_songs" -> aggregateAllTracks(ctrl).filter { it.id in ui.likedTrackIds }
            "server_music" -> ui.serverMusic.tracks
            "radio" -> ui.radioStations.map { st ->
                PlaybackTrack("radio:${st.stationUuid}", st.streamUrl, st.name, st.country.ifBlank { "Live Radio" }, "Radio", st.favicon, 0L, "radio")
            }
            "local_audio" -> ui.localTracks.map { loc ->
                PlaybackTrack(loc.id, loc.uri, loc.title, loc.artist, "Local Audio", "", loc.durationMs, "local")
            }
            "queue" -> ui.queue
            "offline_downloads" -> aggregateAllTracks(ctrl).filter {
                it.uri.startsWith("file://") || it.uri.startsWith("content://")
            }
            else -> emptyList()
        }
        val safePageSize = pageSize.coerceIn(1, 100)
        val fromIdx = (page * safePageSize).coerceAtLeast(0)
        val pageSlice = if (fromIdx < tracks.size) tracks.subList(fromIdx, (fromIdx + safePageSize).coerceAtMost(tracks.size)) else emptyList()
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(pageSlice.map { toMediaItem(ctrl, it) }), params))
    }

    private val remoteSearchCache = ConcurrentHashMap<String, List<PlaybackTrack>>()

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        val ctrl = controllerProvider()
        val key = query.trim().lowercase()
        val localCount = filterTracksByQuery(ctrl, query).size
        session.notifySearchResultChanged(browser, query, localCount, params)
        if (key.isNotEmpty()) {
            ctrl.scope.launch {
                val remote = runCatching {
                    ctrl.multiProviderApi.searchFiltered(
                        query = query.trim(),
                        limit = 30,
                        source = ctrl.uiState.value.activeProviderFilter.apiProvider,
                    ).items.map { it.toPlaybackTrack() }
                }.getOrDefault(emptyList())
                if (remote.isNotEmpty()) {
                    remoteSearchCache[key] = remote
                    val merged = (remote + filterTracksByQuery(ctrl, query)).distinctBy { it.id }
                    session.notifySearchResultChanged(browser, query, merged.size, params)
                }
            }
        }
        return Futures.immediateFuture(LibraryResult.ofVoid(params))
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val ctrl = controllerProvider()
        val key = query.trim().lowercase()
        val remote = remoteSearchCache[key].orEmpty()
        val matches = (remote + filterTracksByQuery(ctrl, query)).distinctBy { it.id }
        val safePageSize = pageSize.coerceIn(1, 100)
        val fromIdx = (page * safePageSize).coerceAtLeast(0)
        val slice = if (fromIdx < matches.size) matches.subList(fromIdx, (fromIdx + safePageSize).coerceAtMost(matches.size)) else emptyList()
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(slice.map { toMediaItem(ctrl, it) }), params))
    }

    private fun filterTracksByQuery(ctrl: FaserfPlaybackController, query: String): List<PlaybackTrack> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return aggregateAllTracks(ctrl).filter {
            it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle)
        }
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val ctrl = controllerProvider()
        return Futures.immediateFuture(mediaItems.map { resolveIncomingItem(ctrl, it) }.toMutableList())
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val ctrl = controllerProvider()
        val resolved = mediaItems.map { resolveIncomingItem(ctrl, it) }
        val safeIndex = if (resolved.isEmpty()) 0 else startIndex.coerceIn(0, resolved.lastIndex)
        return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(resolved, safeIndex, startPositionMs.coerceAtLeast(0L)))
    }

    private fun resolveIncomingItem(ctrl: FaserfPlaybackController, item: MediaItem): MediaItem {
        val existingUri = item.localConfiguration?.uri
        if (existingUri != null && existingUri.toString().isNotBlank()) return item
        val id = item.mediaId.trim()
        if (id.isBlank()) return item
        aggregateAllTracks(ctrl).firstOrNull { it.id == id }?.let { return toMediaItem(ctrl, it) }
        val fallbackUrl = runCatching {
            val stream = runBlocking { ctrl.multiProviderApi.resolveStreamUrl(trackId = id, provider = MusicSourceProvider.ALL) }
            stream?.url?.takeIf { it.isNotBlank() } ?: ctrl.api.audioStreamUrl(id)
        }.onFailure { FaserfLogger.w(TAG, "Failed resolving mediaId=$id", it) }.getOrNull() ?: ctrl.api.audioStreamUrl(id)
        return item.buildUpon().setUri(fallbackUrl).build()
    }

    private fun toMediaItem(ctrl: FaserfPlaybackController, track: PlaybackTrack): MediaItem {
        val provider = MusicSourceProvider.fromRaw(track.source)
        val uri = when {
            track.uri.startsWith("file://") || track.uri.startsWith("content://") -> track.uri
            track.uri.startsWith("http://") || track.uri.startsWith("https://") -> track.uri
            provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY -> {
                val effectiveBitrate = de.faserf.mediahub.controller.MusicNetworkBitratePolicy.resolveEffectivePreset(ctrl.appContext, ctrl.manualBitrateOverride)
                ctrl.serverMusicRepo.buildStreamUrl(track.id, effectiveBitrate) ?: ctrl.api.audioStreamUrl(track.id)
            }
            else -> ctrl.api.audioStreamUrl(track.id)
        }
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uri)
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

    private companion object {
        const val TAG = "FaserfLibraryCallback"
    }
}
