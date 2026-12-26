// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import android.net.Uri
import de.faserf.cinemaproto.api.ContinueArtworkResolver
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Reads ALL native Android TV Preview Channels (`content://android.media.tv/channel` and
 * `preview_program`), including Smart Home Launcher's own published channels, with no 8-channel cap.
 */
internal object AndroidCataloguePreviewReader {
    suspend fun readAll(context: Context): List<PreviewChannel> {
        val readContext = currentCoroutineContext()
        readContext.ensureActive()
        val channels = LinkedHashMap<Long, Triple<String, String, String>>()
        try {
            context.contentResolver.query(
                Uri.parse("content://android.media.tv/channel"),
                arrayOf("_id", "package_name", "display_name", "internal_provider_id"),
                null, null, null,
            )?.use { cursor ->
                while (cursor.moveToNext() && channels.size < 60) {
                    val id = cursor.getLong(0)
                    val pkg = cursor.getString(1).orEmpty()
                    if (pkg.isBlank()) continue
                    val internalId = cursor.getString(3).orEmpty().trim()
                    val appLabel = runCatching {
                        val ai = context.packageManager.getApplicationInfo(pkg, 0)
                        context.packageManager.getApplicationLabel(ai).toString()
                    }.getOrDefault("")
                    val cleanFallback = AndroidCatalogueLabels.humanizePackageLabel(pkg, appLabel.ifBlank { null })
                    val rawName = cursor.getString(2).orEmpty().trim()
                    val name = when {
                        rawName.isNotBlank() &&
                            !rawName.equals(pkg.substringAfterLast('.'), ignoreCase = true) &&
                            !rawName.equals("seventv", ignoreCase = true) &&
                            !rawName.endsWith("atv", ignoreCase = true) -> rawName
                        appLabel.isNotBlank() -> appLabel
                        else -> cleanFallback
                    }
                    channels[id] = Triple(pkg, name, internalId)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            FaserfLogger.d("AndroidCatalogue", "TV channel metadata query skipped: ${err.message}")
        }

        val grouped = LinkedHashMap<Long, MutableList<ContinueItem>>()
        try {
            context.contentResolver.query(
                Uri.parse("content://android.media.tv/preview_program"),
                arrayOf(
                    "_id", "channel_id", "package_name", "title", "poster_art_uri",
                    "thumbnail_uri", "intent_uri", "last_playback_position_millis",
                    "duration_millis", "short_description",
                ),
                null, null, null,
            )?.use { cursor ->
                var inspected = 0
                while (inspected < 1500) {
                    readContext.ensureActive()
                    if (!cursor.moveToNext()) break
                    inspected++
                    val chId = cursor.getLong(1)
                    val title = cursor.getString(3).orEmpty()
                    val uri = cursor.getString(6) ?: continue
                    val pkg = cursor.getString(2) ?: continue
                    if (title.isBlank()) continue
                    val list = grouped.getOrPut(chId) { mutableListOf() }
                    if (list.size >= 24) continue
                    val thumb = cursor.getString(5)?.takeIf(String::isNotBlank)
                    val poster = cursor.getString(4)?.takeIf(String::isNotBlank)
                    val (primaryArt, fallbackArt) = ContinueArtworkResolver.pickForAspectRatio(
                        posterUrl = poster,
                        landscapeUrl = thumb,
                        preferPoster = false,
                    )
                    val parsedUri = runCatching { Uri.parse(uri) }.getOrNull()
                    val faserfHost = if (parsedUri?.scheme.equals("faserf-app", ignoreCase = true)) {
                        parsedUri?.host?.lowercase().orEmpty()
                    } else {
                        ""
                    }
                    val libName = if (faserfHost == "cinema") parsedUri?.getQueryParameter("lib").orEmpty() else ""
                    val pos = cursor.getLong(7)
                    val dur = cursor.getLong(8)
                    val prog = if (dur > 0L) (pos.toDouble() / dur).toFloat().coerceIn(0f, 1f) else 0f
                    val remain = if (dur > pos && dur > 0L) ((dur - pos) / 60_000L).toInt().coerceAtLeast(1) else 0
                    list.add(
                        ContinueItem(
                            id = 2_000_000L + cursor.getLong(0),
                            packageName = pkg,
                            title = title,
                            artwork = primaryArt,
                            fallbackArtwork = fallbackArt,
                            posterArtwork = poster,
                            intentUri = uri,
                            progress = prog,
                            subtitle = cursor.getString(9).orEmpty().take(80),
                            remainingMinutes = remain,
                            libraryName = libName,
                            sourceKind = faserfHost.takeIf { it in setOf("cinema", "video", "music") }.orEmpty(),
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            FaserfLogger.d("AndroidCatalogue", "Grouped preview program query skipped: ${err.message}")
        }

        return grouped.entries.mapNotNull { (chId, items) ->
            if (items.isEmpty()) return@mapNotNull null
            val meta = channels[chId]
            val pkg = meta?.first ?: items.first().packageName
            val name = meta?.second ?: AndroidCatalogueLabels.resolveAppLabel(context, pkg)
            val internalId = meta?.third.orEmpty()
            PreviewChannel(chId, pkg, name, items, internalProviderId = internalId)
        }
    }
}
