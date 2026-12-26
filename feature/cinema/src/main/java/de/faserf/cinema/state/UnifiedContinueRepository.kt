// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import android.content.Context
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.continuity.EpisodeContinuityEngine
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class UnifiedContinueEntry(
    val id: String,
    val serverId: String,
    val title: String,
    val subtitle: String,
    val mediaType: String,
    val positionMs: Long,
    val durationMs: Long,
    val progress: Float,
    val imageUrl: String,
    val posterUrl: String = "",
    val fallbackImageUrl: String = "",
    val isNextUp: Boolean = false,
    val source: String = "cinema", // cinema | watch_next
    val deepLinkUri: String = "",
    val badgeLabel: String = "",
    val year: Int? = null,
    val libraryName: String = "",
    val seriesId: String = "",
    val continuityMilestone: String = "",
    val continuityBadge: String = "",
    val continuityHint: String = "",
) {
    val dedupKey: String
        get() = "${title.trim().lowercase()}|${subtitle.trim().lowercase()}"
}

/**
 * SWR-cached Continue Watching + Next Up + Android TV Watch Next merger with
 * instant optimistic progress mutation when `CinemaPlayerActivity` exits.
 */
class UnifiedContinueRepository(
    context: Context,
    private val coordinator: CinemaSessionCoordinator,
) {
    private val cacheFile = File(context.applicationContext.filesDir, "unified_continue_v1.json")
    private val _entries = MutableStateFlow(loadDiskCache())
    val entries: StateFlow<List<UnifiedContinueEntry>> = _entries.asStateFlow()

    suspend fun refresh(limit: Int = 20): List<UnifiedContinueEntry> = withContext(Dispatchers.IO) {
        try {
            coordinator.vaultManager.ensureAllUserIdsResolved()
            val cw = coordinator.loadContinueWatchingMerged(limit)
            val nextUp = coordinator.loadNextUpMerged(limit)
            val rawMerged = buildList {
                cw.forEach { d -> add(d.primary to d.primary.toContinueEntry(isNextUp = false, copies = d.allCopies.size)) }
                nextUp.forEach { d -> add(d.primary to d.primary.toContinueEntry(isNextUp = true, copies = d.allCopies.size)) }
            }
            val episodesCache = mutableMapOf<String, List<MediaItem>>()
            var continuityLookups = 0
            val enriched = rawMerged.map { (media, entry) ->
                val sid = media.seriesId?.takeIf { it.isNotBlank() }
                if (sid == null || media.type != "Episode") return@map entry
                val cached = episodesCache[sid]
                val seriesEpisodes = if (cached != null) {
                    cached
                } else if (continuityLookups < 8) {
                    continuityLookups++
                    val client = coordinator.vaultManager.clientForServerId(media.serverId)
                    val eps = runCatching { client?.browse?.getEpisodes(sid).orEmpty() }.getOrDefault(emptyList())
                    episodesCache[sid] = eps
                    eps
                } else {
                    emptyList()
                }
                val info = EpisodeContinuityEngine.analyze(media, seriesEpisodes) ?: return@map entry
                entry.copy(
                    seriesId = sid,
                    continuityMilestone = info.milestone.name,
                    continuityBadge = info.badgeLabel,
                    continuityHint = info.playerBannerHint,
                )
            }
            val deduped = deduplicate(enriched)
            if (deduped.isNotEmpty()) {
                _entries.value = deduped
                saveDiskCache(deduped)
            }
            deduped
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Continue refresh failed: ${ex.message}", ex)
            _entries.value
        }
    }

    /** Updates progress immediately when `:player` exits so `Start` reflects the exact second in < 50 ms. */
    fun recordOptimisticProgress(itemId: String, positionMs: Long, durationMs: Long, completed: Boolean = false) {
        val current = _entries.value.toMutableList()
        val idx = current.indexOfFirst { it.id == itemId }
        if (completed && idx >= 0) {
            current.removeAt(idx)
        } else if (idx >= 0) {
            val existing = current.removeAt(idx)
            val prog = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else existing.progress
            current.add(0, existing.copy(positionMs = positionMs, durationMs = durationMs.coerceAtLeast(existing.durationMs), progress = prog, isNextUp = false))
        } else {
            return
        }
        _entries.value = current
        saveDiskCache(current)
    }

    private fun saveDiskCache(list: List<UnifiedContinueEntry>) {
        runCatching {
            val arr = JSONArray()
            list.take(30).forEach { e ->
                arr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("srv", e.serverId)
                        .put("t", e.title)
                        .put("st", e.subtitle)
                        .put("mt", e.mediaType)
                        .put("pos", e.positionMs)
                        .put("dur", e.durationMs)
                        .put("p", e.progress.toDouble())
                        .put("img", e.imageUrl)
                        .put("pimg", e.posterUrl)
                        .put("fimg", e.fallbackImageUrl)
                        .put("nu", e.isNextUp)
                        .put("src", e.source)
                        .put("uri", e.deepLinkUri)
                        .put("b", e.badgeLabel)
                        .put("y", e.year ?: 0)
                        .put("lib", e.libraryName)
                        .put("sid", e.seriesId)
                        .put("cm", e.continuityMilestone)
                        .put("cb", e.continuityBadge)
                        .put("ch", e.continuityHint),
                )
            }
            cacheFile.writeText(arr.toString(), Charsets.UTF_8)
        }.onFailure { FaserfLogger.d(TAG, "Continue cache write failed: ${it.message}") }
    }

    private fun loadDiskCache(): List<UnifiedContinueEntry> = runCatching {
        if (!cacheFile.exists()) return emptyList()
        val arr = JSONArray(cacheFile.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    UnifiedContinueEntry(
                        id = o.optString("id"),
                        serverId = o.optString("srv"),
                        title = o.optString("t"),
                        subtitle = o.optString("st"),
                        mediaType = o.optString("mt", "Movie"),
                        positionMs = o.optLong("pos", 0L),
                        durationMs = o.optLong("dur", 0L),
                        progress = o.optDouble("p", 0.0).toFloat(),
                        imageUrl = o.optString("img"),
                        posterUrl = o.optString("pimg"),
                        fallbackImageUrl = o.optString("fimg"),
                        isNextUp = o.optBoolean("nu", false),
                        source = o.optString("src", "cinema"),
                        deepLinkUri = o.optString("uri"),
                        badgeLabel = o.optString("b"),
                        year = o.optInt("y", 0).takeIf { it > 0 },
                        libraryName = o.optString("lib"),
                        seriesId = o.optString("sid"),
                        continuityMilestone = o.optString("cm"),
                        continuityBadge = o.optString("cb"),
                        continuityHint = o.optString("ch"),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val TAG = "UnifiedContinueRepo"

        /** Pure JVM-testable deduplication favoring in-progress Cinema items over Next Up duplicates. */
        fun deduplicate(raw: List<UnifiedContinueEntry>): List<UnifiedContinueEntry> {
            val byId = LinkedHashMap<String, UnifiedContinueEntry>()
            val seenKey = mutableSetOf<String>()
            val sorted = raw.sortedWith(compareBy<UnifiedContinueEntry> { it.isNextUp }.thenByDescending { it.progress > 0f })
            for (entry in sorted) {
                if (entry.id.isNotBlank() && byId.containsKey(entry.id)) continue
                if (entry.dedupKey in seenKey) continue
                if (entry.id.isNotBlank()) byId[entry.id] = entry
                seenKey.add(entry.dedupKey)
            }
            return byId.values.toList()
        }

        private fun MediaItem.toContinueEntry(isNextUp: Boolean, copies: Int): UnifiedContinueEntry {
            val dur = runTimeMs ?: 0L
            val prog = playedPercentage?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
                ?: if (dur > 0L && playbackPositionMs > 0L) (playbackPositionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val sub = when {
                !seriesName.isNullOrBlank() && parentIndexNumber != null && indexNumber != null ->
                    "S${parentIndexNumber}E${indexNumber} · $name"
                !seriesName.isNullOrBlank() -> name
                isNextUp -> "Next Up"
                else -> productionYear?.toString().orEmpty()
            }
            val badge = when {
                copies > 1 -> "$copies versions"
                badges.hasDolbyVision -> "DV"
                badges.hdrLabel != null -> badges.hdrLabel.orEmpty()
                badges.resolutionLabel != null -> badges.resolutionLabel.orEmpty()
                isNextUp -> "NEXT UP"
                else -> ""
            }
            val lib = libraryName?.trim().orEmpty()
            val libParam = if (lib.isNotBlank()) "&lib=${java.net.URLEncoder.encode(lib, "UTF-8")}" else ""
            val resolvedArt = de.faserf.cinemaproto.api.ContinueArtworkResolver.resolve(this)
            return UnifiedContinueEntry(
                id = id,
                serverId = serverId,
                title = seriesName?.takeIf { it.isNotBlank() } ?: name,
                subtitle = sub,
                mediaType = type,
                positionMs = playbackPositionMs,
                durationMs = dur,
                progress = prog,
                imageUrl = resolvedArt.landscapeUrl,
                posterUrl = resolvedArt.posterUrl,
                fallbackImageUrl = resolvedArt.fallbackUrl,
                isNextUp = isNextUp,
                source = "cinema",
                deepLinkUri = "faserf-app://cinema/play?id=$id&server=$serverId&startMs=$playbackPositionMs$libParam",
                badgeLabel = badge,
                year = productionYear,
                libraryName = lib,
                seriesId = seriesId.orEmpty(),
            )
        }
    }
}
