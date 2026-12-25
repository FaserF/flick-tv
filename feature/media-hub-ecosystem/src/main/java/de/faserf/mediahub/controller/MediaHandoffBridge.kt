// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.mediacore.resolvers.CrossServiceLinkResolver
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediacore.video.AudioVideoVersionAligner
import de.faserf.mediacore.video.InMemoryVideoOffsetStore
import de.faserf.mediacore.video.MediaModeHandoffPayload

/**
 * YouTube <-> YouTube Music 1-Engine symbiosis bridge powered by
 * [AudioVideoVersionAligner], [MediaModeHandoffPayload], and [CrossServiceLinkResolver].
 */
object MediaHandoffBridge {
    val offsetStore = InMemoryVideoOffsetStore()

    fun buildWatchVideoPayload(
        track: PlaybackTrack,
        positionMs: Long,
        queueIndex: Int = 0,
        explicitVideoId: String = "",
    ): MediaModeHandoffPayload {
        val parsed = CrossServiceLinkResolver.parse(track.uri)
        val candidateVideoId = explicitVideoId.ifBlank {
            parsed?.entityId?.takeIf { parsed.service.name.contains("YOUTUBE") }
                ?: track.id.takeIf { it.matches(Regex("^[A-Za-z0-9_-]{11}$")) }
                ?: track.id
        }
        val offsetMs = offsetStore.getOffset(track.id, candidateVideoId) ?: 0L
        return MediaModeHandoffPayload(
            trackId = track.id,
            videoId = candidateVideoId,
            positionMs = positionMs.coerceAtLeast(0L),
            source = track.source.ifBlank { "youtube_music" },
            queueIndex = queueIndex.coerceAtLeast(0),
            offsetMs = offsetMs,
        )
    }

    fun buildWatchVideoDeepLink(payload: MediaModeHandoffPayload): Uri {
        val alignedVideoPosMs = AudioVideoVersionAligner.audioToVideoPositionMs(
            audioPositionMs = payload.positionMs,
            offsetMs = payload.offsetMs,
        )
        return Uri.Builder()
            .scheme("faserf-app")
            .authority("media")
            .appendQueryParameter("tab", "video")
            .appendQueryParameter("video_id", payload.videoId)
            .appendQueryParameter("track_id", payload.trackId)
            .appendQueryParameter("position_ms", alignedVideoPosMs.toString())
            .appendQueryParameter("offset_ms", payload.offsetMs.toString())
            .appendQueryParameter("source", payload.source)
            .build()
    }

    fun buildArtistCrossLink(artistName: String, soundtrackHint: String = ""): Uri {
        val query = listOf(artistName.trim(), soundtrackHint.trim()).filter { it.isNotBlank() }.joinToString(" ")
        return Uri.Builder()
            .scheme("faserf-app")
            .authority("media")
            .appendQueryParameter("tab", "search")
            .appendQueryParameter("q", query)
            .build()
    }

    fun launchDeepLink(context: Context, uri: Uri): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun recordAlignedOffset(trackId: String, videoId: String, offsetMs: Long) {
        offsetStore.putOffset(trackId, videoId, offsetMs)
    }
}
