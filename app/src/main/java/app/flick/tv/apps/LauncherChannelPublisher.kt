// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SmartFeedCard
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ChannelProgramDiff(
    val toInsert: List<String>,
    val toUpdate: Map<String, Long>,
    val toDelete: List<Long>,
)

internal fun computeChannelProgramDiff(
    existingByProviderId: Map<String, Long>,
    desiredProviderIds: List<String>,
): ChannelProgramDiff {
    val desiredDistinct = desiredProviderIds.distinct()
    val desiredSet = desiredDistinct.toSet()
    val toInsert = desiredDistinct.filter { it !in existingByProviderId }
    val toUpdate = desiredDistinct.mapNotNull { id ->
        existingByProviderId[id]?.let { rowId -> id to rowId }
    }.toMap()
    val toDelete = existingByProviderId.entries
        .filter { (providerId, _) -> providerId !in desiredSet }
        .map { (_, rowId) -> rowId }
    return ChannelProgramDiff(toInsert = toInsert, toUpdate = toUpdate, toDelete = toDelete)
}

internal fun resolveSmartFeedDeepLink(actionType: String): String = when (actionType.trim().lowercase()) {
    "tab_media" -> "faserf-app://cinema"
    "tab_music", "media_open_player", "media_toggle_play", "media_next" -> "faserf-app://music"
    "tab_hermes" -> "faserf-app://hermes"
    "tab_ha", "settings", "qr_login", "ambilight_toggle", "snooze_alert" -> "faserf-app://settings"
    else -> "faserf-app://hermes"
}

/**
 * Publishes all Smart Home Launcher native Android TV Preview Channels (`android.media.tv/channel`)
 * so other TV launchers AND Smart Home Launcher itself can consume Music, Cinema, YouTube/Video,
 * Continue Watching, Trending, and Smart Home Feed natively with non-destructive upserts.
 */
object LauncherChannelPublisher {
    const val ID_SMART_FEED = "faserf_smart_feed"
    const val ID_CONTINUE_WATCHING = "faserf_continue_watching"
    const val ID_JELLYFIN_RECS = "faserf_jellyfin_recs"
    const val ID_SEERR_TRENDING = "faserf_seerr_trending"
    const val ID_VIDEO_SUBS = "faserf_video_subs"
    const val ID_VIDEO_RECS = "faserf_video_recs"
    const val ID_MUSIC = "faserf_music"

    private val CHANNEL_URI = Uri.parse("content://android.media.tv/channel")
    private val PREVIEW_URI = Uri.parse("content://android.media.tv/preview_program")

    suspend fun sync(context: Context, cards: List<SmartFeedCard>) = syncChannel(context, ID_SMART_FEED, "Smart Home Feed") { channelId ->
        cards.take(12).mapIndexed { idx, card ->
            val launch = buildIntent(context, resolveSmartFeedDeepLink(card.actionType)) {
                putExtra("smart_feed_id", card.id)
                putExtra("smart_feed_action", card.actionType)
                putExtra("smart_feed_target", card.target)
            }
            card.id to baseProgram(context, channelId, card.id, card.title, card.subtitle, launch, 100 - idx).apply {
                if (card.imageUrl.startsWith("http")) {
                    put("poster_art_uri", card.imageUrl)
                    put("thumbnail_uri", card.imageUrl)
                }
            }
        }
    }

    suspend fun syncContinueWatching(context: Context, items: List<ContinueItem>) =
        syncChannel(context, ID_CONTINUE_WATCHING, "Continue Watching") { channelId ->
            items.filter { it.intentUri.startsWith("faserf-app://") }.take(16).mapIndexed { idx, item ->
                val providerId = "cw_${item.sourceKind}_${item.id}"
                val launch = buildIntent(context, item.intentUri)
                val durMs = (item.remainingMinutes * 60_000L).takeIf { it > 0L && item.progress in 0.01f..0.99f }?.let { rem ->
                    (rem / (1f - item.progress)).toLong()
                } ?: 0L
                val posMs = if (durMs > 0L) (durMs * item.progress).toLong() else 0L
                providerId to baseProgram(context, channelId, providerId, item.title, item.subtitle, launch, 220 - idx).apply {
                    item.posterArtwork?.takeIf { it.startsWith("http") }?.let { put("poster_art_uri", it) }
                        ?: item.artwork?.takeIf { it.startsWith("http") }?.let { put("poster_art_uri", it) }
                    item.artwork?.takeIf { it.startsWith("http") }?.let { put("thumbnail_uri", it) }
                    if (durMs > 0L) {
                        put("duration_millis", durMs)
                        put("last_playback_position_millis", posMs)
                    }
                }
            }
        }

