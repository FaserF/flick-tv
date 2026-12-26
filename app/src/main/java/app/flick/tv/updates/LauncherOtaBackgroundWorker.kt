// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.flick.tv.BuildConfig
import app.flick.tv.FlickApplication
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.updater.ApkSafetyChecker
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateRepository
import de.faserf.updater.VersionPrecedence
import java.io.File

/**
 * Background OTA worker executing the configured channel (`stable`/`beta`/`dev`),
 * 3-tier auto-update policy (`check_notify`, `background_download`, `auto_install`),
 * SHA-256 + signature verification, silent install when idle, and OS notifications.
 */
class LauncherOtaBackgroundWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val ota = LauncherOtaSettings(ctx)
        val basePrefs = UpdatePreferencesStore(ctx)
        if (!basePrefs.backgroundNotificationsEnabled) return Result.success()

        val ecoCfg = EcosystemConfigStore.get(ctx).current
        val ownerRepo = ecoCfg.launcherRepo.trim().ifBlank { "FaserF/smarthome-launcher" }
        val channel = ota.channel
        val deviceAbi = BuildConfig.TARGET_ABI.takeIf { it != "universal" }
            ?: ApkSafetyChecker.preferredDeviceAbi()
        val repo = UpdateRepository(
            UpdateCacheStore(ctx),
            appName = ctx.packageName,
            appVersion = BuildConfig.VERSION_NAME,
        )

        val checked = runCatching {
            repo.check(
                ownerRepo = ownerRepo,
                installedVersion = BuildConfig.VERSION_NAME,
                channel = channel,
                force = false,
                bypassCooldown = false,
                isTv = BuildConfig.TV_ONLY,
                flavor = if (BuildConfig.FULL_FLEET) "fullfleet" else null,
                abi = deviceAbi,
                requireAsset = true,
            )
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Background OTA check failed: ${err.message}", err)
            return Result.retry()
        }

        val available = checked as? AppUpdateCheck.Available ?: return Result.success()
        val version = available.target.tagName.removePrefix("v")
        if (!VersionPrecedence.isNewer(available.target.tagName, BuildConfig.VERSION_NAME)) {
            return Result.success()
        }
        if (ota.shouldSkipVersion(version)) return Result.success()

        val summary = available.target.body.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("#") }
        val isPlaying = runCatching {
            (ctx as? FlickApplication)?.ecosystem?.playbackController?.uiState?.value?.isPlaying == true
        }.getOrDefault(false)

        val policy = ota.autoUpdatePolicy
        if (policy == LauncherAutoUpdatePolicy.CHECK_NOTIFY) {
            LauncherUpdateNotifier.notifyAvailable(
                context = ctx,
                version = version,
                channel = channel.wire,
                changelogSummary = summary,
                stagedReady = false,
                isMediaPlaying = isPlaying,
            )
            return Result.success()
        }

        val asset = available.asset
        val sha = available.sha256
        if (asset == null || sha == null) {
            LauncherUpdateNotifier.notifyAvailable(ctx, version, channel.wire, summary, false, isPlaying)
            return Result.success()
        }

        val release = UpdateRelease(
            version = version,
            tag = available.target.tagName,
            assetUrl = asset.browserDownloadUrl,
            sha256 = sha,
            size = asset.size,
            publishedAt = available.target.publishedAt,
            channel = channel.wire,
        )
        val folder = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val tempFile = File.createTempFile("bg-ota-", ".apk", folder)
        return try {
            val digest = UpdateDownload().apkWithBytes(release, tempFile) { _, _, _ -> }
            if (digest != release.sha256 || !ApkSafetyChecker.verifySignatureAgainstInstalled(ctx, tempFile)) {
                tempFile.delete()
                FaserfLogger.w(TAG, "Background OTA verification failed for v$version")
                return Result.failure()
            }
            val canSilentInstall = policy == LauncherAutoUpdatePolicy.AUTO_INSTALL &&
                ota.silentInstallEnabled &&
                !(isPlaying && ota.deferDuringPlayback) &&
                UpdateSilentInstallHelper.detectEngine(ctx) != null

            if (canSilentInstall && UpdateSilentInstallHelper.trySilentInstall(ctx, tempFile)) {
                tempFile.delete()
                LauncherUpdateNotifier.dismiss(ctx)
                Result.success()
            } else {
                LauncherUpdateNotifier.notifyAvailable(
                    context = ctx,
                    version = version,
                    channel = channel.wire,
                    changelogSummary = summary,
                    stagedReady = true,
                    isMediaPlaying = isPlaying,
                )
                Result.success()
            }
        } catch (err: Exception) {
            tempFile.delete()
            FaserfLogger.w(TAG, "Background OTA download failed: ${err.message}", err)
            LauncherUpdateNotifier.notifyAvailable(ctx, version, channel.wire, summary, false, isPlaying)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "LauncherOtaBgWorker"
    }
}
