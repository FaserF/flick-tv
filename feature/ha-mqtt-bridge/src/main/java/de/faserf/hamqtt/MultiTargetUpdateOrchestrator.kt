package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class UpdateEntityState(
    val target: String,
    val title: String,
    val installedVersion: String,
    val latestVersion: String,
    val inProgress: Boolean = false,
    val updatePercentage: Int? = null,
    val releaseSummary: String = "",
    val releaseUrl: String = "",
    val error: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("installed_version", installedVersion)
        put("latest_version", latestVersion.ifBlank { installedVersion })
        put("title", title)
        put("in_progress", inProgress)
        if (updatePercentage != null) put("update_percentage", updatePercentage.coerceIn(0, 100))
        if (releaseSummary.isNotBlank()) put("release_summary", releaseSummary.take(255))
        if (releaseUrl.isNotBlank()) put("release_url", releaseUrl)
        if (error.isNotBlank()) put("error", error.take(255))
    }
}

/**
 * Orchestrates all 4 actionable MQTT `update` entities:
 *  1) `os` — Android TV System / OS OTA updates
 *  2) `launcher` — FaserF/flick-tv GitHub Releases signed APK self-update
 *  3) `smarttube` — SmartTube official GitHub Releases silent update
 *  4) `play_store` — ONE aggregated Google Play Store "Update all" entity
 */
