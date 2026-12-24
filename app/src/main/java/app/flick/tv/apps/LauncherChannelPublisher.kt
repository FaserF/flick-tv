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
 * Publishes Smart Home Launcher's native Android TV Preview Channels (`android.media.tv/channel`)
 * using non-destructive row updates, valid `faserf-app://` deep links, and browsable requests.
 */
object LauncherChannelPublisher {
    private const val CHANNEL_INTERNAL_ID = "faserf_smart_feed"
    private const val CHANNEL_NAME = "Smart Home Feed"
    private const val JELLYFIN_CHANNEL_INTERNAL_ID = "faserf_jellyfin_recs"
    private const val JELLYFIN_CHANNEL_NAME = "For You · Jellyfin"
    private val CHANNEL_URI = Uri.parse("content://android.media.tv/channel")
    private val PREVIEW_URI = Uri.parse("content://android.media.tv/preview_program")

    suspend fun sync(context: Context, cards: List<SmartFeedCard>) = withContext(Dispatchers.IO) {
        if (cards.isEmpty()) return@withContext
        runCatching {
            val channelId = ensureChannel(context, CHANNEL_INTERNAL_ID, CHANNEL_NAME) ?: return@withContext
            requestBrowsable(context, channelId)
            val entries = cards.take(8).mapIndexed { idx, card ->
                val launch = Intent(Intent.ACTION_VIEW, Uri.parse(resolveSmartFeedDeepLink(card.actionType))).apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("smart_feed_id", card.id)
                    putExtra("smart_feed_action", card.actionType)
                    putExtra("smart_feed_target", card.target)
                }
                val pcv = ContentValues().apply {
                    put("channel_id", channelId)
                    put("package_name", context.packageName)
                    put("type", 0) // TYPE_MOVIE
                    put("title", card.title)
                    put("short_description", card.subtitle)
                    put("intent_uri", launch.toUri(Intent.URI_INTENT_SCHEME))
                    put("internal_provider_id", card.id)
                    put("weight", 100 - idx)
                    put("browsable", 1)
                }
                card.id to pcv
            }
            upsertChannelPrograms(context, channelId, entries)
            FaserfLogger.i("TvChannel", "Synced ${entries.size} cards to native Android TV channel '$CHANNEL_NAME' (id=$channelId)")
        }.onFailure { err ->
            FaserfLogger.d("TvChannel", "Preview channel sync skipped: ${err.message}")
        }
    }

    suspend fun syncJellyfinRecommendations(
        context: Context,
        items: List<JellyfinRecItem>,
        clientPackage: String,
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        runCatching {
            val channelId = ensureChannel(context, JELLYFIN_CHANNEL_INTERNAL_ID, JELLYFIN_CHANNEL_NAME)
                ?: return@withContext
            requestBrowsable(context, channelId)
            val entries = items.take(16).mapIndexed { idx, item ->
                val providerId = "jf_${item.id}"
                val itemLaunch = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("faserf-app://cinema/play?id=${Uri.encode(item.id)}"),
                ).apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("preferred_client", clientPackage)
                }
                val meta = listOfNotNull(
                    item.imdb.takeIf { it.isNotBlank() }?.let { "★ $it" },
                    item.rottenTomatoes.takeIf { it.isNotBlank() }?.let { "🍅 $it" },
                    item.year.takeIf { it.isNotBlank() },
                    item.qualityTag.takeIf { it.isNotBlank() },
                    item.reasonTag.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                val pcv = ContentValues().apply {
                    put("channel_id", channelId)
                    put("package_name", context.packageName)
                    put("type", if (item.mediaType.equals("Series", ignoreCase = true)) 1 else 0)
                    put("title", item.title)
                    put("short_description", meta.ifBlank { item.subtitle })
                    if (item.backdropUrl.startsWith("http")) put("poster_art_uri", item.backdropUrl)
                    put("intent_uri", itemLaunch.toUri(Intent.URI_INTENT_SCHEME))
                    put("internal_provider_id", providerId)
                    put("weight", 200 - idx)
                    put("browsable", 1)
                }
                providerId to pcv
            }
            upsertChannelPrograms(context, channelId, entries)
            FaserfLogger.i("TvChannel", "Synced ${entries.size} personalized recs to '$JELLYFIN_CHANNEL_NAME' (client=$clientPackage, id=$channelId)")
        }.onFailure { err ->
            FaserfLogger.d("TvChannel", "Jellyfin channel sync skipped: ${err.message}")
        }
    }

    private fun ensureChannel(context: Context, internalId: String, displayName: String): Long? {
        val existing = findChannelIdByInternal(context, internalId)
        if (existing != null && existing > 0L) return existing
        val cv = ContentValues().apply {
            put("package_name", context.packageName)
            put("type", "TYPE_PREVIEW")
            put("display_name", displayName)
            put("internal_provider_id", internalId)
            put("browsable", 1)
            put("searchable", 0)
        }
        return context.contentResolver.insert(CHANNEL_URI, cv)
            ?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
            ?.takeIf { it > 0L }
    }

    private fun requestBrowsable(context: Context, channelId: Long) {
        runCatching {
            TvContract.requestChannelBrowsable(context, channelId)
        }.onFailure { err ->
            FaserfLogger.d("TvChannel", "requestChannelBrowsable skipped for id=$channelId: ${err.message}")
        }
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
            val values = byProviderId[providerId] ?: return@forEach
            val rowUri = ContentUris.withAppendedId(PREVIEW_URI, rowId)
            cr.update(rowUri, values, null, null)
        }
        diff.toInsert.forEach { providerId ->
            val values = byProviderId[providerId] ?: return@forEach
            cr.insert(PREVIEW_URI, values)
        }
        diff.toDelete.forEach { staleRowId ->
            val rowUri = ContentUris.withAppendedId(PREVIEW_URI, staleRowId)
            cr.delete(rowUri, null, null)
        }
    }

    private fun findExistingPrograms(context: Context, channelId: Long): Map<String, Long> =
        runCatching {
            val result = mutableMapOf<String, Long>()
            context.contentResolver.query(
                PREVIEW_URI,
                arrayOf("_id", "internal_provider_id"),
                "channel_id = ?",
                arrayOf(channelId.toString()),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val rowId = c.getLong(0)
                    val providerId = c.getString(1).orEmpty()
                    if (providerId.isNotBlank()) result[providerId] = rowId
                }
            }
            result
        }.getOrDefault(emptyMap())

    private fun findChannelIdByInternal(context: Context, internalId: String): Long? =
        runCatching {
            context.contentResolver.query(
                CHANNEL_URI,
                arrayOf("_id", "internal_provider_id", "package_name"),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(2) == context.packageName && c.getString(1) == internalId) {
                        return@use c.getLong(0)
                    }
                }
                null
            }
        }.getOrNull()
}
