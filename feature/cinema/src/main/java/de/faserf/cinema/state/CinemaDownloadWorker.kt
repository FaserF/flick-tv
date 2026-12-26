// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.faserf.cinemaproto.api.JellyfinDeviceProfile
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.offline.OfflineDownloadState
import de.faserf.cinemaproto.offline.OfflineMediaRecord
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * WorkManager foreground worker (`FOREGROUND_SERVICE_DATA_SYNC`) downloading queued
 * Jellyfin/Emby items with Range resume support and syncing offline watched-state outbox mutations.
 */
class CinemaDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val httpClient = CinemaHttpClients.downloadClient()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val vaultManager = CinemaVaultManager(applicationContext, httpClient)
        val store = CinemaOfflineStore(applicationContext)
        try {
            setForeground(createForegroundInfo("Syncing Cinema downloads", 0))
            store.flushOutbox(vaultManager)
            val serverId = inputData.getString(KEY_SERVER_ID)
            val itemId = inputData.getString(KEY_ITEM_ID)
            val qualityWire = inputData.getString(KEY_QUALITY)
            if (!serverId.isNullOrBlank() && !itemId.isNullOrBlank()) {
                val ok = downloadSingle(vaultManager, store, serverId, itemId, StreamQualityPreset.fromWire(qualityWire))
                return@withContext if (ok) Result.success() else Result.retry()
            }
            val queued = store.evaluateRules(vaultManager) +
                store.records.value.filter { it.state == OfflineDownloadState.QUEUED }
            var allOk = true
            for (rec in queued.distinctBy { "${it.serverId}:${it.itemId}" }) {
                if (isStopped) return@withContext Result.retry()
                val ok = downloadSingle(vaultManager, store, rec.serverId, rec.itemId, rec.qualityPreset, rec.seriesId)
                if (!ok) allOk = false
            }
            if (allOk) Result.success() else Result.retry()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.e(TAG, "CinemaDownloadWorker failed", ex)
            Result.retry()
        } finally {
            vaultManager.close()
        }
    }

    private suspend fun downloadSingle(
        vaultManager: CinemaVaultManager,
        store: CinemaOfflineStore,
        serverId: String,
        itemId: String,
        quality: StreamQualityPreset,
        seriesId: String? = null,
    ): Boolean {
        val resolvedServer = vaultManager.ensureUserIdResolved(serverId) ?: return false
        val client = vaultManager.clientFor(resolvedServer)
        val details = runCatching { client.browse.getItemDetails(itemId) }.getOrNull()
        val displayTitle = details?.name ?: itemId
        val epLabel = if (details?.parentIndexNumber != null && details.indexNumber != null) {
            "S%02dE%02d".format(details.parentIndexNumber, details.indexNumber)
        } else {
            null
        }
        store.setRecordMetadata(
            serverId,
            itemId,
            OfflineRecordMetadata(
                title = displayTitle,
                seriesName = details?.seriesName,
                episodeLabel = epLabel,
                posterUrl = details?.primaryImageUrl,
            ),
        )
        val source = details?.mediaSources?.firstOrNull()
        val mediaSourceId = source?.id?.takeIf { it.isNotBlank() } ?: itemId
        val useTranscode = quality != StreamQualityPreset.ORIGINAL && quality.maxBitrateBps != null
        val container = if (useTranscode) "ts" else {
            source?.container?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "hls" } ?: "mkv"
        }
        val fileName = "${serverId}_$itemId.$container"
        val safUri = store.downloadFolderUri.value?.let { raw ->
            runCatching { DocumentFile.fromTreeUri(applicationContext, Uri.parse(raw)) }.getOrNull()
        }
        val targetDoc = safUri?.takeIf { it.canWrite() }?.let { tree ->
            tree.findFile(fileName) ?: tree.createFile("application/octet-stream", fileName)
        }
        val targetFile = File(store.downloadsDir, fileName)
        val resolvedLocalPath = targetDoc?.uri?.toString() ?: targetFile.absolutePath
        val existingBytes = if (targetDoc != null) targetDoc.length() else if (targetFile.exists()) targetFile.length() else 0L
        return try {
            val downloadUrl = if (useTranscode) {
                // Build progressive MPEG-TS transcode profile when a capped offline quality is chosen.
                val profile = JellyfinDeviceProfile.buildDownloadTranscodeProfile(
                    quality = quality,
                    isEmby = resolvedServer.kind == MediaServerKind.EMBY,
                )
                val maxBps = profile.optLong("MaxStreamingBitrate", quality.maxBitrateBps ?: 10_000_000L)
                client.transport.buildUrl(
                    "/Videos/$itemId/stream.ts",
                    mapOf(
                        "Static" to "false",
                        "MediaSourceId" to mediaSourceId,
                        "VideoCodec" to "h264",
                        "AudioCodec" to "aac",
                        "VideoBitrate" to maxBps.toString(),
                        "MaxAudioChannels" to "2",
                        "api_key" to resolvedServer.token,
                    ),
                )
            } else {
                client.playback.buildDirectStreamUrl(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    container = container,
                )
            }
            val reqBuilder = Request.Builder().url(downloadUrl)
            resolvedServer.token?.takeIf { it.isNotBlank() }?.let { token ->
                reqBuilder.header("X-Emby-Token", token)
                reqBuilder.header("X-MediaBrowser-Token", token)
            }
            if (existingBytes > 0L) reqBuilder.header("Range", "bytes=$existingBytes-")
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("Download HTTP ${resp.code}")
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("mpegurl") || contentType.contains("text/plain")) {
                    throw IllegalStateException("Refusing playlist/text response ($contentType) for offline media")
                }
                val append = resp.code == 206 && existingBytes > 0L
                val total = (resp.body?.contentLength()?.takeIf { it > 0 } ?: 0L) + if (append) existingBytes else 0L
                var written = if (append) existingBytes else 0L
                var lastPct = -1
                resp.body?.byteStream()?.use { input ->
                    val outStream = if (targetDoc != null) {
                        applicationContext.contentResolver.openOutputStream(targetDoc.uri, if (append) "wa" else "w")
                            ?: FileOutputStream(targetFile, append)
                    } else {
                        FileOutputStream(targetFile, append)
                    }
                    outStream.use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isStopped) return false
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            written += read
                            val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 99) else 0
                            if (pct != lastPct) {
                                lastPct = pct
                                store.upsertRecord(
                                    OfflineMediaRecord(
                                        itemId = itemId,
                                        seriesId = seriesId ?: details?.seriesId,
                                        serverId = serverId,
                                        state = OfflineDownloadState.DOWNLOADING,
                                        progressPercent = pct,
                                        localPath = resolvedLocalPath,
                                        sizeBytes = written,
                                        qualityPreset = quality,
                                        lastUpdatedEpochMs = System.currentTimeMillis(),
                                    ),
                                )
                                setForeground(createForegroundInfo("Downloading $displayTitle ($pct%)", pct))
                            }
                        }
                    }
                }
                store.upsertRecord(
                    OfflineMediaRecord(
                        itemId = itemId,
                        seriesId = seriesId ?: details?.seriesId,
                        serverId = serverId,
                        state = OfflineDownloadState.COMPLETED,
                        progressPercent = 100,
                        localPath = resolvedLocalPath,
                        sizeBytes = written,
                        qualityPreset = quality,
                        lastUpdatedEpochMs = System.currentTimeMillis(),
                    ),
                )
            }
            true
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Download failed for $itemId", ex)
            store.upsertRecord(
                OfflineMediaRecord(
                    itemId = itemId,
                    seriesId = seriesId ?: details?.seriesId,
                    serverId = serverId,
                    state = OfflineDownloadState.FAILED,
                    localPath = targetFile.absolutePath,
                    sizeBytes = existingBytes,
                    qualityPreset = quality,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                ),
            )
            false
        }
    }

    private fun createForegroundInfo(text: String, progress: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager?.getNotificationChannel(CHANNEL_ID) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Cinema Downloads", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val openPi = android.app.PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://cinema")).apply {
                setPackage(applicationContext.packageName)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(if (isDe) "SmartHome Cinema-Download" else "SmartHome Cinema download")
            .setSubText("Cinema")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(100, progress, progress == 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "CinemaDownloadWorker"
        private const val CHANNEL_ID = "cinema_downloads"
        private const val NOTIFICATION_ID = 48641
        private const val KEY_SERVER_ID = "server_id"
        private const val KEY_ITEM_ID = "item_id"
        private const val KEY_QUALITY = "quality"

        fun enqueueDownload(
            context: Context,
            serverId: String,
            itemId: String,
            quality: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
            wifiOnly: Boolean = true,
        ) {
            val data = Data.Builder()
                .putString(KEY_SERVER_ID, serverId)
                .putString(KEY_ITEM_ID, itemId)
                .putString(KEY_QUALITY, quality.wireName)
                .build()
            val req = OneTimeWorkRequestBuilder<CinemaDownloadWorker>()
                .setInputData(data)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("cinema_dl_${serverId}_$itemId", ExistingWorkPolicy.KEEP, req)
        }

        fun pauseOrCancel(context: Context, serverId: String, itemId: String) {
            WorkManager.getInstance(context).cancelUniqueWork("cinema_dl_${serverId}_$itemId")
        }

        fun enqueueSyncAndOutbox(context: Context, wifiOnly: Boolean = true) {
            val req = OneTimeWorkRequestBuilder<CinemaDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("cinema_sync_rules", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
