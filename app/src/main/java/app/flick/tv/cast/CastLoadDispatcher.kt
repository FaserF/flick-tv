// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.content.Intent
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import org.json.JSONArray

/**
 * Routes incoming encrypted [CastCommand.Load] payloads to the active local playback target.
 */
internal object CastLoadDispatcher {
    fun dispatch(
        context: Context,
        command: CastCommand.Load,
        videoBackendPreference: String,
        playbackController: FaserfPlaybackController,
        sendError: (CastEvent.Error) -> Unit,
    ) {
        when (val item = command.item) {
            is CastItem.MusicQueue -> {
                val tracks = parseMusicTracks(item)
                val target = tracks.getOrNull(item.startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))) ?: return
                playbackController.playTrack(target, tracks)
                if (item.startMs > 0L) playbackController.seekToMs(item.startMs)
            }
            is CastItem.YouTubeVideo -> {
                val backend = VideoBridgeResolver.resolveActiveBackend(context, videoBackendPreference)
                if (backend == null) {
                    sendError(CastEvent.Error("no_video_backend", "No supported video backend installed"))
                    return
                }
                val intent = VideoBridgeIntentBuilder.buildVideoPlayIntent(
                    backend = backend,
                    urlOrId = item.videoId,
                    startSeconds = item.startMs / 1000L,
                    finishOnEnded = true,
                )
                runCatching { context.startActivity(intent) }
                    .onFailure { FaserfLogger.w("CastReceiver", "YouTube cast launch failed for ${item.videoId}", it) }
            }
            is CastItem.Video -> {
                val intent = CinemaPlayerIntentBuilder.playItem(
                    context = context,
                    serverId = command.access.serverId,
                    itemId = item.itemId,
                    mediaSourceId = item.mediaSourceId,
                    startMs = item.startMs,
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
                    .onFailure { FaserfLogger.w("CastReceiver", "Cinema cast launch failed for ${item.itemId}", it) }
            }
            is CastItem.LiveTv -> {
                val intent = CinemaPlayerIntentBuilder.playLiveChannel(
                    context = context,
                    serverId = command.access.serverId,
                    channelId = item.channelId,
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
                    .onFailure { FaserfLogger.w("CastReceiver", "Live TV cast launch failed for ${item.channelId}", it) }
            }
        }
    }

    private fun parseMusicTracks(item: CastItem.MusicQueue): List<PlaybackTrack> {
        val meta = item.tracksMetaJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { i ->
                    val o = arr.optJSONObject(i) ?: return@List null
                    PlaybackTrack(
                        id = o.optString("id"),
                        uri = o.optString("uri"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        artworkUrl = o.optString("artworkUrl").ifBlank { o.optString("artwork_url") },
                        durationMs = o.optLong("durationMs", o.optLong("duration_ms", 0L)),
                        source = o.optString("source").ifBlank { item.provider.orEmpty() },
                    )
                }.filterNotNull()
            }.onFailure { FaserfLogger.w("CastReceiver", "Failed parsing tracksMetaJson", it) }.getOrNull()
        }
        return meta?.takeIf { it.isNotEmpty() } ?: item.trackIds.map {
            PlaybackTrack(id = it, title = item.title.orEmpty(), source = item.provider.orEmpty())
        }
    }
}