    suspend fun syncJellyfinRecommendations(
        context: Context,
        items: List<JellyfinRecItem>,
        clientPackage: String,
    ) = syncChannel(context, ID_JELLYFIN_RECS, "For You · Jellyfin") { channelId ->
        items.take(16).mapIndexed { idx, item ->
            val providerId = "jf_${item.id}"
            val launch = buildIntent(context, "faserf-app://cinema/play?id=${Uri.encode(item.id)}") {
                putExtra("preferred_client", clientPackage)
            }
            val meta = listOfNotNull(
                item.imdb.takeIf { it.isNotBlank() }?.let { "★ $it" },
                item.rottenTomatoes.takeIf { it.isNotBlank() }?.let { "🍅 $it" },
                item.year.takeIf { it.isNotBlank() },
                item.qualityTag.takeIf { it.isNotBlank() },
                item.reasonTag.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            providerId to baseProgram(
                context, channelId, providerId, item.title, meta.ifBlank { item.subtitle }, launch, 200 - idx,
                type = if (item.mediaType.equals("Series", ignoreCase = true)) 1 else 0,
            ).apply {
                if (item.backdropUrl.startsWith("http")) {
                    put("poster_art_uri", item.backdropUrl)
                    put("thumbnail_uri", item.backdropUrl)
                }
            }
        }
    }

    suspend fun syncSeerrTrending(context: Context, items: List<SeerrDiscoverItem>) =
        syncChannel(context, ID_SEERR_TRENDING, "Trending · Seerr") { channelId ->
            items.take(16).mapIndexed { idx, item ->
                val providerId = "seerr_${item.mediaType}_${item.id}"
                val launch = buildIntent(context, "faserf-app://cinema") {
                    putExtra("seerr_id", item.id)
                    putExtra("seerr_type", item.mediaType)
                }
                val meta = listOfNotNull(
                    item.voteAverage.takeIf { it > 0.0 }?.let { "★ ${"%.1f".format(it)}" },
                    item.year.takeIf { it.isNotBlank() },
                    item.mediaType.uppercase().takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                providerId to baseProgram(context, channelId, providerId, item.title, meta, launch, 180 - idx).apply {
                    item.posterUrl?.takeIf { it.startsWith("http") }?.let { put("poster_art_uri", it) }
                    item.backdropUrl?.takeIf { it.startsWith("http") }?.let { put("thumbnail_uri", it) }
                }
            }
        }

    suspend fun syncVideoFeed(context: Context, internalId: String, displayName: String, items: List<VideoHubItem>) =
        syncChannel(context, internalId, displayName) { channelId ->
            items.take(16).mapIndexed { idx, vid ->
                val vidId = vid.videoId.ifBlank { vid.id }
                val providerId = "vid_$vidId"
                val launch = buildIntent(context, "faserf-app://video/play?videoId=${Uri.encode(vidId)}")
                providerId to baseProgram(context, channelId, providerId, vid.title, vid.channelName.orEmpty().ifBlank { "Video" }, launch, 170 - idx).apply {
                    vid.thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                        put("poster_art_uri", it)
                        put("thumbnail_uri", it)
                    }
                }
            }
        }

    suspend fun syncMusic(context: Context, tracks: List<PlaybackTrack>) =
        syncChannel(context, ID_MUSIC, "Music") { channelId ->
            tracks.take(16).mapIndexed { idx, track ->
                val providerId = "mus_${track.source}_${track.id}"
                val launch = buildIntent(context, "faserf-app://music?trackId=${Uri.encode(track.id)}")
                val sub = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
                providerId to baseProgram(context, channelId, providerId, track.title, sub.ifBlank { "Music" }, launch, 160 - idx).apply {
                    track.artworkUrl.takeIf { it.startsWith("http") }?.let {
                        put("poster_art_uri", it)
                        put("thumbnail_uri", it)
                    }
                }
            }
        }

    private suspend fun syncChannel(
        context: Context,
        internalId: String,
        displayName: String,
        buildEntries: (Long) -> List<Pair<String, ContentValues>>,
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val channelId = ensureChannel(context, internalId, displayName) ?: return@withContext
            requestBrowsable(context, channelId)
            val entries = buildEntries(channelId)
            if (entries.isEmpty()) return@withContext
            upsertChannelPrograms(context, channelId, entries)
            FaserfLogger.i("TvChannel", "Synced ${entries.size} items to native channel '$displayName' (id=$channelId)")
        }.onFailure { err ->
            FaserfLogger.d("TvChannel", "Channel '$displayName' sync skipped: ${err.message}")
        }
    }

