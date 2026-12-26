// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.flick.tv.BuildConfig
import app.flick.tv.FlickApplication
import de.faserf.common.FaserfLogger
import de.faserf.configbackup.RemoteBackupClient
import org.json.JSONObject

/**
 * Uploads a redacted v2 launcher config snapshot every 24h to `/api/v1/launcher/backups`
 * (strictly 1 `latest` per client; skips upload when canonical SHA-256 is unchanged).
 */
class AutoBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val res = runBackupNow(applicationContext, auto = true, force = false)
        return if (res.optBoolean("ok", false) || res.optString("skipped").isNotBlank()) {
            Result.success()
        } else {
            Result.retry()
        }
    }

    companion object {
        suspend fun runBackupNow(
            context: Context,
            auto: Boolean = false,
            force: Boolean = true,
        ): JSONObject {
            val app = context.applicationContext as? FlickApplication
                ?: return JSONObject().put("ok", false).put("error", "Application unavailable")
            val eco = app.ecosystem.configStore.current
            if (auto && !eco.autoBackupEnabled) {
                return JSONObject().put("ok", true).put("skipped", "disabled")
            }
            val baseUrl = eco.mediaHubUrl.trimEnd('/')
            if (baseUrl.isBlank()) {
                return JSONObject().put("ok", false).put("skipped", "unconfigured").put("error", "Media Hub URL not set")
            }
            val adapter = UnifiedLauncherConfigAdapter(context)
            val (doc, bytes) = adapter.exportBytes(asZip = false, includePlaintextSecrets = false)
            val sha = doc.meta.contentSha256
            if (!force && sha.isNotBlank() && sha == AutoBackupScheduler.lastUploadedSha256(context)) {
                return JSONObject().put("ok", true).put("unchanged", true).put("skipped", "local_sha_match").put("sha256", sha)
            }
            val client = RemoteBackupClient()
            val uploadRes = client.uploadLatest(
                baseUrl = baseUrl,
                token = eco.mediaHubToken,
                deviceId = doc.meta.deviceId,
                platform = doc.meta.platform,
                appVersion = BuildConfig.VERSION_NAME,
                payload = bytes,
                isZip = false,
                contentSha256 = sha,
                note = if (auto) "auto-24h" else "manual",
                auto = auto,
            )
            return uploadRes.fold(
                onSuccess = { out ->
                    AutoBackupScheduler.recordUpload(context, sha)
                    FaserfLogger.i("AutoBackup", "Uploaded latest (${doc.meta.platform.wire}) unchanged=${out.unchanged}")
                    JSONObject()
                        .put("ok", true)
                        .put("unchanged", out.unchanged)
                        .put("backup_id", out.backup.backupId)
                        .put("sha256", sha)
                        .put("platform", doc.meta.platform.wire)
                },
                onFailure = { err ->
                    FaserfLogger.w("AutoBackup", "Backup upload failed: ${err.message}")
                    JSONObject().put("ok", false).put("error", err.message ?: "Upload failed")
                },
            )
        }
    }
}
