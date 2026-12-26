// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import app.flick.tv.apps.ContinueItem
import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.videohub.VideoHubItem
import java.net.URLEncoder

data class UnifiedMinusOneMediaItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String?,
    val kind: String, // cinema | video | music
    val payloadId: String,
    val serverId: String = "",
    val progress: Float = 0f,
    val videoIdForPreview: String? = null,
    val libraryName: String = "",
)

/**
 * Pure JVM-testable merger combining Cinema (`UnifiedContinueRepository`), Video Hub history,
 * Music Hub recent tracks, and Android `TvContract` Watch Next items for both TV Home and Phone Minus-One.
 */
object UnifiedContinueMerger {
    fun mergeForTv(
        cinemaEntries: List<UnifiedContinueEntry>,
        videoHistory: List<VideoHubItem>,
        recentTracks: List<PlaybackTrack>,
        tvWatchNext: List<ContinueItem>,
        ownPackage: String,
        limit: Int = 24,
    ): List<ContinueItem> {
        val out = mutableListOf<ContinueItem>()
        val seenKeys = mutableSetOf<String>()

        fun addIfUnique(key: String, item: ContinueItem) {
            if (out.size >= limit) return
            if (seenKeys.add(key.lowercase())) out.add(item)
        }

        cinemaEntries.forEachIndexed { idx, entry ->
            val rem = if (entry.durationMs > entry.positionMs && entry.durationMs > 0L) {
                ((entry.durationMs - entry.positionMs) / 60_000L).toInt().coerceAtLeast(1)
            } else 0
            val uri = entry.deepLinkUri.ifBlank {
                "faserf-app://cinema/play?id=${URLEncoder.encode(entry.id, "UTF-8")}&server=${URLEncoder.encode(entry.serverId, "UTF-8")}&startMs=${entry.positionMs}"
            }
            addIfUnique(
                "cinema:${entry.title.trim()}",
                ContinueItem(
                    id = 9_000_000L + idx,
                    packageName = ownPackage,
                    title = entry.title,
                    artwork = entry.imageUrl.takeIf { it.isNotBlank() },
                    fallbackArtwork = entry.fallbackImageUrl.takeIf { it.isNotBlank() },
                    posterArtwork = entry.posterUrl.takeIf { it.isNotBlank() },
                    intentUri = uri,
                    progress = entry.progress,
                    subtitle = entry.subtitle.ifBlank { entry.badgeLabel.ifBlank { "Cinema" } },
                    remainingMinutes = rem,
                    libraryName = entry.libraryName,
                    sourceKind = "cinema",
                    continuityMilestone = entry.continuityMilestone,
                    continuityBadge = entry.continuityBadge,
                    continuityHint = entry.continuityHint,
                ),
            )
        }

        videoHistory.take(6).forEachIndexed { idx, vid ->
            val vidId = vid.videoId.ifBlank { vid.id }
            addIfUnique(
                "video:${vid.title.trim()}",
                ContinueItem(
                    id = 9_100_000L + idx,
                    packageName = ownPackage,
                    title = vid.title,
                    artwork = vid.thumbnailUrl,
                    intentUri = "faserf-app://video/play?videoId=${URLEncoder.encode(vidId, "UTF-8")}",
                    progress = 0f,
                    subtitle = vid.channelName.orEmpty().ifBlank { "Video" },
                    sourceKind = "video",
                ),
            )
        }

        tvWatchNext.forEach { item ->
            addIfUnique("tv:${item.title.trim()}", item)
        }

        recentTracks.take(4).forEachIndexed { idx, track ->
            addIfUnique(
                "music:${track.title.trim()}",
                ContinueItem(
                    id = 9_200_000L + idx,
                    packageName = ownPackage,
                    title = track.title,
                    artwork = track.artworkUrl.takeIf { it.isNotBlank() },
                    intentUri = "faserf-app://music?trackId=${URLEncoder.encode(track.id, "UTF-8")}",
                    progress = 0f,
                    subtitle = listOf(track.artist, "Music").filter { it.isNotBlank() }.joinToString(" · "),
                    sourceKind = "music",
                ),
            )
        }

        return out
    }

    fun mergeForPhoneMinusOne(
        cinemaEntries: List<UnifiedContinueEntry>,
        videoItems: List<VideoHubItem>,
        recentTracks: List<PlaybackTrack>,
        limit: Int = 16,
        badgeMappingSpec: String = de.faserf.common.JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
    ): List<UnifiedMinusOneMediaItem> {
        val out = mutableListOf<UnifiedMinusOneMediaItem>()
        val seen = mutableSetOf<String>()
        fun addUnique(item: UnifiedMinusOneMediaItem) {
            if (out.size >= limit) return
            if (seen.add("${item.kind}:${item.title.trim().lowercase()}")) out.add(item)
        }
        cinemaEntries.take(8).forEach { e ->
            val libBadge = de.faserf.common.JellyfinLibraryBadgeMapper.resolveJellyfinBadge(e.libraryName, badgeMappingSpec)
            val resolvedSubtitle = listOf(libBadge, e.subtitle.ifBlank { e.badgeLabel }).filter { it.isNotBlank() }.joinToString(" · ")
            addUnique(
                UnifiedMinusOneMediaItem(
                    id = "cw_${e.id}",
                    title = e.title,
                    subtitle = resolvedSubtitle,
                    imageUrl = e.imageUrl.takeIf { it.isNotBlank() },
                    kind = "cinema",
                    payloadId = e.id,
                    serverId = e.serverId,
                    progress = e.progress,
                    libraryName = e.libraryName,
                ),
            )
        }
        videoItems.take(8).forEach { v ->
            val vid = v.videoId.ifBlank { v.id }
            addUnique(
                UnifiedMinusOneMediaItem(
                    id = "vid_$vid",
                    title = v.title,
                    subtitle = v.channelName.orEmpty().ifBlank { "Video" },
                    imageUrl = v.thumbnailUrl,
                    kind = "video",
                    payloadId = vid,
                    videoIdForPreview = v.videoId.ifBlank { v.watchUrl },
                ),
            )
        }
        recentTracks.take(4).forEach { t ->
            addUnique(
                UnifiedMinusOneMediaItem(
                    id = "mus_${t.source}_${t.id}",
                    title = t.title,
                    subtitle = listOf(t.artist, "Music").filter { it.isNotBlank() }.joinToString(" · "),
                    imageUrl = t.artworkUrl.takeIf { it.isNotBlank() },
                    kind = "music",
                    payloadId = t.id,
                ),
            )
        }
        return out
    }
}
