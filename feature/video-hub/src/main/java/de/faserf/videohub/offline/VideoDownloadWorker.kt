// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.offline

import android.content.Context
import android.os.Environment
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import de.faserf.common.FaserfLogger
import de.faserf.notify.android.LiveUpdateMetadata
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import de.faserf.videoengine.VideoExtractorRouter
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoDownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pure JVM-testable validator ensuring offline downloads ONLY accept valid progressive/muxed
 * media containers and NEVER write raw `.m3u8` / `.mpd` playlist text into `.mp4` files.
 */
object VideoDownloadValidator {

    fun isManifestPlaylistUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT).substringBefore('?')
        return lower.endsWith(".m3u8") ||
            lower.endsWith(".mpd") ||
            lower.contains("/manifest/") ||
            lower.contains("hls_playlist")
    }

    fun isPlaylistContentType(contentType: String?): Boolean {
        val lower = contentType.orEmpty().lowercase(Locale.ROOT)
        return lower.contains("mpegurl") ||
            lower.contains("dash+xml") ||
            lower.contains("text/html") ||
            lower.contains("text/plain")
    }

    /** Validates the initial header bytes of a media payload, rejecting HLS/DASH/HTML text. */
    fun isValidMediaHeader(headBytes: ByteArray, length: Int = headBytes.size): Boolean {
        if (length < 8) return false
        val asciiPrefix = String(headBytes, 0, length.coerceAtMost(32), StandardCharsets.US_ASCII)
            .trimStart()
            .uppercase(Locale.ROOT)
        if (asciiPrefix.startsWith("#EXTM3U") ||
            asciiPrefix.startsWith("<?XML") ||
            asciiPrefix.startsWith("<MPD") ||
            asciiPrefix.startsWith("<!DOCTYPE") ||
            asciiPrefix.startsWith("<HTML")
        ) {
            return false
        }
        val isIsoBmff = headBytes[4] == 'f'.code.toByte() &&
            headBytes[5] == 't'.code.toByte() &&
            headBytes[6] == 'y'.code.toByte() &&
            headBytes[7] == 'p'.code.toByte()
        val isWebmEbml = (headBytes[0].toInt() and 0xFF) == 0x1A &&
            (headBytes[1].toInt() and 0xFF) == 0x45 &&
            (headBytes[2].toInt() and 0xFF) == 0xDF &&
            (headBytes[3].toInt() and 0xFF) == 0xA3
        val isOgg = asciiPrefix.startsWith("OGGS")
        return isIsoBmff || isWebmEbml || isOgg
    }

    /** Selects the highest-quality valid progressive/muxed stream (never an HLS/DASH manifest). */
    fun selectDownloadUrl(bundle: VideoPlaybackBundle, audioOnly: Boolean, maxRes: String): String {
        if (audioOnly) {
            val validAudio = bundle.audioTracks.filter { it.url.isNotBlank() && !isManifestPlaylistUrl(it.url) }
            return validAudio.firstOrNull { it.isOriginal && !it.isDrc }?.url
                ?: validAudio.firstOrNull { it.isOriginal }?.url
                ?: validAudio.maxByOrNull { it.bitrate }?.url.orEmpty()
        }
        val cap = maxRes.filter(Char::isDigit).toIntOrNull() ?: 1080
        val muxed = bundle.videoStreams.filter {
            it.isMuxed && !it.isHls && it.url.isNotBlank() && !isManifestPlaylistUrl(it.url)
        }
        return muxed.filter { it.height in 1..cap }.maxByOrNull { it.height }?.url
            ?: muxed.maxByOrNull { it.height }?.url
            .orEmpty()
    }
}

