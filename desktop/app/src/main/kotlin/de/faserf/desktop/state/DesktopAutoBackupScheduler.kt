// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.RemoteBackupClient
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path

/**
 * 24-hour single-latest auto-backup loop for Windows Desktop with SHA-256 deduplication.
 */
class DesktopAutoBackupScheduler(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val client: RemoteBackupClient = RemoteBackupClient(),
) {
    private val stateFile: Path = dataDir.resolve("auto-backup-state.json")
    private var job: Job? = null

    fun loadState(): Pair<Long, String> = runCatching {
        if (!Files.isRegularFile(stateFile)) return@runCatching 0L to ""
        val obj = JSONObject(Files.readString(stateFile))
        obj.optLong("lastBackupAt", 0L) to obj.optString("lastSha256", "")
    }.getOrDefault(0L to "")

    private fun saveState(atMs: Long, sha256: String) {
        runCatching {
            DesktopCache.createPrivateDirectories(dataDir)
            Files.writeString(stateFile, JSONObject().put("lastBackupAt", atMs).put("lastSha256", sha256).toString())
        }
    }

    suspend fun runOnce(
        prefs: DesktopPreferences,
        token: String,
        appVersion: String = "0.5.0",
        force: Boolean = false,
    ): String {
        val baseUrl = prefs.mediaHubBaseUrl.trimEnd('/')
        if (baseUrl.isBlank()) return "Media Hub URL not configured"
        val (lastAt, lastSha) = loadState()
        val now = System.currentTimeMillis()
        if (!force && lastAt > 0L && now - lastAt < DAY_MS) return "Skipped (not due)"

        val (doc, bytes) = DesktopConfigBackupAdapter.exportBytes(prefs, asZip = false, appVersion = appVersion)
        val sha = doc.meta.contentSha256
        if (!force && sha.isNotBlank() && sha == lastSha) {
            saveState(now, sha)
            return "Skipped (unchanged)"
        }
        return client.uploadLatest(
            baseUrl = baseUrl,
            token = token,
            deviceId = doc.meta.deviceId,
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            appVersion = appVersion,
            payload = bytes,
            isZip = false,
            contentSha256 = sha,
            note = if (force) "manual" else "auto-24h",
            auto = !force,
        ).fold(
            onSuccess = { res ->
                saveState(now, sha)
                if (res.unchanged) "Server already up to date" else "Uploaded latest (${sha.take(8)})"
            },
            onFailure = { err ->
                DesktopLog.w(TAG, err) { "Desktop backup upload failed" }
                "Backup upload failed: ${err.message}"
            },
        )
    }

    fun start(
        scope: CoroutineScope,
        prefsProvider: () -> DesktopPreferences,
        tokenProvider: () -> String,
    ) {
        stop()
        job = scope.launch {
            while (isActive) {
                val p = prefsProvider()
                if (p.autoBackupEnabled && p.mediaHubBaseUrl.isNotBlank()) {
                    runOnce(p, tokenProvider(), force = false)
                }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private companion object {
        const val TAG = "DesktopAutoBackup"
        const val DAY_MS = 24L * 60L * 60L * 1000L
        const val CHECK_INTERVAL_MS = 60L * 60L * 1000L
    }
}

suspend fun DesktopAppController.backupNow(): String = autoBackup.runOnce(
    prefs = state.value.preferences,
    token = getSecret("launcher_bearer_token"),
    force = true,
)

suspend fun DesktopAppController.restoreLatestFromServer(): Result<de.faserf.configbackup.LauncherConfigDocument> {
    val prefs = state.value.preferences
    val url = prefs.mediaHubBaseUrl.trimEnd('/')
    if (url.isBlank()) return Result.failure(IllegalStateException("Media Hub URL not configured"))
    return de.faserf.configbackup.RemoteBackupClient().downloadLatest(
        baseUrl = url,
        token = getSecret("launcher_bearer_token"),
        deviceId = DesktopConfigBackupAdapter.deviceId(),
    ).mapCatching { bytes -> DesktopConfigBackupAdapter.parseBytes(bytes) }
}
