// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.hamqtt.FleetApkInstaller
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.hamqtt.RemoteSettingsSyncBridge
import de.faserf.updater.DetectionState
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateTargetKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wires [TvCompanionServer] update, HA provisioning, settings, and backup callbacks
 * to [FleetUpdateOrchestrator], [RemoteSettingsSyncBridge], and [EcosystemConfigStore].
 */
internal object CompanionUpdateBridge {
    fun bind(
        context: Context,
        scope: CoroutineScope,
        server: TvCompanionServer,
        configStore: EcosystemConfigStore,
        fleetUpdater: FleetUpdateOrchestrator,
        remoteSettings: RemoteSettingsSyncBridge,
        onConfigPatched: () -> Unit,
    ) {
        val platform = if (context.packageManager.hasSystemFeature("android.software.leanback")) {
            "android-tv"
        } else {
            "android"
        }

        server.onUpdatesSnapshot = {
            val cfg = configStore.current
            JSONArray().apply {
                fleetUpdater.localItemsSnapshot()
                    .filterNot { it.isHomeAssistantOrigin() }
                    .forEach { put(serializeItem(it, cfg)) }
            }
        }

        server.onUpdatesCheck = {
            scope.launch { fleetUpdater.checkAll() }
        }

        server.onUpdateInstall = { id, _ ->
            val cleanId = id.trim()
            val locals = fleetUpdater.localItemsSnapshot()
            if (cleanId.equals("all", ignoreCase = true)) {
                val pending = locals.filter { it.detectionState == DetectionState.DETECTED && it.hasUpdate }
                scope.launch { pending.forEach { fleetUpdater.runUpdate(it) } }
                JSONObject().put("ok", true).put("id", "all").put("queued", pending.size)
            } else {
                val target = locals.firstOrNull { it.id == cleanId }
                if (target == null) {
                    JSONObject().put("ok", false).put("error", "Unknown update target '$cleanId'")
                } else {
                    scope.launch { fleetUpdater.runUpdate(target) }
                    JSONObject().put("ok", true).put("id", target.id).put("status", "started")
                }
            }
        }

        server.onHaProvision = { body ->
            runCatching {
                configStore.applyJsonPatch(body)
                onConfigPatched()
                FaserfLogger.i("Companion", "HA provisioning applied")
            }.onFailure { err ->
                FaserfLogger.w("Companion", "HA provisioning failed: ${err.message}")
            }
        }

        server.onHaDeprovision = {
            FaserfLogger.i("Companion", "Native HA deprovisioned")
            onConfigPatched()
        }

        server.onSettingsSnapshot = {
            RemoteSettingsSyncBridge.buildRedactedSnapshot(configStore.current, platform)
        }

        server.onSettingsPatch = { patch ->
            val safe = RemoteSettingsSyncBridge.filterSafePatch(patch)
            if (safe.length() > 0) {
                configStore.applyJsonPatch(safe)
                remoteSettings.publishLocalSnapshot(platform)
            }
            JSONObject().put("ok", true).put("applied", safe.length())
        }

        server.onBackupExport = {
            val cfg = configStore.current
            val settings = RemoteSettingsSyncBridge.buildRedactedSnapshot(cfg, platform)
            val backup = JSONObject()
                .put("version", 1)
                .put("exported_at_ms", System.currentTimeMillis())
                .put("device_id", cfg.deviceId)
                .put("device_name", cfg.deviceName)
                .put("platform", platform)
                .put("settings", settings)
            JSONObject().put("ok", true).put("backup", backup)
        }

        server.onBackupRestore = { body ->
            val rawSettings = body.optJSONObject("backup")?.optJSONObject("settings")
                ?: body.optJSONObject("settings")
                ?: body
            val safe = RemoteSettingsSyncBridge.filterSafePatch(rawSettings)
            if (safe.length() > 0) {
                configStore.applyJsonPatch(safe)
                remoteSettings.publishLocalSnapshot(platform)
            }
            JSONObject().put("ok", true).put("restored_keys", safe.length())
        }

        fleetUpdater.onLocalItemChanged = { item ->
            server.broadcastEvent("update_progress", serializeItem(item, configStore.current))
        }
    }

    fun serializeItem(item: ManagedUpdateItem, cfg: FaserfRuntimeConfig): JSONObject {
        val inProgress = item.phase == InstallPhase.DOWNLOADING || item.phase == InstallPhase.INSTALLING
        val method = when (item.kind) {
            UpdateTargetKind.SYSTEM_OS,
            UpdateTargetKind.PLAY_SYSTEM,
            UpdateTargetKind.PLAY_STORE_APP,
            UpdateTargetKind.PLAY_STORE_APPS,
            UpdateTargetKind.AURORA_STORE,
            -> "intent_accessibility"
            UpdateTargetKind.LAUNCHER_PLUGINS -> "api"
            else -> FleetApkInstaller.resolveInstallMethod(cfg)
        }
        return JSONObject()
            .put("id", item.id)
            .put("provider_id", item.providerId)
            .put("category", item.categoryId)
            .put("category_label", item.categoryLabel)
            .put("origin", item.origin)
            .put("name", item.title)
            .put("source", item.sourceLabel.ifBlank { item.kind.name.lowercase() })
            .put("installed_version", item.installedVersion)
            .put("latest_version", item.latestVersion)
            .put("skipped_version", item.skippedVersion)
            .put("update_available", item.hasUpdate)
            .put("in_progress", inProgress)
            .put("progress", item.progressPct ?: JSONObject.NULL)
            .put("phase", item.phase.name.lowercase())
            .put("status_message", item.subtitle)
            .put("install_method", method)
            .put("last_error", item.error)
            .put("last_checked", item.updatedAtMs)
            .put("release_notes", item.changelogMarkdown)
            .put("release_url", item.releaseUrl)
            .put("icon_url", item.iconUrl)
            .put("supports_backup", item.supportsBackup)
            .put("supports_skip", item.supportsSkip)
            .put("supports_release_notes", item.supportsReleaseNotes)
            .put("package_name", item.packageName)
            .put("installed", item.detectionState == DetectionState.DETECTED)
            .put("enabled", true)
    }
}
