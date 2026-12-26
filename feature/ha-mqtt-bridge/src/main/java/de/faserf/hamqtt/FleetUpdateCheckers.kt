// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.AssetSelector
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.BuiltInUpdateSpec
import de.faserf.updater.CustomSourceType
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.DetectionState
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.PackageAutoMapper
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateRepository
import de.faserf.updater.UpdateTargetKind
import de.faserf.updater.VersionPrecedence
import kotlinx.coroutines.CancellationException

/**
 * Source-specific update check runners for GitHub, Forgejo, Hybrid Store, Morphe Portal,
 * and custom user-supplied repositories.
 */
internal class FleetUpdateCheckers(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val updateRepo: UpdateRepository,
    private val forgejoSource: ForgejoReleaseSource,
    private val morpheSource: MorphePortalSource,
    private val storeSource: HybridStoreSource,
    private val isTvDevice: Boolean,
) {
    private fun appVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
    }.getOrDefault("0.0.0")

    private fun missingItem(spec: BuiltInUpdateSpec, state: DetectionState = DetectionState.NOT_DETECTED): ManagedUpdateItem {
        val cfg = configStore.current
        return ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            subtitle = spec.subtitle,
            packageName = spec.packageCandidates.firstOrNull().orEmpty(),
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = spec.sourceLabel,
            sourceRef = spec.sourceRef,
            detectionState = state,
            isSplitBundle = spec.isSplitCapable,
            canInstallWhenMissing = spec.canInstallWhenMissing,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun isCommitHashVersion(v: String): Boolean =
        v.trim().matches(Regex("^[0-9a-fA-F]{7,40}$"))

    private fun mapCheck(
        spec: BuiltInUpdateSpec,
        pkg: String,
        installedVer: String,
        installedCode: Long,
        res: AppUpdateCheck,
    ): ManagedUpdateItem {
        val cfg = configStore.current
        val base = ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            subtitle = spec.subtitle,
            packageName = pkg,
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = spec.sourceLabel,
            sourceRef = spec.sourceRef,
            detectionState = DetectionState.DETECTED,
            installedVersion = installedVer,
            installedVersionCode = installedCode,
            latestVersion = installedVer,
            updatedAtMs = System.currentTimeMillis(),
        )
        return when (res) {
            is AppUpdateCheck.Available -> {
                val latestTag = res.target.tagName.removePrefix("v")
                if (isCommitHashVersion(installedVer) && !isCommitHashVersion(latestTag)) {
                    return base.copy(
                        latestVersion = installedVer,
                        hasUpdate = false,
                        subtitle = "Nightly build ($installedVer) · latest stable $latestTag",
                        releaseUrl = res.target.htmlUrl,
                    )
                }
                val chosen = AssetSelector.selectAssetForDevice(
                    res.target,
                    isTv = isTvDevice,
                    supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
                    assetHint = spec.assetHint,
                )
                base.copy(
                    latestVersion = latestTag,
                    hasUpdate = chosen.asset != null,
                    changelogMarkdown = res.target.body,
                    releaseUrl = res.target.htmlUrl,
                    downloadUrl = chosen.asset?.browserDownloadUrl.orEmpty(),
                    sha256 = chosen.sha256.orEmpty(),
                    assetSizeBytes = chosen.asset?.size ?: 0L,
                )
            }
            is AppUpdateCheck.UpToDate -> base
            is AppUpdateCheck.Failed -> base.copy(error = res.reason)
        }
    }

    private fun failedCheck(err: Throwable): AppUpdateCheck.Failed {
        val now = System.currentTimeMillis()
        return AppUpdateCheck.Failed(
            reason = err.message ?: err::class.java.simpleName,
            retryable = true,
            nextAllowedAtMs = now + 60_000L,
            checkedAtMs = now,
        )
    }

    suspend fun checkLauncherSelf(channel: UpdateChannel): ManagedUpdateItem {
        val cfg = configStore.current
        val spec = BuiltInUpdateCatalog.byId(BuiltInUpdateCatalog.ID_LAUNCHER)!!.copy(sourceRef = cfg.launcherRepo)
        val inst = appVersion()
        val res = runCatching {
            updateRepo.check(cfg.launcherRepo, inst, channel, force = true, abi = Build.SUPPORTED_ABIS?.firstOrNull())
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Self update check failed: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, context.packageName, inst, 0L, res)
    }

    suspend fun checkGitHubSpec(spec: BuiltInUpdateSpec, byPkg: Map<String, InstalledAppSummary>, channel: UpdateChannel): ManagedUpdateItem {
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] } ?: return missingItem(spec)
        val res = runCatching {
            updateRepo.check(spec.sourceRef, installed.versionName, channel, force = true, abi = null)
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "GitHub update check failed for ${spec.id}: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, installed.packageName, installed.versionName, installed.versionCode, res)
    }

    suspend fun checkForgejoSpec(spec: BuiltInUpdateSpec, byPkg: Map<String, InstalledAppSummary>, channel: UpdateChannel): ManagedUpdateItem {
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] } ?: return missingItem(spec)
        val res = runCatching {
            forgejoSource.checkLatest(spec.sourceRef, installed.versionName, channel, isTvDevice, Build.SUPPORTED_ABIS?.toList().orEmpty())
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Forgejo update check failed for ${spec.id}: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, installed.packageName, installed.versionName, installed.versionCode, res)
    }

    suspend fun checkStoreSpec(spec: BuiltInUpdateSpec, byPkg: Map<String, InstalledAppSummary>): ManagedUpdateItem {
        val cfg = configStore.current
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] } ?: return missingItem(spec)
        val res = runCatching {
            storeSource.lookup(
                packageName = installed.packageName,
                slugOrUrl = spec.sourceRef,
                sourceHint = CustomSourceType.APKMIRROR,
                arch = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a",
                hubResolverUrl = cfg.hermesHubUrl,
                hubAuthToken = cfg.hermesToken,
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Store update check failed for ${spec.id}: ${err.message}", err)
            return ManagedUpdateItem(
                id = spec.id,
                deviceId = cfg.deviceId,
                deviceName = cfg.deviceName,
                title = spec.title,
                subtitle = spec.subtitle,
                packageName = installed.packageName,
                kind = spec.kind,
                categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
                sourceLabel = spec.sourceLabel,
                sourceRef = spec.sourceRef,
                detectionState = DetectionState.DETECTED,
                installedVersion = installed.versionName,
                installedVersionCode = installed.versionCode,
                latestVersion = installed.versionName,
                error = err.message ?: err::class.java.simpleName,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        val newer = res.latestVersion.isNotBlank() && VersionPrecedence.isNewer(res.latestVersion, installed.versionName)
        return ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            packageName = installed.packageName,
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = res.source.label,
            sourceRef = spec.sourceRef,
            detectionState = DetectionState.DETECTED,
            installedVersion = installed.versionName,
            installedVersionCode = installed.versionCode,
            latestVersion = res.latestVersion.ifBlank { installed.versionName },
            hasUpdate = newer,
            downloadUrl = res.downloadUrl,
            sha256 = res.sha256,
            isSplitBundle = res.isSplitBundle || spec.isSplitCapable,
            challengeRequired = res.challengeRequired,
            manualFallbackUrl = res.manualFallbackUrl,
            error = if (newer && res.downloadUrl.isBlank()) "Manual store download required" else "",
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun checkMorphe(byPkg: Map<String, InstalledAppSummary>): Pair<List<ManagedUpdateItem>, MorpheBuildRunStatus?> {
        val cfg = configStore.current
        if (!cfg.morpheConfigured) {
            val items = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS.map { (slug, pair) ->
                val inst = byPkg[pair.second]
                ManagedUpdateItem(
                    id = "morphe_$slug",
                    deviceId = cfg.deviceId,
                    deviceName = cfg.deviceName,
                    title = pair.first,
                    subtitle = "Configure Morphe Portal URL in Settings",
                    packageName = pair.second,
                    kind = UpdateTargetKind.MORPHE_APP,
                    categoryId = UpdateCategoryIds.MORPHE,
                    sourceLabel = "Morphe Portal",
                    detectionState = if (inst != null) DetectionState.UNCONFIGURED else DetectionState.NOT_DETECTED,
                    installedVersion = inst?.versionName.orEmpty(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            return items to null
        }
        val res = morpheSource.fetchCatalog(cfg.morphePortalUrl, cfg.morphePortalToken).getOrNull() ?: return emptyList<ManagedUpdateItem>() to null
        val items = res.apps.map { app ->
            val inst = byPkg[app.packageName]
            val newer = inst != null && app.versionName.isNotBlank() &&
                (if (app.versionCode > 0 && inst.versionCode > 0) app.versionCode > inst.versionCode
                else VersionPrecedence.isNewer(app.versionName, inst.versionName))
            ManagedUpdateItem(
                id = "morphe_${app.appName}",
                deviceId = cfg.deviceId,
                deviceName = cfg.deviceName,
                title = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[app.appName.lowercase()]?.first ?: app.appName,
                packageName = app.packageName,
                kind = UpdateTargetKind.MORPHE_APP,
                categoryId = UpdateCategoryIds.MORPHE,
                sourceLabel = "Morphe",
                sourceRef = app.source,
                detectionState = if (inst != null) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
                installedVersion = inst?.versionName.orEmpty(),
                installedVersionCode = inst?.versionCode ?: 0L,
                latestVersion = app.versionName,
                latestVersionCode = app.versionCode,
                hasUpdate = newer,
                downloadUrl = app.downloadUrl,
                sha256 = app.sha256,
                assetSizeBytes = app.sizeBytes,
                changelogMarkdown = app.changelog,
                canInstallWhenMissing = app.downloadUrl.isNotBlank(),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        return items to res.latestRuns.firstOrNull()
    }

    suspend fun checkCustom(src: CustomUpdateSource, installed: List<InstalledAppSummary>, channel: UpdateChannel): ManagedUpdateItem {
        val matched = PackageAutoMapper.autoMatch(src.repoOrUrl, installed, src.packageName)
        val kind = when (src.sourceType) {
            CustomSourceType.FORGEJO -> UpdateTargetKind.FORGEJO_APP
            CustomSourceType.GITHUB -> UpdateTargetKind.GITHUB_APP
            else -> UpdateTargetKind.STORE_APP
        }
        val spec = BuiltInUpdateSpec(
            id = "custom_${src.id}",
            title = src.name,
            subtitle = src.repoOrUrl,
            kind = kind,
            categoryId = UpdateCategoryIds.CUSTOM,
            sourceLabel = src.sourceType.label,
            sourceRef = src.repoOrUrl,
            packageCandidates = listOfNotNull(matched?.packageName ?: src.packageName.takeIf { it.isNotBlank() }),
            isSplitCapable = kind == UpdateTargetKind.STORE_APP,
            canInstallWhenMissing = true,
        )
        if (matched == null) return missingItem(spec)
        val map = mapOf(matched.packageName to matched)
        return when (src.sourceType) {
            CustomSourceType.GITHUB -> checkGitHubSpec(spec, map, channel)
            CustomSourceType.FORGEJO -> checkForgejoSpec(spec, map, channel)
            else -> checkStoreSpec(spec, map)
        }
    }
}