class MultiTargetUpdateOrchestrator(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val onStatePublished: (UpdateEntityState) -> Unit,
) {
    private val http = BridgeHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun currentLauncherVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
    }.getOrDefault("0.0.0")

    private fun findSmartTubePackage(): String? {
        val candidates = listOf(
            configStore.current.smartTubePackage,
            "com.teamsmarttube.videomanager.tv",
            "org.smarttube.stable",
            "org.smarttube.beta",
            "com.liskovsoft.smarttubetv.beta",
            "com.liskovsoft.smarttubetv",
        ).distinct()
        return candidates.firstOrNull { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    suspend fun checkAll(): List<UpdateEntityState> = listOf(
        checkOsUpdate(),
        checkLauncherUpdate(),
        checkSmartTubeUpdate(),
        checkPlayStoreUpdates(),
    ).also { list -> list.forEach(onStatePublished) }

    suspend fun checkOsUpdate(): UpdateEntityState = withContext(Dispatchers.IO) {
        val patch = Build.VERSION.SECURITY_PATCH
        val installed = "Android ${Build.VERSION.RELEASE} ($patch)"
        val pendingSummary = adb.shell(
            "dumpsys package com.google.android.gms | grep -i -E 'update_available|ota' | head -n 3",
            configStore.current.localAdbHost,
            configStore.current.localAdbPort,
        ).getOrNull().orEmpty().trim()
        val hasPending = pendingSummary.contains("update_available=true", ignoreCase = true)
        UpdateEntityState(
            target = "os",
            title = "Android TV OS",
            installedVersion = installed,
            latestVersion = if (hasPending) "$installed (OTA pending)" else installed,
            releaseSummary = pendingSummary.ifBlank { "System security patch $patch" },
        )
    }

    suspend fun installOsUpdate() = withContext(Dispatchers.IO) {
        val base = UpdateEntityState("os", "Android TV OS", "Android ${Build.VERSION.RELEASE}", "Checking OTA...", inProgress = true, updatePercentage = 10)
        onStatePublished(base)
        runCatching {
            val intent = Intent("android.settings.SYSTEM_UPDATE_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        delay(2_500L)
        LauncherAccessibilityService.instance?.clickNodeByText(listOf("Check for update", "Nach Updates suchen", "Download", "Herunterladen", "Install", "Installieren"))
        onStatePublished(base.copy(inProgress = false, updatePercentage = null, releaseSummary = "System update flow opened on TV"))
    }

    suspend fun checkLauncherUpdate(): UpdateEntityState = checkGitHubRelease(
        target = "launcher",
        title = "Launcher",
        repo = configStore.current.launcherRepo,
        installedVersion = currentLauncherVersion(),
        assetHint = ".apk",
    )

    suspend fun installLauncherUpdate() {
        val st = checkLauncherUpdate()
        val url = fetchLatestApkUrl(configStore.current.launcherRepo) ?: run {
            onStatePublished(st.copy(error = "No APK asset found in latest release"))
            return
        }
        downloadAndInstallApk(st, url)
    }

    suspend fun checkSmartTubeUpdate(): UpdateEntityState {
        val pkg = findSmartTubePackage() ?: return UpdateEntityState(
            target = "smarttube",
            title = "SmartTube",
            installedVersion = "not installed",
            latestVersion = "not installed",
            releaseSummary = "SmartTube not detected on device",
        )
        val installed = runCatching {
            context.packageManager.getPackageInfo(pkg, 0).versionName ?: "0.0.0"
        }.getOrDefault("0.0.0")
        return checkGitHubRelease(
            target = "smarttube",
            title = "SmartTube",
            repo = "yuliskov/SmartTube",
            installedVersion = installed,
            assetHint = "smarttube",
        )
    }

    suspend fun installSmartTubeUpdate() {
        val st = checkSmartTubeUpdate()
        val url = fetchLatestApkUrl("yuliskov/SmartTube") ?: run {
            onStatePublished(st.copy(error = "No SmartTube APK asset found"))
            return
        }
        downloadAndInstallApk(st, url)
    }

    suspend fun checkPlayStoreUpdates(): UpdateEntityState = withContext(Dispatchers.IO) {
        val notice = LauncherNotificationListenerService.lastPlayStoreUpdateNotice
        val sessions = adb.shell(
            "pm list packages -i | grep 'installer=com.android.vending' | wc -l",
            configStore.current.localAdbHost,
            configStore.current.localAdbPort,
        ).getOrNull()?.trim().orEmpty()
        val installedLabel = if (sessions.isNotBlank()) "$sessions Play apps" else "Play Store"
        val hasNotice = notice.isNotBlank()
        UpdateEntityState(
            target = "play_store",
            title = "Google Play Store Updates",
            installedVersion = installedLabel,
            latestVersion = if (hasNotice) "updates pending" else installedLabel,
            releaseSummary = if (hasNotice) notice else "All Play Store apps managed via aggregated updater",
        )
    }

    suspend fun installPlayStoreUpdates() = withContext(Dispatchers.IO) {
        val base = UpdateEntityState("play_store", "Google Play Store Updates", "Play Store", "Updating all...", inProgress = true, updatePercentage = 5)
        onStatePublished(base)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setPackage("com.android.vending")
                putExtra("overlay", false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                data = android.net.Uri.parse("market://myapps")
            }
            context.startActivity(intent)
        }.onFailure {
            adb.shell("am start -n com.android.vending/com.google.android.finsky.tvmainactivity.TvMainActivity", configStore.current.localAdbHost, configStore.current.localAdbPort)
        }
        delay(3_000L)
        LauncherAccessibilityService.instance?.clickNodeByText(listOf("Update all", "Alle aktualisieren", "Updates"))
        // Poll active PackageInstaller sessions up to ~120s
        for (tick in 1..12) {
            delay(10_000L)
            val dump = adb.shell("dumpsys package | grep -c 'ActiveSession'", configStore.current.localAdbHost, configStore.current.localAdbPort).getOrNull()?.trim()?.toIntOrNull() ?: 0
            val pct = (tick * 8).coerceAtMost(95)
            if (dump == 0 && tick >= 2) break
            onStatePublished(base.copy(updatePercentage = pct, releaseSummary = "Active Play Store sessions: $dump"))
        }
        LauncherNotificationListenerService.lastPlayStoreUpdateNotice = ""
        onStatePublished(base.copy(latestVersion = "up to date", inProgress = false, updatePercentage = 100, releaseSummary = "Play Store batch update finished"))
    }

    private suspend fun checkGitHubRelease(
        target: String,
        title: String,
        repo: String,
        installedVersion: String,
        assetHint: String,
    ): UpdateEntityState = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "faserf-tv-launcher")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val tag = obj.optString("tag_name").removePrefix("v").ifBlank { installedVersion }
                val assets = obj.optJSONArray("assets") ?: JSONArray()
                val hasApk = (0 until assets.length()).any { i ->
                    val name = assets.optJSONObject(i)?.optString("name").orEmpty().lowercase()
                    name.endsWith(".apk") && (assetHint == ".apk" || name.contains(assetHint.lowercase()))
                }
                UpdateEntityState(
                    target = target,
                    title = title,
                    installedVersion = installedVersion,
                    latestVersion = if (hasApk) tag else installedVersion,
                    releaseSummary = obj.optString("body").take(200),
                    releaseUrl = obj.optString("html_url"),
                )
            }
        }.getOrElse { err ->
            UpdateEntityState(target, title, installedVersion, installedVersion, error = err.message ?: "check failed")
        }
    }

    private suspend fun fetchLatestApkUrl(repo: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "faserf-tv-launcher")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val assets = JSONObject(resp.body?.string().orEmpty()).optJSONArray("assets") ?: return@use null
                var fallback: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name").lowercase()
                    val url = a.optString("browser_download_url")
                    if (!name.endsWith(".apk")) continue
                    if (name.contains("universal") || name.contains("arm64") || name.contains("release")) return@use url
                    if (fallback == null) fallback = url
                }
                fallback
            }
        }.getOrNull()
    }

    private suspend fun downloadAndInstallApk(state: UpdateEntityState, url: String) = withContext(Dispatchers.IO) {
        val outDir = File(context.cacheDir, "faserf_updates").apply { mkdirs() }
        val apk = File(outDir, "${state.target}.apk")
        onStatePublished(state.copy(inProgress = true, updatePercentage = 0, error = ""))
        val downloaded = runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty APK body")
                val total = body.contentLength()
                var readTotal = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    apk.outputStream().use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readTotal += n
                            if (total > 0) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 99)
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onStatePublished(state.copy(inProgress = true, updatePercentage = pct))
                                }
                            }
                        }
                    }
                }
            }
            true
        }.getOrElse { err ->
            onStatePublished(state.copy(inProgress = false, updatePercentage = null, error = err.message ?: "download failed"))
            false
        }
        if (!downloaded) return@withContext

        val expectedSha = fetchCompanionSha256(url)
        if (!expectedSha.isNullOrBlank()) {
            val actualSha = FleetApkInstaller.computeSha256(apk)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                apk.delete()
                onStatePublished(state.copy(inProgress = false, updatePercentage = null, error = "SHA-256 mismatch"))
                return@withContext
            }
        }

        val installRes = adb.installApk(apk, replace = true, host = configStore.current.localAdbHost, port = configStore.current.localAdbPort)
        apk.delete()
        if (installRes.isSuccess) {
            onStatePublished(state.copy(installedVersion = state.latestVersion, inProgress = false, updatePercentage = 100, error = ""))
        } else {
            onStatePublished(state.copy(inProgress = false, updatePercentage = null, error = installRes.exceptionOrNull()?.message ?: "install failed"))
        }
    }

    private fun fetchCompanionSha256(apkUrl: String): String? = runCatching {
        val req = Request.Builder().url("$apkUrl.sha256").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val token = resp.body?.string().orEmpty().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            token.removePrefix("sha256:").takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
        }
    }.getOrNull()
}
