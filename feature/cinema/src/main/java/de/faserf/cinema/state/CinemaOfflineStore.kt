package de.faserf.cinema.state

import android.content.Context
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.offline.EpisodeSyncCandidate
import de.faserf.cinemaproto.offline.OfflineDownloadState
import de.faserf.cinemaproto.offline.OfflineMediaRecord
import de.faserf.cinemaproto.offline.ShowSyncRule
import de.faserf.cinemaproto.offline.SyncRuleEvaluator
import de.faserf.cinemaproto.offline.WatchedOutboxEntry
import de.faserf.common.FaserfLogger
import de.faserf.notify.android.LiveUpdateMetadata
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Display metadata stored alongside [OfflineMediaRecord] for rich offline UI rendering.
 */
data class OfflineRecordMetadata(
    val title: String,
    val seriesName: String? = null,
    val episodeLabel: String? = null,
    val posterUrl: String? = null,
)

/**
 * Local persistent store backing offline downloads, per-show auto-download rules,
 * display metadata sidecars, and the last-write-wins watched-state outbox synced when online.
 */
class CinemaOfflineStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val downloadsDir: File = File(appContext.filesDir, "cinema-downloads").apply { mkdirs() }

    private val _records = MutableStateFlow(loadRecords())
    val records: StateFlow<List<OfflineMediaRecord>> = _records.asStateFlow()

    private val _recordMetadata = MutableStateFlow(loadMetadata())
    val recordMetadata: StateFlow<Map<String, OfflineRecordMetadata>> = _recordMetadata.asStateFlow()

    private val _rules = MutableStateFlow(loadRules())
    val rules: StateFlow<List<ShowSyncRule>> = _rules.asStateFlow()

    private val _outbox = MutableStateFlow(loadOutbox())
    val outbox: StateFlow<List<WatchedOutboxEntry>> = _outbox.asStateFlow()

    private val _downloadFolderUri = MutableStateFlow(
        prefs.getString(KEY_SAF_FOLDER_URI, null)?.takeIf { it.isNotBlank() },
    )
    val downloadFolderUri: StateFlow<String?> = _downloadFolderUri.asStateFlow()

    private val _downloadQualityPreset = MutableStateFlow(
        StreamQualityPreset.fromWire(prefs.getString(KEY_DOWNLOAD_QUALITY, null)),
    )
    val downloadQualityPreset: StateFlow<StreamQualityPreset> = _downloadQualityPreset.asStateFlow()

    fun setDownloadFolderUri(uri: String?) {
        val clean = uri?.trim()?.takeIf { it.isNotEmpty() }
        _downloadFolderUri.value = clean
        prefs.edit().putString(KEY_SAF_FOLDER_URI, clean.orEmpty()).apply()
    }

    fun setDownloadQualityPreset(preset: StreamQualityPreset) {
        _downloadQualityPreset.value = preset
        prefs.edit().putString(KEY_DOWNLOAD_QUALITY, preset.wireName).apply()
    }

    fun setRecordMetadata(serverId: String, itemId: String, metadata: OfflineRecordMetadata) {
        val key = metadataKey(serverId, itemId)
        val next = _recordMetadata.value + (key to metadata)
        _recordMetadata.value = next
        saveMetadata(next)
    }

    fun metadataFor(serverId: String, itemId: String): OfflineRecordMetadata? =
        _recordMetadata.value[metadataKey(serverId, itemId)]

    fun upsertRecord(record: OfflineMediaRecord) {
        val next = _records.value.filterNot {
            it.serverId == record.serverId && it.itemId == record.itemId
        } + record
        _records.value = next
        saveRecords(next)
        publishDownloadLiveUpdate(record)
    }

    /** Publishes or demotes v11 `ProgressStyle` Live Update metadata for an offline download record. */
    fun publishDownloadLiveUpdate(record: OfflineMediaRecord, titleOverride: String? = null): LiveUpdateMetadata {
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val title = titleOverride ?: metadataFor(record.serverId, record.itemId)?.title ?: record.itemId
        val pct = record.progressPercent.coerceIn(0, 100)
        val ongoing = record.state == OfflineDownloadState.DOWNLOADING || record.state == OfflineDownloadState.QUEUED
        val isFailed = record.state.wireName.equals("failed", ignoreCase = true) ||
            record.state.wireName.equals("error", ignoreCase = true)
        val notifId = LIVE_UPDATE_NOTIF_BASE + (metadataKey(record.serverId, record.itemId).hashCode() and 0x0FFF)
        val openPi = android.app.PendingIntent.getActivity(
            appContext,
            notifId,
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://cinema")).apply {
                setPackage(appContext.packageName)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val body = when {
            ongoing && isDe -> "Wird heruntergeladen ($pct%)"
            ongoing -> "Downloading ($pct%)"
            isFailed && isDe -> "Download fehlgeschlagen — tippen für Details"
            isFailed -> "Download failed — tap for details"
            else -> record.state.wireName
        }
        val req = RichNotificationRequest(
            channelId = "cinema_downloads",
            notificationId = notifId,
            tag = "cinema_dl_${record.itemId}",
            groupKey = "live_updates:cinema_downloads",
            groupSummaryTitle = if (isDe) "Cinema-Downloads" else "Cinema Downloads",
            subText = "Cinema",
            title = title,
            body = body,
            ongoing = ongoing,
            silent = true,
            timeoutMs = if (isFailed) 120_000L else 0L,
            progress = if (ongoing) pct else null,
            progressMax = 100,
            promotedShortText = if (ongoing) "$pct%" else "",
            contentIntent = openPi,
            progressSegments = if (ongoing) listOf(ProgressSegmentSpec(100)) else emptyList(),
        )
        val meta = RichNotificationDispatcher.buildLiveUpdateMetadata(req)
        runCatching {
            if (ongoing) {
                RichNotificationDispatcher.publish(appContext, req)
            } else {
                RichNotificationDispatcher.endLiveUpdate(
                    appContext,
                    req.notificationId,
                    req.tag,
                    req,
                    cancelAfter = !isFailed,
                    forceFinalIfMissing = isFailed,
                )
            }
        }
        return meta
    }

    fun removeRecord(serverId: String, itemId: String) {
        val existing = _records.value.firstOrNull { it.serverId == serverId && it.itemId == itemId }
        existing?.localPath?.let { path ->
            runCatching { File(path).delete() }
                .onFailure { FaserfLogger.w(TAG, "Failed to delete offline file $path", it) }
        }
        val next = _records.value.filterNot { it.serverId == serverId && it.itemId == itemId }
        _records.value = next
        saveRecords(next)
        val nextMeta = _recordMetadata.value - metadataKey(serverId, itemId)
        _recordMetadata.value = nextMeta
        saveMetadata(nextMeta)
    }

    fun upsertRule(rule: ShowSyncRule) {
        val next = _rules.value.filterNot {
            it.serverId == rule.serverId && it.seriesId == rule.seriesId
        } + rule
        _rules.value = next
        saveRules(next)
    }

    fun removeRule(serverId: String, seriesId: String) {
        val next = _rules.value.filterNot { it.serverId == serverId && it.seriesId == seriesId }
        _rules.value = next
        saveRules(next)
    }

    fun enqueueWatchedMutation(serverId: String, itemId: String, played: Boolean?, positionMs: Long?) {
        val entry = WatchedOutboxEntry(
            id = UUID.randomUUID().toString(),
            serverId = serverId,
            itemId = itemId,
            played = played,
            positionMs = positionMs,
            updatedAtEpochMs = System.currentTimeMillis(),
        )
        val next = SyncRuleEvaluator.enqueueWatchedMutation(_outbox.value, entry)
        _outbox.value = next
        saveOutbox(next)
    }

    suspend fun flushOutbox(vaultManager: CinemaVaultManager) {
        var current = _outbox.value
        for (entry in current.toList()) {
            val client = vaultManager.clientForServerId(entry.serverId) ?: continue
            try {
                entry.played?.let { client.browse.setPlayed(entry.itemId, it) }
                entry.positionMs?.let { pos ->
                    if (entry.played != true) {
                        client.playback.reportProgress(entry.itemId, entry.itemId, null, pos, isPaused = true)
                    }
                }
                current = SyncRuleEvaluator.markFlushed(current, entry.id)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                FaserfLogger.w(TAG, "Deferred outbox sync for ${entry.itemId}", ex)
                current = SyncRuleEvaluator.recordAttemptFailure(current, entry.id)
            }
        }
        _outbox.value = current
        saveOutbox(current)
    }

    suspend fun evaluateRules(vaultManager: CinemaVaultManager): List<OfflineMediaRecord> {
        val created = mutableListOf<OfflineMediaRecord>()
        for (rule in _rules.value.filter { it.enabled }) {
            val client = vaultManager.clientForServerId(rule.serverId) ?: continue
            val episodes = try {
                client.browse.getEpisodes(rule.seriesId).map { ep ->
                    EpisodeSyncCandidate(
                        itemId = ep.id,
                        seriesId = rule.seriesId,
                        serverId = rule.serverId,
                        seasonNumber = ep.parentIndexNumber ?: 1,
                        episodeNumber = ep.indexNumber ?: 1,
                        played = ep.played,
                        airDateIso = ep.premiereDate,
                    )
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                FaserfLogger.w(TAG, "Rule evaluation skipped for ${rule.seriesId}", ex)
                continue
            }
            val plan = SyncRuleEvaluator.evaluateShowRule(rule, episodes, _records.value)
            plan.toRemoveItemIds.forEach { removeRecord(rule.serverId, it) }
            plan.toDownload.forEach { cand ->
                val rec = OfflineMediaRecord(
                    itemId = cand.itemId,
                    seriesId = cand.seriesId,
                    serverId = cand.serverId,
                    state = OfflineDownloadState.QUEUED,
                    qualityPreset = rule.qualityPreset,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                )
                upsertRecord(rec)
                created.add(rec)
            }
        }
        return created
    }

    private fun saveRecords(list: List<OfflineMediaRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("itemId", r.itemId)
                    put("seriesId", r.seriesId)
                    put("serverId", r.serverId)
                    put("state", r.state.wireName)
                    put("progressPercent", r.progressPercent)
                    put("localPath", r.localPath)
                    put("sizeBytes", r.sizeBytes)
                    put("qualityPreset", r.qualityPreset.wireName)
                    put("lastUpdatedEpochMs", r.lastUpdatedEpochMs)
                },
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    private fun loadRecords(): List<OfflineMediaRecord> = parseJsonArray(KEY_RECORDS, "offline records") { o ->
        OfflineMediaRecord(
            itemId = o.getString("itemId"),
            seriesId = o.optString("seriesId").takeIf { it.isNotBlank() && it != "null" },
            serverId = o.getString("serverId"),
            state = OfflineDownloadState.entries.firstOrNull {
                it.wireName == o.optString("state")
            } ?: OfflineDownloadState.QUEUED,
            progressPercent = o.optInt("progressPercent", 0),
            localPath = o.optString("localPath").takeIf { it.isNotBlank() && it != "null" },
            sizeBytes = o.optLong("sizeBytes", 0L),
            qualityPreset = StreamQualityPreset.fromWire(o.optString("qualityPreset")),
            lastUpdatedEpochMs = o.optLong("lastUpdatedEpochMs", 0L),
        )
    }

    private fun saveRules(list: List<ShowSyncRule>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("seriesId", r.seriesId)
                    put("serverId", r.serverId)
                    put("targetUnwatchedCount", r.targetUnwatchedCount)
                    put("includeSpecials", r.includeSpecials)
                    put("qualityPreset", r.qualityPreset.wireName)
                    put("wifiOnly", r.wifiOnly)
                    put("autoDeleteWatched", r.autoDeleteWatched)
                    put("enabled", r.enabled)
                },
            )
        }
        prefs.edit().putString(KEY_RULES, arr.toString()).apply()
    }

    private fun loadRules(): List<ShowSyncRule> = parseJsonArray(KEY_RULES, "show sync rules") { o ->
        ShowSyncRule(
            seriesId = o.getString("seriesId"),
            serverId = o.getString("serverId"),
            targetUnwatchedCount = o.optInt("targetUnwatchedCount", 3),
            includeSpecials = o.optBoolean("includeSpecials", false),
            qualityPreset = StreamQualityPreset.fromWire(o.optString("qualityPreset")),
            wifiOnly = o.optBoolean("wifiOnly", true),
            autoDeleteWatched = o.optBoolean("autoDeleteWatched", true),
            enabled = o.optBoolean("enabled", true),
        )
    }

    private fun saveOutbox(list: List<WatchedOutboxEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("serverId", e.serverId)
                    put("itemId", e.itemId)
                    put("played", e.played)
                    put("positionMs", e.positionMs)
                    put("updatedAtEpochMs", e.updatedAtEpochMs)
                    put("attempts", e.attempts)
                },
            )
        }
        prefs.edit().putString(KEY_OUTBOX, arr.toString()).apply()
    }

    private fun loadOutbox(): List<WatchedOutboxEntry> = parseJsonArray(KEY_OUTBOX, "watched outbox") { o ->
        WatchedOutboxEntry(
            id = o.getString("id"),
            serverId = o.getString("serverId"),
            itemId = o.getString("itemId"),
            played = if (o.has("played") && !o.isNull("played")) o.getBoolean("played") else null,
            positionMs = if (o.has("positionMs") && !o.isNull("positionMs")) o.getLong("positionMs") else null,
            updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L),
            attempts = o.optInt("attempts", 0),
        )
    }

    private fun <T> parseJsonArray(key: String, label: String, mapper: (JSONObject) -> T): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) add(mapper(arr.getJSONObject(i)))
            }
        }.onFailure { FaserfLogger.w(TAG, "Failed to parse $label", it) }.getOrDefault(emptyList())
    }

    private fun metadataKey(serverId: String, itemId: String): String = "$serverId:$itemId"

    private fun saveMetadata(map: Map<String, OfflineRecordMetadata>) {
        val root = JSONObject()
        map.forEach { (k, v) ->
            root.put(
                k,
                JSONObject().apply {
                    put("title", v.title)
                    put("seriesName", v.seriesName)
                    put("episodeLabel", v.episodeLabel)
                    put("posterUrl", v.posterUrl)
                },
            )
        }
        prefs.edit().putString(KEY_METADATA, root.toString()).apply()
    }

    private fun loadMetadata(): Map<String, OfflineRecordMetadata> {
        val raw = prefs.getString(KEY_METADATA, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val o = root.optJSONObject(key) ?: continue
                    put(
                        key,
                        OfflineRecordMetadata(
                            title = o.optString("title").ifBlank { key.substringAfter(':') },
                            seriesName = o.optString("seriesName").takeIf { it.isNotBlank() && it != "null" },
                            episodeLabel = o.optString("episodeLabel").takeIf { it.isNotBlank() && it != "null" },
                            posterUrl = o.optString("posterUrl").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
        }.onFailure { FaserfLogger.w(TAG, "Failed to parse offline metadata", it) }.getOrDefault(emptyMap())
    }

    companion object {
        private const val TAG = "CinemaOfflineStore"
        private const val PREFS_NAME = "cinema_offline_store"
        private const val KEY_RECORDS = "records_json"
        private const val KEY_METADATA = "records_metadata_json"
        private const val KEY_RULES = "rules_json"
        private const val KEY_OUTBOX = "outbox_json"
        private const val KEY_SAF_FOLDER_URI = "saf_download_folder_uri"
        private const val KEY_DOWNLOAD_QUALITY = "default_download_quality_preset"
        private const val LIVE_UPDATE_NOTIF_BASE = 49100
    }
}