/** WorkManager worker persisting valid muxed `.mp4` / `.m4a` offline downloads locally. */
class VideoDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val videoId = inputData.getString(KEY_VIDEO_ID).orEmpty().trim()
        if (videoId.isEmpty()) return@withContext Result.failure()
        val title = inputData.getString(KEY_TITLE).orEmpty().ifBlank { videoId }
        val channelName = inputData.getString(KEY_CHANNEL).orEmpty()
        val thumbnailUrl = inputData.getString(KEY_THUMBNAIL).orEmpty()
        val audioOnly = inputData.getBoolean(KEY_AUDIO_ONLY, false)
        val maxRes = inputData.getString(KEY_MAX_RES).orEmpty().ifBlank { "1080p" }
        val initial = VideoDownloadItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
            thumbnailUrl = thumbnailUrl,
            audioOnly = audioOnly,
            status = VideoDownloadStatus.DOWNLOADING,
            updatedAtMs = System.currentTimeMillis(),
        )
        upsertRecord(applicationContext, initial)

        val url = inputData.getString(KEY_STREAM_URL).orEmpty()
            .ifBlank { resolveDownloadUrl(videoId, audioOnly, maxRes) }
        if (url.isBlank()) {
            upsertRecord(applicationContext, initial.copy(status = VideoDownloadStatus.FAILED, errorMessage = "No muxed MP4 stream available"))
            return@withContext Result.failure()
        }
        if (VideoDownloadValidator.isManifestPlaylistUrl(url)) {
            val msg = "HLS/DASH playlist cannot be saved directly as MP4"
            upsertRecord(applicationContext, initial.copy(status = VideoDownloadStatus.FAILED, errorMessage = msg))
            return@withContext Result.failure()
        }

        val dir = downloadDirectory(applicationContext)
        val ext = if (audioOnly) "m4a" else "mp4"
        val outFile = File(dir, "${safeFileName(videoId)}.$ext")
        val tmpFile = File(dir, "${safeFileName(videoId)}.$ext.part")

        runCatching {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val contentType = resp.header("Content-Type").orEmpty()
                if (VideoDownloadValidator.isPlaylistContentType(contentType)) {
                    throw IllegalStateException("Server returned non-media payload ($contentType)")
                }
                val body = resp.body ?: throw IllegalStateException("Empty body")
                val total = body.contentLength()
                var copied = 0L
                var lastPct = -1
                var headerValidated = false
                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (!isStopped) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            if (!headerValidated) {
                                if (!VideoDownloadValidator.isValidMediaHeader(buf, read)) {
                                    throw IllegalStateException("Rejected non-container payload (manifest or HTML text)")
                                }
                                headerValidated = true
                            }
                            output.write(buf, 0, read)
                            copied += read
                            val pct = if (total > 0L) ((copied * 100L) / total).toInt().coerceIn(0, 99) else 0
                            if (pct != lastPct && pct % 5 == 0) {
                                lastPct = pct
                                setProgress(workDataOf(KEY_PROGRESS to pct, KEY_VIDEO_ID to videoId))
                                upsertRecord(applicationContext, initial.copy(progressPercent = pct, fileSizeBytes = copied, updatedAtMs = System.currentTimeMillis()))
                                publishLiveUpdate(applicationContext, videoId, title, pct, ongoing = true)
                            }
                        }
                    }
                }
                if (isStopped || !headerValidated) {
                    tmpFile.delete()
                    upsertRecord(applicationContext, initial.copy(status = VideoDownloadStatus.CANCELLED))
                    publishLiveUpdate(applicationContext, videoId, title, lastPct.coerceAtLeast(0), ongoing = false, statusText = "Cancelled")
                    return@withContext Result.failure()
                }
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
                upsertRecord(
                    applicationContext,
                    initial.copy(
                        progressPercent = 100,
                        status = VideoDownloadStatus.COMPLETED,
                        localPath = outFile.absolutePath,
                        fileSizeBytes = outFile.length(),
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
                publishLiveUpdate(applicationContext, videoId, title, 100, ongoing = false, statusText = "Saved")
                Result.success(workDataOf(KEY_VIDEO_ID to videoId, KEY_PROGRESS to 100))
            }
        }.onFailure { err ->
            tmpFile.delete()
            FaserfLogger.w(TAG, "Offline download failed for $videoId: ${err.message}", err)
            upsertRecord(applicationContext, initial.copy(status = VideoDownloadStatus.FAILED, errorMessage = err.message, updatedAtMs = System.currentTimeMillis()))
            val errDetail = err.message?.trim()?.take(80).orEmpty()
            val failText = if (errDetail.isNotEmpty()) "Failed: $errDetail" else "Failed"
            publishLiveUpdate(applicationContext, videoId, title, 0, ongoing = false, statusText = failText)
        }.getOrElse { Result.failure() }
    }

    private suspend fun resolveDownloadUrl(videoId: String, audioOnly: Boolean, maxRes: String): String {
        val router = VideoExtractorRouter(RuntimeExtractorConfigStore(File(applicationContext.filesDir, "video_extractor_config.json")))
        val bundle = router.resolvePlayback(videoId, VideoSettingsConfig.DEFAULT) ?: return ""
        return VideoDownloadValidator.selectDownloadUrl(bundle, audioOnly, maxRes)
    }

    companion object {
        private const val TAG = "VideoDownloadWorker"
        private const val PREFS = "video_hub_downloads"
        private const val KEY_RECORDS = "records_v1"
        private const val KEY_VIDEO_ID = "video_id"
        private const val KEY_TITLE = "title"
        private const val KEY_CHANNEL = "channel"
        private const val KEY_THUMBNAIL = "thumbnail"
        private const val KEY_AUDIO_ONLY = "audio_only"
        private const val KEY_MAX_RES = "max_res"
        private const val KEY_STREAM_URL = "stream_url"
        private const val KEY_PROGRESS = "progress"
        private const val LIVE_UPDATE_NOTIF_BASE = 49200

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }

        fun enqueue(
            context: Context,
            videoId: String,
            title: String,
            channelName: String = "",
            thumbnailUrl: String = "",
            audioOnly: Boolean = false,
            maxResolution: String = "1080p",
            streamUrl: String = "",
        ): VideoDownloadItem {
            val item = VideoDownloadItem(videoId, title, channelName, thumbnailUrl, audioOnly, status = VideoDownloadStatus.QUEUED, updatedAtMs = System.currentTimeMillis())
            upsertRecord(context, item)
            val req = OneTimeWorkRequestBuilder<VideoDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_VIDEO_ID to videoId, KEY_TITLE to title, KEY_CHANNEL to channelName, KEY_THUMBNAIL to thumbnailUrl, KEY_AUDIO_ONLY to audioOnly, KEY_MAX_RES to maxResolution, KEY_STREAM_URL to streamUrl))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork("video_dl_$videoId", ExistingWorkPolicy.REPLACE, req)
            return item
        }

        fun cancelOrDelete(context: Context, videoId: String) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork("video_dl_$videoId")
            val all = listDownloads(context)
            all.firstOrNull { it.videoId == videoId }?.localPath?.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
            saveAll(context, all.filterNot { it.videoId == videoId })
        }

        fun listDownloads(context: Context): List<VideoDownloadItem> {
            val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RECORDS, "[]").orEmpty()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    VideoDownloadItem(
                        videoId = o.optString("videoId"),
                        title = o.optString("title"),
                        channelName = o.optString("channelName"),
                        thumbnailUrl = o.optString("thumbnailUrl"),
                        audioOnly = o.optBoolean("audioOnly", false),
                        progressPercent = o.optInt("progressPercent", 0),
                        status = runCatching { VideoDownloadStatus.valueOf(o.optString("status")) }.getOrDefault(VideoDownloadStatus.QUEUED),
                        localPath = o.optString("localPath"),
                        fileSizeBytes = o.optLong("fileSizeBytes", 0L),
                        errorMessage = o.optString("errorMessage").takeIf { it.isNotBlank() },
                        updatedAtMs = o.optLong("updatedAtMs", 0L),
                    )
                }
            }.onFailure { err -> FaserfLogger.w(TAG, "Parse downloads failed: ${err.message}", err) }.getOrDefault(emptyList())
        }

        private fun upsertRecord(context: Context, item: VideoDownloadItem) {
            saveAll(context, (listOf(item) + listDownloads(context).filterNot { it.videoId == item.videoId }).take(200))
        }

        /** Publishes or ends v11 `ProgressStyle` Live Update notification metadata for a video download. */
        fun publishLiveUpdate(
            context: Context,
            videoId: String,
            title: String,
            progressPercent: Int,
            ongoing: Boolean,
            statusText: String = "",
        ): LiveUpdateMetadata {
            val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
            val pct = progressPercent.coerceIn(0, 100)
            val isFailed = !ongoing && statusText.startsWith("Failed", ignoreCase = true)
            val notifId = LIVE_UPDATE_NOTIF_BASE + (videoId.hashCode() and 0x0FFF)
            val openPi = android.app.PendingIntent.getActivity(
                context,
                notifId,
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://video")).apply {
                    setPackage(context.packageName)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            val body = when {
                ongoing && isDe -> "Wird heruntergeladen ($pct%)"
                ongoing -> "Downloading ($pct%)"
                statusText.isNotBlank() -> statusText
                isDe -> "Abgeschlossen"
                else -> "Done"
            }
            val req = RichNotificationRequest(
                channelId = "video_hub_downloads",
                notificationId = notifId,
                tag = "video_dl_$videoId",
                groupKey = "live_updates:video_downloads",
                groupSummaryTitle = if (isDe) "Video-Downloads" else "Video Downloads",
                subText = "Video Hub",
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
                    RichNotificationDispatcher.publish(context, req)
                } else {
                    RichNotificationDispatcher.endLiveUpdate(
                        context,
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

        private fun saveAll(context: Context, items: List<VideoDownloadItem>) {
            val arr = JSONArray().apply {
                items.forEach { d ->
                    put(JSONObject().put("videoId", d.videoId).put("title", d.title).put("channelName", d.channelName).put("thumbnailUrl", d.thumbnailUrl).put("audioOnly", d.audioOnly).put("progressPercent", d.progressPercent).put("status", d.status.name).put("localPath", d.localPath).put("fileSizeBytes", d.fileSizeBytes).put("errorMessage", d.errorMessage.orEmpty()).put("updatedAtMs", d.updatedAtMs))
                }
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_RECORDS, arr.toString()).apply()
        }

        private fun downloadDirectory(context: Context): File =
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "video_hub").apply { mkdirs() }

        private fun safeFileName(raw: String): String = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
    }
}
