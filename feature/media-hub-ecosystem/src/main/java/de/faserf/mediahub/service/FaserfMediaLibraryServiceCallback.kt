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
import kotlinx.coroutines.runBlocking

/**
 * Media3 `MediaLibrarySession.Callback` powering Android Auto (`<uses name="media"/>`),
 * System UI media browsing, custom DSP/header/volume session commands, and multi-provider
 * `onAddMediaItems` / `onSetMediaItems` resolution across Jellyfin, MediaHub, Radio, and Offline.
 */
@UnstableApi
internal class FaserfLibraryCallback(
    private val controllerProvider: () -> FaserfPlaybackController,
    private val onApplyDsp: (enabled: Boolean, presetName: String, skipSilence: Boolean, linearGain: Double) -> Unit,
    private val onRegisterHeaders: (url: String, headersJson: String) -> Unit,
    private val onSetVolume: (Float) -> Unit,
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
        folder("radio", "Radio & Streams"),
        folder("queue", "Up Next Queue"),
        folder("offline_downloads", "Offline Downloads"),
    )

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
                .build(),
        )
        .build()

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            FaserfMediaLibraryService.CMD_SET_DSP -> onApplyDsp(
                args.getBoolean(FaserfMediaLibraryService.EXTRA_DSP_ENABLED, false),
                args.getString(FaserfMediaLibraryService.EXTRA_EQ_PRESET).orEmpty(),
                args.getBoolean(FaserfMediaLibraryService.EXTRA_SKIP_SILENCE, false),
                args.getDouble(FaserfMediaLibraryService.EXTRA_LINEAR_GAIN, 1.0),
            )
            FaserfMediaLibraryService.CMD_SET_HEADERS -> {
                val url = args.getString(FaserfMediaLibraryService.EXTRA_URL).orEmpty()
                val json = args.getString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON).orEmpty()
                if (url.isNotBlank() && json.isNotBlank()) onRegisterHeaders(url, json)
            }
            FaserfMediaLibraryService.CMD_SET_VOLUME -> {
                onSetVolume(args.getFloat(FaserfMediaLibraryService.EXTRA_VOLUME, 1f))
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
            "liked_songs" -> ui.libraryTracks
            "server_music" -> ui.serverMusic.tracks
            "radio" -> (ui.libraryTracks + ui.homeShelves.flatMap { it.items })
                .filter { it.source.contains("radio", ignoreCase = true) || it.uri.startsWith("http") }
            "queue" -> ui.queue
            "offline_downloads" -> ui.libraryTracks.filter {
                it.uri.startsWith("file://") || it.uri.startsWith("content://")
            }
            else -> emptyList()
        }
        val safePageSize = pageSize.coerceIn(1, 100)
        val fromIdx = (page * safePageSize).coerceAtLeast(0)
        val pageSlice = if (fromIdx < tracks.size) {
            tracks.subList(fromIdx, (fromIdx + safePageSize).coerceAtMost(tracks.size))
        } else emptyList()
        val items = ImmutableList.copyOf(pageSlice.map { toMediaItem(ctrl, it) })
        return Futures.immediateFuture(LibraryResult.ofItemList(items, params))
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val ctrl = controllerProvider()
        val resolved = mediaItems.map { resolveIncomingItem(ctrl, it) }.toMutableList()
        return Futures.immediateFuture(resolved)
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
        return Futures.immediateFuture(
            MediaSession.MediaItemsWithStartPosition(resolved, safeIndex, startPositionMs.coerceAtLeast(0L)),
        )
    }

    private fun resolveIncomingItem(ctrl: FaserfPlaybackController, item: MediaItem): MediaItem {
        val existingUri = item.localConfiguration?.uri
        if (existingUri != null && existingUri.toString().isNotBlank()) return item
        val id = item.mediaId.trim()
        if (id.isBlank()) return item
        val ui = ctrl.uiState.value
        val track = (ui.queue + ui.libraryTracks + ui.serverMusic.tracks + ui.searchResults + ui.homeShelves.flatMap { it.items })
            .firstOrNull { it.id == id }
        if (track != null) return toMediaItem(ctrl, track)
        val fallbackUrl = runCatching {
            val stream = runBlocking {
                ctrl.multiProviderApi.resolveStreamUrl(trackId = id, provider = MusicSourceProvider.ALL)
            }
            stream?.url?.takeIf { it.isNotBlank() } ?: ctrl.api.audioStreamUrl(id)
        }.onFailure {
            FaserfLogger.w(TAG, "Failed resolving mediaId=$id", it)
        }.getOrNull() ?: ctrl.api.audioStreamUrl(id)
        return item.buildUpon().setUri(fallbackUrl).build()
    }

    private fun toMediaItem(ctrl: FaserfPlaybackController, track: PlaybackTrack): MediaItem {
        val provider = MusicSourceProvider.fromRaw(track.source)
        val uri = when {
            track.uri.startsWith("file://") || track.uri.startsWith("content://") -> track.uri
            track.uri.startsWith("http://") || track.uri.startsWith("https://") -> track.uri
            provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY -> {
                val effectiveBitrate = de.faserf.mediahub.controller.MusicNetworkBitratePolicy.resolveEffectivePreset(
                    ctrl.appContext,
                    ctrl.manualBitrateOverride,
                )
                ctrl.serverMusicRepo.buildStreamUrl(track.id, effectiveBitrate)
                    ?: ctrl.api.audioStreamUrl(track.id)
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
