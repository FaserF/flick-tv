package app.flick.tv.apps

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.common.SmartFeedCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Publishes Smart Home Launcher's own native Android TV Preview Channel (`android.media.tv/channel`)
 * with dynamic SmartFeed cards so even external Android TV surfaces & Channels show our AI feed.
 */
object LauncherChannelPublisher {
    private const val CHANNEL_INTERNAL_ID = "faserf_smart_feed"
    private const val CHANNEL_NAME = "Smart Home Feed"
    private val CHANNEL_URI = Uri.parse("content://android.media.tv/channel")
    private val PREVIEW_URI = Uri.parse("content://android.media.tv/preview_program")

    suspend fun sync(context: Context, cards: List<SmartFeedCard>) = withContext(Dispatchers.IO) {
        if (cards.isEmpty()) return@withContext
        runCatching {
            val cr = context.contentResolver
            var channelId = findExistingChannelId(context)
            if (channelId == null) {
                val cv = ContentValues().apply {
                    put("package_name", context.packageName)
                    put("type", "TYPE_PREVIEW")
                    put("display_name", CHANNEL_NAME)
                    put("internal_provider_id", CHANNEL_INTERNAL_ID)
                    put("browsable", 1)
                    put("searchable", 0)
                }
                val inserted = cr.insert(CHANNEL_URI, cv)
                channelId = inserted?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
            }
            if (channelId == null || channelId <= 0L) return@withContext

            cr.delete(PREVIEW_URI, "channel_id = ?", arrayOf(channelId.toString()))
            cards.take(8).forEachIndexed { idx, card ->
                val launch = Intent(Intent.ACTION_VIEW, Uri.parse("de.fabiseitz.launcher://feed/${card.actionType}")).apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
                cr.insert(PREVIEW_URI, pcv)
            }
            FaserfLogger.i("TvChannel", "Synced ${cards.size} cards to native Android TV channel '$CHANNEL_NAME' (id=$channelId)")
        }.onFailure { err ->
            FaserfLogger.d("TvChannel", "Preview channel sync skipped: ${err.message}")
        }
    }

    private fun findExistingChannelId(context: Context): Long? {
        return runCatching {
            context.contentResolver.query(
                CHANNEL_URI,
                arrayOf("_id", "internal_provider_id", "package_name"),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(2) == context.packageName && c.getString(1) == CHANNEL_INTERNAL_ID) {
                        return@use c.getLong(0)
                    }
                }
                null
            }
        }.getOrNull()
    }
}