    private fun buildIntent(context: Context, uriStr: String, extras: Intent.() -> Unit = {}): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            extras()
        }

    private fun baseProgram(
        context: Context,
        channelId: Long,
        providerId: String,
        title: String,
        subtitle: String,
        launch: Intent,
        weight: Int,
        type: Int = 0,
    ): ContentValues = ContentValues().apply {
        put("channel_id", channelId)
        put("package_name", context.packageName)
        put("type", type)
        put("title", title)
        put("short_description", subtitle)
        put("intent_uri", launch.toUri(Intent.URI_INTENT_SCHEME))
        put("internal_provider_id", providerId)
        put("weight", weight)
    }

    private fun ensureChannel(context: Context, internalId: String, displayName: String): Long? {
        val existing = findChannelIdByInternal(context, internalId)
        if (existing != null && existing > 0L) return existing
        val cv = ContentValues().apply {
            put("package_name", context.packageName)
            put("type", "TYPE_PREVIEW")
            put("display_name", displayName)
            put("internal_provider_id", internalId)
            put("searchable", 0)
        }
        return context.contentResolver.insert(CHANNEL_URI, cv)
            ?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
            ?.takeIf { it > 0L }
    }

    private fun requestBrowsable(context: Context, channelId: Long) {
        runCatching { TvContract.requestChannelBrowsable(context, channelId) }
            .onFailure { err -> FaserfLogger.d("TvChannel", "requestChannelBrowsable skipped for id=$channelId: ${err.message}") }
    }

    private fun upsertChannelPrograms(
        context: Context,
        channelId: Long,
        entries: List<Pair<String, ContentValues>>,
    ) {
        val cr = context.contentResolver
        val existing = findExistingPrograms(context, channelId)
        val byProviderId = entries.toMap()
        val diff = computeChannelProgramDiff(existing, entries.map { it.first })
        diff.toUpdate.forEach { (providerId, rowId) ->
            byProviderId[providerId]?.let { cr.update(ContentUris.withAppendedId(PREVIEW_URI, rowId), it, null, null) }
        }
        diff.toInsert.forEach { providerId ->
            byProviderId[providerId]?.let { cr.insert(PREVIEW_URI, it) }
        }
        diff.toDelete.forEach { staleRowId ->
            cr.delete(ContentUris.withAppendedId(PREVIEW_URI, staleRowId), null, null)
        }
    }

    private fun findExistingPrograms(context: Context, channelId: Long): Map<String, Long> =
        runCatching {
            val result = mutableMapOf<String, Long>()
            context.contentResolver.query(
                PREVIEW_URI, arrayOf("_id", "internal_provider_id"), "channel_id = ?", arrayOf(channelId.toString()), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val providerId = c.getString(1).orEmpty()
                    if (providerId.isNotBlank()) result[providerId] = c.getLong(0)
                }
            }
            result
        }.getOrDefault(emptyMap())

    private fun findChannelIdByInternal(context: Context, internalId: String): Long? =
        runCatching {
            context.contentResolver.query(
                CHANNEL_URI, arrayOf("_id", "internal_provider_id", "package_name"), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(2) == context.packageName && c.getString(1) == internalId) return@use c.getLong(0)
                }
                null
            }
        }.getOrNull()
}
