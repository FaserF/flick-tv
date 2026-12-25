// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortPlaybackMode
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortProviderStatus
import de.faserf.shorts.ShortUrlParser
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.enhancements.DeArrowClient
import de.faserf.videoengine.enhancements.ReturnYouTubeDislikeClient
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videoengine.innertube.InnerTubeClient

/**
 * 100% native YouTube Shorts adapter backed by [InnerTubeClient].
 * Supports both authenticated (reusing `VideoAuthVault`) and fully anonymous personalized mode
 * driven by local vector seed topics (`"<topic> #shorts"`).
 */
class YouTubeShortsAdapter(
    private val innerTube: InnerTubeClient,
    private val hasVideoVaultAuth: () -> Boolean,
    private val sponsorBlock: SponsorBlockClient = SponsorBlockClient(),
    private val rydClient: ReturnYouTubeDislikeClient = ReturnYouTubeDislikeClient(),
    private val deArrowClient: DeArrowClient = DeArrowClient(),
) : ShortProviderAdapter {
    override val provider: ShortProvider = ShortProvider.YOUTUBE

    override suspend fun fetchFeed(
        seedTopics: List<String>,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val collected = linkedMapOf<String, ShortItem>()
        val nextCursor: String
        if (seedTopics.isNotEmpty() && cursor.isBlank()) {
            val seedQuery = "${seedTopics.take(2).joinToString(" ")} #shorts"
            val (seeded, _) = innerTube.search(seedQuery, anonymousOverride = anonymousMode)
            seeded.filter { it.isShort || it.durationSec in 1..75 }.forEach {
                collected.putIfAbsent(it.id, it.toShortItem())
            }
        }
        val (seqCards, seqNext) = if (cursor.isBlank()) {
            innerTube.reelWatchSequence(anonymousOverride = anonymousMode)
        } else {
            innerTube.browseShortsFeed(continuation = cursor, anonymousOverride = anonymousMode)
        }
        seqCards.forEach { collected.putIfAbsent(it.id, it.toShortItem()) }
        nextCursor = seqNext
        return collected.values.toList() to nextCursor
    }

    override suspend fun search(
        query: String,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val q = if (query.contains("#shorts", ignoreCase = true)) query else "$query #shorts"
        val (cards, next) = innerTube.search(q, continuation = cursor, anonymousOverride = anonymousMode)
        val filtered = cards.filter { it.isShort || it.durationSec in 0..90 }.ifEmpty { cards }
        return filtered.map { it.toShortItem() } to next
    }

    override suspend fun resolveByUrlOrId(
        urlOrId: String,
        anonymousMode: Boolean,
    ): ShortItem? {
        val id = ShortUrlParser.parse(urlOrId)?.takeIf { it.provider == ShortProvider.YOUTUBE }?.externalId
            ?: urlOrId.trim().takeIf { ID_REGEX.matches(it) }
            ?: return null
        val bundle = innerTube.reelItemWatch(id, anonymousOverride = anonymousMode)
            ?: return ShortItem(
                id = id,
                provider = ShortProvider.YOUTUBE,
                externalId = id,
                canonicalUrl = "https://www.youtube.com/shorts/$id",
                title = "",
                thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                playbackMode = ShortPlaybackMode.EMBEDDED_WEBVIEW,
                webFallbackUrl = "https://www.youtube.com/shorts/$id",
            )
        val bestStream = bundle.videoStreams
            .filter { it.isMuxed && it.url.isNotBlank() }
            .maxByOrNull { it.height }
            ?: bundle.videoStreams.firstOrNull { it.url.isNotBlank() }
        val streamUrl = bestStream?.url.orEmpty()
        val hlsUrl = bundle.hlsManifestUrl
        val mode = if (streamUrl.isNotBlank() || hlsUrl.isNotBlank()) {
            ShortPlaybackMode.NATIVE_MEDIA3
        } else {
            ShortPlaybackMode.EMBEDDED_WEBVIEW
        }
        return ShortItem(
            id = id,
            provider = ShortProvider.YOUTUBE,
            externalId = id,
            canonicalUrl = "https://www.youtube.com/shorts/$id",
            title = bundle.title,
            description = bundle.description,
            creatorId = bundle.channelId,
            creatorName = bundle.channelName,
            thumbnailUrl = bundle.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" },
            hashtags = extractHashtags("${bundle.title} ${bundle.description}"),
            durationSec = bundle.durationSec.toInt().coerceAtLeast(0),
            viewCountText = if (bundle.viewCount > 0L) bundle.viewCount.toString() else "",
            playbackMode = mode,
            streamUrl = streamUrl,
            hlsUrl = hlsUrl,
            dashMpdXml = bundle.dashManifestXml,
            webFallbackUrl = "https://www.youtube.com/shorts/$id",
            commentsContinuation = bundle.commentsContinuation,
        )
    }

    suspend fun enrichMeta(videoId: String): YoutubeEnrichment {
        val votes = runCatching { rydClient.fetchVotes(videoId) }.getOrNull()
        val segments = runCatching { sponsorBlock.fetchSegments(videoId) }.getOrDefault(emptyList())
        val deArrow = runCatching { deArrowClient.fetchBranding(videoId) }.getOrNull()
        return YoutubeEnrichment(
            likes = votes?.likes ?: -1L,
            dislikes = votes?.dislikes ?: -1L,
            sponsorSegments = segments.map { ((it.startSec * 1000.0).toLong() to (it.endSec * 1000.0).toLong()) },
            cleanTitle = deArrow?.title.orEmpty(),
        )
    }

    override fun status(anonymousMode: Boolean): ShortProviderStatus = ShortProviderStatus(
        provider = ShortProvider.YOUTUBE,
        authenticated = !anonymousMode && hasVideoVaultAuth(),
        anonymousAvailable = true,
        requiresLoginChallenge = false,
        statusMessage = if (anonymousMode) "Anonymous (on-device)" else if (hasVideoVaultAuth()) "Connected (Video Vault)" else "Anonymous (default)",
    )

    private fun VideoFeedCard.toShortItem(): ShortItem = ShortItem(
        id = id,
        provider = ShortProvider.YOUTUBE,
        externalId = id,
        canonicalUrl = "https://www.youtube.com/shorts/$id",
        title = title,
        creatorId = channelId,
        creatorName = channelName,
        thumbnailUrl = thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" },
        hashtags = extractHashtags(title),
        durationSec = durationSec.toInt().coerceAtLeast(0),
        viewCountText = viewCountText,
        playbackMode = ShortPlaybackMode.NATIVE_MEDIA3,
        webFallbackUrl = "https://www.youtube.com/shorts/$id",
    )

    private fun extractHashtags(text: String): List<String> =
        HASHTAG_REGEX.findAll(text).map { it.groupValues[1].lowercase() }.distinct().take(12).toList()

    data class YoutubeEnrichment(
        val likes: Long = -1L,
        val dislikes: Long = -1L,
        val sponsorSegments: List<Pair<Long, Long>> = emptyList(),
        val cleanTitle: String = "",
    )

    companion object {
        private val ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val HASHTAG_REGEX = Regex("#([\\p{L}\\p{N}_]{2,36})")
    }
}
