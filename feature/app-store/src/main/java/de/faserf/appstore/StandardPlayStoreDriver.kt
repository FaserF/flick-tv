// SPDX-License-Identifier: MIT
package de.faserf.appstore

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LauncherNotificationListenerService

/**
 * Safe default Android store driver combining:
 * - Curated catalog + `market://` Google Play intents with HTTPS fallback
 * - `PackageManager` installed app audit (`getInstallSourceInfo` API 30+ / legacy fallback)
 * - Play update notification capture from [LauncherNotificationListenerService]
 * - F-Droid and GitHub Releases open repository lookups
 */
class StandardPlayStoreDriver(
    private val context: Context?,
    private val configProvider: () -> AppStoreConfig,
    private val platform: StorePlatform = StorePlatform.ANDROID_TV,
    private val fdroidClient: FDroidApiClient = FDroidApiClient(),
    private val githubClient: GitHubReleasesClient = GitHubReleasesClient(),
    private val installerBridge: StorePackageInstallerBridge? = null,
) : AppStoreBackendDriver {
    override val backend: StoreBackend = StoreBackend.PLAY_MARKET
    override val isAvailable: Boolean
        get() = configProvider().enablePlayIntents || configProvider().enableFdroid || configProvider().enableGithubReleases

    fun auditInstalledPackages(): List<InstalledPackageInfo> {
        val ctx = context ?: return emptyList()
        val pm = ctx.packageManager ?: return emptyList()
        return runCatching {
            val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
            apps.mapNotNull { info ->
                val pkgInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(info.packageName, 0)
                    }
                }.onFailure { err ->
                    FaserfLogger.d(TAG, "getPackageInfo failed for ${info.packageName}: ${err.message}")
                }.getOrNull() ?: return@mapNotNull null

                val installer = resolveInstallerPackage(pm, info.packageName)
                val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
                InstalledPackageInfo(
                    packageName = info.packageName,
                    label = pm.getApplicationLabel(info).toString(),
                    versionName = pkgInfo.versionName.orEmpty(),
                    versionCode = versionCode,
                    installerPackage = installer,
                    isSystemApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                )
            }.sortedBy { it.label.lowercase() }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Installed package audit failed: ${err.message}", err)
        }.getOrDefault(emptyList())
    }

    override suspend fun search(query: String, limit: Int): List<StoreAppListing> {
        val cfg = configProvider()
        val installedByPkg = auditInstalledPackages().associateBy { it.packageName }
        val results = LinkedHashMap<String, StoreAppListing>()
        CuratedStoreCatalog.search(query, platform, limit).forEach { item ->
            results[item.id] = mergeInstalled(item, installedByPkg[item.id])
        }
        if (cfg.enableFdroid) {
            fdroidClient.search(query, limit)
                .onSuccess { list ->
                    list.forEach { item ->
                        results.putIfAbsent(item.id, mergeInstalled(item, installedByPkg[item.id]))
                    }
                }
                .onFailure { err ->
                    FaserfLogger.w(TAG, "F-Droid search failed for '$query': ${err.message}", err)
                }
        }
        return results.values.take(limit.coerceAtLeast(1))
    }

    override suspend fun featured(category: StoreCategory?, limit: Int): List<StoreAppListing> {
        val installedByPkg = auditInstalledPackages().associateBy { it.packageName }
        return CuratedStoreCatalog.forPlatform(platform, category, featuredOnly = false)
            .sortedByDescending { it.featured }
            .take(limit.coerceAtLeast(1))
            .map { mergeInstalled(it, installedByPkg[it.id]) }
    }

    override suspend fun details(appId: String): StoreAppListing? {
        val cfg = configProvider()
        val installed = auditInstalledPackages().firstOrNull { it.packageName == appId }
        val curated = CuratedStoreCatalog.findById(appId)
        val enriched = when {
            curated?.githubRepo != null && cfg.enableGithubReleases -> {
                githubClient.latestRelease(curated.githubRepo!!, platform, curated.id)
                    .onFailure { err ->
                        FaserfLogger.d(TAG, "GitHub details fallback for ${curated.id}: ${err.message}")
                    }
                    .getOrNull()
                    ?.let { gh ->
                        curated.copy(
                            versionName = gh.versionName.ifBlank { curated.versionName },
                            downloadUrl = gh.downloadUrl ?: curated.downloadUrl,
                            sizeBytes = if (gh.sizeBytes > 0L) gh.sizeBytes else curated.sizeBytes,
                            webUrl = gh.webUrl ?: curated.webUrl,
                        )
                    } ?: curated
            }
            curated?.backend == StoreBackend.FDROID && cfg.enableFdroid -> {
                fdroidClient.packageDetails(curated.id)
                    .onFailure { err ->
                        FaserfLogger.d(TAG, "F-Droid details fallback for ${curated.id}: ${err.message}")
                    }
                    .getOrNull()
                    ?.let { fd ->
                        curated.copy(
                            versionName = fd.versionName.ifBlank { curated.versionName },
                            versionCode = if (fd.versionCode > 0L) fd.versionCode else curated.versionCode,
                            downloadUrl = fd.downloadUrl ?: curated.downloadUrl,
                            sha256 = fd.sha256 ?: curated.sha256,
                        )
                    } ?: curated
            }
            curated != null -> curated
            cfg.enableFdroid && PlayMarketUriBuilder.isValidPackageId(appId) -> {
                fdroidClient.packageDetails(appId)
                    .onFailure { err ->
                        FaserfLogger.d(TAG, "F-Droid lookup failed for $appId: ${err.message}")
                    }
                    .getOrNull()
            }
            else -> null
        }
        return enriched?.let { mergeInstalled(it, installed) }
    }

    override suspend fun checkUpdates(installed: List<InstalledPackageInfo>): List<StoreUpdateNotice> {
        val cfg = configProvider()
        val notices = mutableListOf<StoreUpdateNotice>()
        val playNotice = runCatching { LauncherNotificationListenerService.lastPlayStoreUpdateNotice }
            .getOrDefault("")
            .trim()
        if (playNotice.isNotEmpty()) {
            notices.add(
                StoreUpdateNotice(
                    appId = "com.android.vending",
                    title = "Google Play Updates",
                    backend = StoreBackend.PLAY_MARKET,
                    currentVersion = "",
                    availableVersion = "Available",
                    detail = playNotice,
                ),
            )
        }
        val byPkg = installed.associateBy { it.packageName }
        for (item in CuratedStoreCatalog.forPlatform(platform)) {
            val local = byPkg[item.id] ?: continue
            when {
                item.githubRepo != null && cfg.enableGithubReleases -> {
                    githubClient.latestRelease(item.githubRepo!!, platform, item.id)
                        .onSuccess { release ->
                            if (release != null && release.versionName.isNotBlank() &&
                                release.versionName != local.versionName.removePrefix("v")
                            ) {
                                notices.add(
                                    StoreUpdateNotice(
                                        appId = item.id,
                                        title = item.title,
                                        backend = StoreBackend.GITHUB_RELEASES,
                                        currentVersion = local.versionName,
                                        availableVersion = release.versionName,
                                        detail = "GitHub Release (${item.githubRepo})",
                                        downloadUrl = release.downloadUrl,
                                    ),
                                )
                            }
                        }
                        .onFailure { err ->
                            FaserfLogger.d(TAG, "GitHub update check failed for ${item.id}: ${err.message}")
                        }
                }
                item.backend == StoreBackend.FDROID && cfg.enableFdroid -> {
                    fdroidClient.packageDetails(item.id)
                        .onSuccess { remote ->
                            if (remote != null && remote.versionCode > local.versionCode) {
                                notices.add(
                                    StoreUpdateNotice(
                                        appId = item.id,
                                        title = item.title,
                                        backend = StoreBackend.FDROID,
                                        currentVersion = local.versionName,
                                        availableVersion = remote.versionName.ifBlank { remote.versionCode.toString() },
                                        detail = "F-Droid repository update",
                                        downloadUrl = remote.downloadUrl,
                                    ),
                                )
                            }
                        }
                        .onFailure { err ->
                            FaserfLogger.d(TAG, "F-Droid update check failed for ${item.id}: ${err.message}")
                        }
                }
            }
        }
        return notices
    }

    override suspend fun requestInstall(request: InstallRequest): InstallStatus {
        val cfg = configProvider()
        if (!request.downloadUrl.isNullOrBlank() &&
            (request.backend == StoreBackend.FDROID || request.backend == StoreBackend.GITHUB_RELEASES)
        ) {
            val bridge = installerBridge
            if (bridge != null) {
                return bridge.downloadAndInstall(
                    request = request.copy(preferSilent = cfg.preferSilentInstaller && request.preferSilent),
                    downloadUrl = request.downloadUrl!!,
                )
            }
        }
        if (!cfg.enablePlayIntents) {
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.PLAY_MARKET,
                state = InstallState.UNSUPPORTED,
                message = "Play Store intents are disabled in plugin settings.",
            )
        }
        return openPlayMarket(request.appId)
    }

    fun openPlayMarket(packageName: String): InstallStatus {
        val ctx = context ?: return InstallStatus(
            appId = packageName,
            backend = StoreBackend.PLAY_MARKET,
            state = InstallState.FAILED,
            message = "Android context unavailable",
        )
        val candidates = runCatching { PlayMarketUriBuilder.detailsCandidates(packageName) }
            .getOrElse { err ->
                return InstallStatus(packageName, StoreBackend.PLAY_MARKET, InstallState.FAILED, err.message.orEmpty())
            }
        for (uri in candidates) {
            val ok = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
                true
            }.onFailure { err ->
                FaserfLogger.d(TAG, "URI launch failed for $uri: ${err.message}")
            }.getOrDefault(false)
            if (ok) {
                return InstallStatus(
                    appId = packageName,
                    backend = StoreBackend.PLAY_MARKET,
                    state = InstallState.LAUNCHED_EXTERNAL,
                    message = "Opened $uri",
                    methodUsed = if (uri.startsWith("market://")) "market_intent" else "https_fallback",
                )
            }
        }
        return InstallStatus(
            appId = packageName,
            backend = StoreBackend.PLAY_MARKET,
            state = InstallState.FAILED,
            message = "No handler found for Play Store link.",
        )
    }

    private fun resolveInstallerPackage(pm: PackageManager, packageName: String): String? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(packageName)
            }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Installer source lookup failed for $packageName: ${err.message}")
        }.getOrNull()

    private fun mergeInstalled(item: StoreAppListing, installed: InstalledPackageInfo?): StoreAppListing =
        if (installed == null) item else item.copy(
            installedVersionName = installed.versionName,
            installedVersionCode = installed.versionCode,
        )

    private companion object {
        const val TAG = "StandardPlayStoreDriver"
    }
}
