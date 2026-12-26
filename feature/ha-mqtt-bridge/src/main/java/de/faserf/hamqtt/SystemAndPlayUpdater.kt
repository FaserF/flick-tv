// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.DetectionState
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateTargetKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Handles OS OTA, Google Play System Updates (Mainline), Play Store client update,
 * aggregated Play Store app updates, and server-side Launcher & Media Hub plugins.
 */
class SystemAndPlayUpdater(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val http: OkHttpClient,
    private val onProgress: (ManagedUpdateItem) -> Unit,
) {
    private fun devId(): String = configStore.current.deviceId
    private fun devName(): String = configStore.current.deviceName

    suspend fun checkSystemOs(): ManagedUpdateItem = withContext(Dispatchers.IO) {
        val patch = Build.VERSION.SECURITY_PATCH
        val installed = "Android ${Build.VERSION.RELEASE} ($patch)"
        val pendingSummary = if (configStore.current.localAdbEnabled) {
            adb.shell(
                "dumpsys package com.google.android.gms | grep -i -E 'update_available|ota' | head -n 3",
                configStore.current.localAdbHost,
                configStore.current.localAdbPort,
            ).getOrNull().orEmpty().trim()
        } else {
            ""
        }
        val hasPending = pendingSummary.contains("update_available=true", ignoreCase = true)
        ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_SYSTEM_OS,
            deviceId = devId(),
            deviceName = devName(),
            title = "System OS",
            subtitle = "Security patch $patch",
            kind = UpdateTargetKind.SYSTEM_OS,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Android OTA",
            detectionState = DetectionState.DETECTED,
            installedVersion = installed,
            latestVersion = if (hasPending) "OTA pending" else installed,
            hasUpdate = hasPending,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun triggerSystemOsUpdate(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        monitorSystemTrigger(
            current = current,
            openScreen = {
                runCatching {
                    context.startActivity(Intent("android.settings.SYSTEM_UPDATE_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure {
                    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            },
            clickCandidates = listOf("Check for update", "Nach Updates suchen", "Download", "Herunterladen", "Install", "Installieren"),
            checkCompleted = {
                val latest = checkSystemOs()
                if (latest.installedVersion != current.installedVersion || (current.hasUpdate && !latest.hasUpdate)) {
                    latest.copy(subtitle = "System OS update completed")
                } else {
                    null
                }
            },
        )
    }

    fun checkPlaySystem(): ManagedUpdateItem {
        val info = runCatching {
            context.packageManager.getPackageInfo(BuiltInUpdateCatalog.PKG_PLAY_SYSTEM, 0)
        }.getOrNull()
        val installed = info?.versionName?.takeIf { it.isNotBlank() } ?: Build.VERSION.SECURITY_PATCH
        val code = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 0L
        return ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_PLAY_SYSTEM,
            deviceId = devId(),
            deviceName = devName(),
            title = "Google Play System Updates",
            subtitle = "Project Mainline modules",
            packageName = BuiltInUpdateCatalog.PKG_PLAY_SYSTEM,
            kind = UpdateTargetKind.PLAY_SYSTEM,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Mainline",
            detectionState = if (info != null) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
            installedVersion = installed,
            installedVersionCode = code,
            latestVersion = installed,
            hasUpdate = false,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun triggerPlaySystemUpdate(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        monitorSystemTrigger(
            current = current,
            openScreen = {
                val intents = listOf(
                    Intent("android.settings.MODULE_UPDATE_SETTINGS"),
                    Intent("com.google.android.gms.settings.MODULE_UPDATE_SETTINGS"),
                    Intent(Settings.ACTION_SECURITY_SETTINGS),
                )
                intents.firstOrNull { intent ->
                    runCatching {
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    }.getOrDefault(false)
                }
            },
            clickCandidates = listOf(
                "Google Play system update",
                "Google Play-Systemupdate",
                "Check for update",
                "Nach Updates suchen",
                "Download & install",
                "Herunterladen und installieren",
            ),
            checkCompleted = {
                val latest = checkPlaySystem()
                if (latest.installedVersion != current.installedVersion || latest.installedVersionCode > current.installedVersionCode) {
                    latest.copy(subtitle = "Google Play System update completed")
                } else {
                    null
                }
            },
        )
    }

    fun checkPlayStoreApp(): ManagedUpdateItem {
        val info = runCatching {
            context.packageManager.getPackageInfo(BuiltInUpdateCatalog.PKG_PLAY_STORE, 0)
        }.getOrNull()
        val ver = info?.versionName.orEmpty().substringBefore(' ').ifBlank { info?.versionName.orEmpty() }
        val code = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 0L
        return ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_PLAY_STORE_APP,
            deviceId = devId(),
            deviceName = devName(),
            title = "Google Play Store",
            subtitle = "Play Store client app",
            packageName = BuiltInUpdateCatalog.PKG_PLAY_STORE,
            kind = UpdateTargetKind.PLAY_STORE_APP,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Play Store",
            detectionState = if (info != null) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
            installedVersion = ver,
            installedVersionCode = code,
            latestVersion = ver,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun triggerPlayStoreSelfUpdate(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        monitorSystemTrigger(
            current = current,
            openScreen = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://settings"))
                            .setPackage(BuiltInUpdateCatalog.PKG_PLAY_STORE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            clickCandidates = listOf("About", "Über", "Update Play Store", "Play Store aktualisieren"),
            checkCompleted = {
                val latest = checkPlayStoreApp()
                if (latest.installedVersion != current.installedVersion || latest.installedVersionCode > current.installedVersionCode) {
                    latest.copy(subtitle = "Google Play Store updated to ${latest.installedVersion}")
                } else {
                    null
                }
            },
        )
    }

    suspend fun checkPlayStoreApps(): ManagedUpdateItem = withContext(Dispatchers.IO) {
        val installed = runCatching {
            context.packageManager.getPackageInfo(BuiltInUpdateCatalog.PKG_PLAY_STORE, 0)
        }.isSuccess
        val notice = LauncherNotificationListenerService.lastPlayStoreUpdateNotice
        val count = if (installed && configStore.current.localAdbEnabled) {
            adb.shell(
                "pm list packages -i | grep -c 'installer=com.android.vending'",
                configStore.current.localAdbHost,
                configStore.current.localAdbPort,
            ).getOrNull()?.trim().orEmpty()
        } else {
            ""
        }
        val label = if (count.isNotBlank()) "$count Play apps" else "Play Store"
        ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_PLAY_STORE_APPS,
            deviceId = devId(),
            deviceName = devName(),
            title = "Play Store App Updates",
            subtitle = notice.ifBlank { "All apps managed via Google Play" },
            packageName = BuiltInUpdateCatalog.PKG_PLAY_STORE,
            kind = UpdateTargetKind.PLAY_STORE_APPS,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Play Store",
            detectionState = if (installed) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
            installedVersion = label,
            latestVersion = if (notice.isNotBlank()) "Updates pending" else label,
            hasUpdate = notice.isNotBlank(),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun triggerPlayStoreUpdateAll(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        val initialNotice = LauncherNotificationListenerService.lastPlayStoreUpdateNotice
        monitorSystemTrigger(
            current = current,
            openScreen = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://myapps"))
                            .setPackage(BuiltInUpdateCatalog.PKG_PLAY_STORE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            clickCandidates = listOf("Update all", "Alle aktualisieren", "Updates"),
            checkCompleted = {
                val notice = LauncherNotificationListenerService.lastPlayStoreUpdateNotice
                val cleared = initialNotice.isNotBlank() && notice.isBlank()
                val doneNotice = notice.contains("updated", ignoreCase = true) || notice.contains("aktualisiert", ignoreCase = true)
                if (cleared || doneNotice) {
                    LauncherNotificationListenerService.lastPlayStoreUpdateNotice = ""
                    checkPlayStoreApps().copy(hasUpdate = false, subtitle = "Play Store app updates completed")
                } else {
                    null
                }
            },
        )
    }

    fun checkAuroraStore(): ManagedUpdateItem {
        val info = runCatching {
            context.packageManager.getPackageInfo(BuiltInUpdateCatalog.PKG_AURORA_STORE, 0)
        }.getOrNull()
        val ver = info?.versionName.orEmpty().ifBlank { "not installed" }
        val code = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 0L
        return ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_AURORA_STORE,
            providerId = "update-source-android-system",
            deviceId = devId(),
            deviceName = devName(),
            title = "Aurora Store",
            subtitle = if (info != null) "Anonymous Play Store updates" else "Not installed on this device",
            packageName = BuiltInUpdateCatalog.PKG_AURORA_STORE,
            kind = UpdateTargetKind.AURORA_STORE,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Aurora Store",
            detectionState = if (info != null) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
            installedVersion = if (info != null) ver else "",
            installedVersionCode = code,
            latestVersion = if (info != null) ver else "",
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun triggerAuroraStoreUpdates(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        monitorSystemTrigger(
            current = current,
            openScreen = {
                val launch = context.packageManager.getLaunchIntentForPackage(BuiltInUpdateCatalog.PKG_AURORA_STORE)
                if (launch != null) {
                    runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            },
            clickCandidates = listOf("Updates", "Update all", "Alle aktualisieren"),
            checkCompleted = { null },
        )
    }

    private suspend fun monitorSystemTrigger(
        current: ManagedUpdateItem,
        openScreen: () -> Unit,
        clickCandidates: List<String>,
        checkCompleted: suspend () -> ManagedUpdateItem?,
    ) {
        onProgress(current.copy(phase = InstallPhase.INSTALLING, progressPct = 10, subtitle = "Opening update screen...", error = ""))
        openScreen()
        delay(2_200L)
        val a11y = LauncherAccessibilityService.instance
        val clicked = a11y?.clickNodeByText(clickCandidates) == true
        val progressMsg = when {
            a11y == null -> "Accessibility disabled — manual confirmation required"
            clicked -> "Triggered update action; monitoring completion..."
            else -> "Opened update screen; monitoring completion..."
        }
        onProgress(current.copy(phase = InstallPhase.INSTALLING, progressPct = 35, subtitle = progressMsg, error = ""))

        for (step in 1..MONITOR_POLL_STEPS) {
            delay(MONITOR_POLL_INTERVAL_MS)
            val completed = runCatching { checkCompleted() }.getOrNull()
            if (completed != null) {
                onProgress(completed.copy(phase = InstallPhase.DONE, progressPct = 100, hasUpdate = false, error = ""))
                return
            }
            val pct = (35 + step * 5).coerceAtMost(90)
            onProgress(current.copy(phase = InstallPhase.INSTALLING, progressPct = pct, subtitle = progressMsg, error = ""))
        }

        val finalNote = if (a11y == null) {
            "awaiting_confirmation: Accessibility disabled — manual confirmation required"
        } else {
            "awaiting_confirmation: Triggered on device; awaiting system/user completion"
        }
        onProgress(current.copy(phase = InstallPhase.IDLE, progressPct = null, subtitle = finalNote))
    }

    companion object {
        private const val MONITOR_POLL_STEPS = 12
        private const val MONITOR_POLL_INTERVAL_MS = 5_000L
    }

    suspend fun checkLauncherPlugins(): ManagedUpdateItem = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (!cfg.mediaHubConfigured) {
            return@withContext ManagedUpdateItem(
                id = BuiltInUpdateCatalog.ID_LAUNCHER_PLUGINS,
                deviceId = devId(),
                deviceName = devName(),
                title = "Launcher & Audio Plugins",
                subtitle = "Configure Media Hub URL in Settings",
                kind = UpdateTargetKind.LAUNCHER_PLUGINS,
                categoryId = UpdateCategoryIds.PLUGINS,
                sourceLabel = "Media Hub API",
                detectionState = DetectionState.UNCONFIGURED,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        runCatching {
            val req = buildMediaHubRequest("${cfg.mediaHubUrl.trimEnd('/')}/api/v1/extensions", cfg.mediaHubToken)
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    error("HTTP ${resp.code}: Check Media Hub API token in Settings")
                }
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val arr = runCatching { JSONObject(body).optJSONArray("extensions") }.getOrNull()
                val total = arr?.length() ?: 0
                val updates = (0 until total).count { i ->
                    val ext = arr?.optJSONObject(i) ?: return@count false
                    ext.optBoolean("update_available", false) || ext.optJSONObject("pending_update") != null
                }
                ManagedUpdateItem(
                    id = BuiltInUpdateCatalog.ID_LAUNCHER_PLUGINS,
                    deviceId = devId(),
                    deviceName = devName(),
                    title = "Launcher & Audio Plugins",
                    subtitle = "$total extension(s) on Media Hub",
                    kind = UpdateTargetKind.LAUNCHER_PLUGINS,
                    categoryId = UpdateCategoryIds.PLUGINS,
                    sourceLabel = "Media Hub API",
                    detectionState = DetectionState.DETECTED,
                    installedVersion = "$total installed",
                    latestVersion = if (updates > 0) "$updates update(s)" else "$total installed",
                    hasUpdate = updates > 0,
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
        }.getOrElse { err ->
            ManagedUpdateItem(
                id = BuiltInUpdateCatalog.ID_LAUNCHER_PLUGINS,
                deviceId = devId(),
                deviceName = devName(),
                title = "Launcher & Audio Plugins",
                subtitle = "Media Hub extension check failed",
                kind = UpdateTargetKind.LAUNCHER_PLUGINS,
                categoryId = UpdateCategoryIds.PLUGINS,
                sourceLabel = "Media Hub API",
                detectionState = DetectionState.DETECTED,
                error = err.message.orEmpty(),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    suspend fun triggerLauncherPluginsUpdate(current: ManagedUpdateItem) = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (!cfg.mediaHubConfigured) return@withContext
        onProgress(current.copy(phase = InstallPhase.INSTALLING, progressPct = 40))
        runCatching {
            val req = buildMediaHubRequest("${cfg.mediaHubUrl.trimEnd('/')}/api/v1/extensions/update-all", cfg.mediaHubToken)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    error("HTTP ${resp.code}: Check Media Hub API token in Settings")
                }
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
            }
            onProgress(current.copy(phase = InstallPhase.DONE, progressPct = 100, hasUpdate = false, error = ""))
        }.onFailure { err ->
            onProgress(current.copy(phase = InstallPhase.FAILED, progressPct = null, error = err.message.orEmpty()))
        }
    }

    private fun buildMediaHubRequest(url: String, rawToken: String): Request.Builder {
        val token = rawToken.trim()
        return Request.Builder()
            .url(url)
            .apply {
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                    header("X-Auth-Token", token)
                }
            }
    }
}
