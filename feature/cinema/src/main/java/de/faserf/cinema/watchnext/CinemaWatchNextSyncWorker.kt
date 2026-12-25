package de.faserf.cinema.watchnext

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.settings.FaserfDeepLink
import de.faserf.cinemaproto.settings.FaserfDeepLinks
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Publishes deduplicated Continue Watching and Next Up entries from all configured
 * Jellyfin/Emby servers into Android TV's Watch Next rail (`TvContractCompat.WatchNextPrograms`).
 */
class CinemaWatchNextSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!DeviceModeHelper.isTvHardware(applicationContext)) {
            return@withContext Result.success()
        }
        val vaultManager = CinemaVaultManager(applicationContext)
        try {
            vaultManager.ensureAllUserIdsResolved()
            val clients = vaultManager.allClients()
            if (clients.isEmpty()) return@withContext Result.success()
            val preferredId = vaultManager.activeServer?.id
            val resume = MediaServerApiClient.getContinueWatchingMerged(clients, limitPerServer = 12, preferredServerId = preferredId)
                .map { it.primary to TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE }
            val nextUp = MediaServerApiClient.getNextUpMerged(clients, limitPerServer = 12, preferredServerId = preferredId)
                .map { it.primary to TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT }
            val combined = (resume + nextUp).distinctBy { (item, _) -> "${item.serverId}:${item.id}" }.take(MAX_PROGRAMS)
            publishToWatchNext(combined)
            Result.success()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Watch Next sync failed", ex)
            Result.retry()
        } finally {
            vaultManager.close()
        }
    }

    private fun publishToWatchNext(entries: List<Pair<MediaItem, Int>>) {
        val resolver = applicationContext.contentResolver
        runCatching {
            resolver.delete(TvContractCompat.WatchNextPrograms.CONTENT_URI, null, null)
        }.onFailure {
            FaserfLogger.w(TAG, "Unable to clear previous Watch Next rows (non-TV or permission)", it)
            return
        }
        entries.forEach { (item, type) ->
            runCatching {
                val baseDeepLink = FaserfDeepLinks.build(
                    FaserfDeepLink.CinemaPlay(
                        itemId = item.id,
                        serverId = item.serverId,
                        startMs = item.playbackPositionMs.takeIf { it > 0L },
                    ),
                )
                val lib = item.libraryName?.trim().orEmpty()
                val deepLink = if (lib.isNotBlank()) {
                    val sep = if (baseDeepLink.contains('?')) '&' else '?'
                    "$baseDeepLink${sep}lib=${Uri.encode(lib)}"
                } else {
                    baseDeepLink
                }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).setPackage(applicationContext.packageName)
                val builder = WatchNextProgram.Builder()
                    .setType(
                        if (item.type.equals("Movie", ignoreCase = true)) {
                            TvContractCompat.WatchNextPrograms.TYPE_MOVIE
                        } else {
                            TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE
                        },
                    )
                    .setWatchNextType(type)
                    .setTitle(item.seriesName?.takeIf { it.isNotBlank() } ?: item.name)
                    .setDescription(item.overview.orEmpty())
                    .setInternalProviderId("${item.serverId}:${item.id}")
                    .setIntent(intent)
                    .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                item.primaryImageUrl?.let { builder.setPosterArtUri(Uri.parse(it)) }
                item.backdropImageUrl?.let { builder.setThumbnailUri(Uri.parse(it)) }
                item.runTimeMs?.takeIf { it > 0L }?.let { builder.setDurationMillis(it.toInt()) }
                if (item.playbackPositionMs > 0L) {
                    builder.setLastPlaybackPositionMillis(item.playbackPositionMs.toInt())
                }
                resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, builder.build().toContentValues())
            }.onFailure {
                FaserfLogger.w(TAG, "Skipped Watch Next insert for ${item.id}", it)
            }
        }
    }

    companion object {
        private const val TAG = "CinemaWatchNextSync"
        private const val UNIQUE_PERIODIC_NAME = "cinema_watch_next_periodic"
        private const val MAX_PROGRAMS = 20

        fun shouldSchedule(context: Context): Boolean = DeviceModeHelper.isTvHardware(context)

        private fun syncConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        fun schedulePeriodic(context: Context) {
            val wm = WorkManager.getInstance(context)
            if (!shouldSchedule(context)) {
                wm.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<CinemaWatchNextSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(syncConstraints())
                .build()
            wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun triggerNow(context: Context) {
            if (!shouldSchedule(context)) return
            val req = OneTimeWorkRequestBuilder<CinemaWatchNextSyncWorker>()
                .setConstraints(syncConstraints())
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }
    }
}
