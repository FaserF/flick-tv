// SPDX-License-Identifier: MIT
package de.faserf.appstore

import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.PluginRelayRouter
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.SandboxedPluginRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Native [LauncherPlugin] backing the unified SmartHome Launcher App Store.
 * Coordinates [StandardPlayStoreDriver], optional [GPlayApiPowerUserDriver],
 * and MQTT/Companion remote install relay over [PluginRelayRouter] namespace `"appstore"`.
 */
class AppStorePlugin(
    override val manifest: PluginManifest = defaultManifest(),
    private val configStore: PluginConfigStore? = null,
    private val context: Context? = null,
    private val platform: StorePlatform = StorePlatform.ANDROID_TV,
    private val deviceIdProvider: () -> String = { "local-device" },
    private val configOverride: (() -> AppStoreConfig)? = null,
    private val standardDriver: StandardPlayStoreDriver? = null,
    private val gplayDriver: GPlayApiPowerUserDriver? = null,
    private val relayScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LauncherPlugin {
    private val installerBridge: StorePackageInstallerBridge? by lazy {
        context?.let { StorePackageInstallerBridge(it) }
    }

    val standard: StandardPlayStoreDriver = standardDriver ?: StandardPlayStoreDriver(
        context = context,
        configProvider = ::currentConfig,
        platform = platform,
        installerBridge = installerBridge,
    )

    val powerUser: GPlayApiPowerUserDriver = gplayDriver ?: GPlayApiPowerUserDriver(
        configProvider = ::currentConfig,
        secretProvider = { key -> configStore?.getSecret(manifest.slug, key) },
        installerBridge = installerBridge,
    )

    fun currentConfig(): AppStoreConfig {
        configOverride?.let { return it() }
        val opts = configStore?.load(manifest)?.options ?: manifest.options
        return AppStoreConfig(
            enablePlayIntents = opts["enable_play_intents"] as? Boolean ?: true,
            enableFdroid = opts["enable_fdroid"] as? Boolean ?: true,
            enableGithubReleases = opts["enable_github_releases"] as? Boolean ?: true,
            enableGplayApi = opts["enable_gplayapi"] as? Boolean ?: false,
            gplayApiTosAccepted = opts["gplayapi_tos_accepted"] as? Boolean ?: false,
            gplayApiAuthMode = StoreAuthMode.fromWire(opts["gplayapi_auth_mode"] as? String),
            preferSilentInstaller = opts["prefer_silent_installer"] as? Boolean ?: true,
            enableWingetDesktop = opts["enable_winget_desktop"] as? Boolean ?: true,
        )
    }

    fun isEnabled(): Boolean {
        if (configOverride != null) return true
        return configStore?.load(manifest)?.enabled ?: true
    }

    /**
     * Binds MQTT synergy relay topics under namespace `"appstore"` so Desktop/HA can
     * trigger remote installs and update checks on this device.
     */
    fun registerRelayHandler() {
        PluginRelayRouter.registerHandler(RemoteInstallProtocol.RELAY_NAMESPACE) { topic, payload ->
            relayScope.launch {
                val ack = handleRelayMessage(topic, payload)
                if (ack != null) {
                    PluginRelayRouter.publish(
                        namespace = RemoteInstallProtocol.RELAY_NAMESPACE,
                        subtopic = RemoteInstallProtocol.SUBTOPIC_STATUS,
                        payload = RemoteInstallProtocol.encodeAck(ack),
                    )
                }
            }
        }
    }

    fun unregisterRelayHandler() {
        PluginRelayRouter.unregisterHandler(RemoteInstallProtocol.RELAY_NAMESPACE)
    }

    suspend fun handleRelayMessage(topic: String, payload: String): RemoteInstallProtocol.RemoteInstallAck? {
        val cmd = RemoteInstallProtocol.decodeCommand(payload).getOrElse { err ->
            FaserfLogger.w(TAG, "Ignoring malformed appstore relay payload on $topic: ${err.message}", err)
            return null
        }
        val selfId = deviceIdProvider()
        if (cmd.targetDeviceId.isNotBlank() && cmd.targetDeviceId != selfId) {
            return null
        }
        val status = when (cmd.action) {
            RemoteInstallProtocol.ACTION_UPDATE_ALL -> {
                val updates = checkAllUpdates()
                InstallStatus(
                    appId = "all",
                    backend = StoreBackend.REMOTE_FLEET,
                    state = InstallState.COMPLETED,
                    message = "Found ${updates.size} available update(s).",
                    progressPct = 100,
                )
            }
            else -> {
                val req = cmd.toInstallRequest()
                val urlsToCheck = (listOfNotNull(req.downloadUrl) + req.downloadUrls)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val disallowed = urlsToCheck.firstOrNull { url ->
                    !SandboxedPluginRuntime.isDomainAllowed(url, manifest.allowedDomains)
                }
                if (disallowed != null) {
                    FaserfLogger.w(TAG, "Rejected relay APK install from disallowed domain: $disallowed")
                    InstallStatus(
                        appId = req.appId,
                        backend = StoreBackend.REMOTE_FLEET,
                        state = InstallState.FAILED,
                        message = "Relay download domain not in manifest allowedDomains.",
                        progressPct = 0,
                    )
                } else {
                    install(req)
                }
            }
        }
        return RemoteInstallProtocol.RemoteInstallAck(
            commandId = cmd.commandId,
            appId = status.appId,
            state = status.state,
            message = status.message,
            deviceId = selfId,
            progressPct = status.progressPct,
        )
    }

    override suspend fun checkHealth(): PluginHealthReport {
        if (!isEnabled()) {
            return PluginHealthReport(
                slug = manifest.slug,
                status = PluginHealthStatus.DISABLED,
                message = "Native App Store is disabled.",
            )
        }
        val cfg = currentConfig()
        val activeBackends = buildList {
            if (cfg.enablePlayIntents) add("play_intents")
            if (cfg.enableFdroid) add("fdroid")
            if (cfg.enableGithubReleases) add("github_releases")
            if (cfg.isGplayApiPermitted && powerUser.isAvailable) add("gplayapi")
        }
        val status = if (activeBackends.isEmpty()) PluginHealthStatus.DEGRADED else PluginHealthStatus.HEALTHY
        return PluginHealthReport(
            slug = manifest.slug,
            status = status,
            message = "Active backends: ${activeBackends.joinToString(", ").ifEmpty { "none" }}",
            details = mapOf(
                "gplayapi_permitted" to cfg.isGplayApiPermitted.toString(),
                "silent_installer" to cfg.preferSilentInstaller.toString(),
            ),
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        if (!isEnabled()) return emptyList()
        val items = standard.featured(limit = 12).map { app ->
            PluginShelfItem(
                id = app.id,
                title = app.title,
                subtitle = app.summary.ifBlank { app.developer },
                imageUrl = app.bannerUrl ?: app.iconUrl,
                deepLink = "faserf-app://store/app?id=${app.id}",
                badge = if (app.isInstalled) "Installed" else app.backend.displayName,
                metadata = mapOf("backend" to app.backend.wireName),
            )
        }
        return if (items.isEmpty()) emptyList() else listOf(
            PluginShelf(id = "app_store_featured", title = "Featured Apps", items = items),
        )
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        if (!isEnabled() || query.isBlank()) return emptyList()
        return searchCatalog(query, limit = 15).map { app ->
            PluginSearchHit(
                id = app.id,
                pluginSlug = manifest.slug,
                title = app.title,
                subtitle = "${app.backend.displayName} · ${app.developer}".trimEnd(' ', '·'),
                imageUrl = app.iconUrl,
                deepLink = "faserf-app://store/app?id=${app.id}",
                kind = "app",
                score = if (app.featured) 0.9 else 0.7,
            )
        }
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        return when (actionId) {
            ACTION_INSTALL -> {
                val appId = (params["app_id"] as? String)?.trim().orEmpty()
                if (appId.isEmpty()) return PluginActionResult(false, "Missing required param 'app_id'")
                val backend = StoreBackend.fromWire(params["backend"] as? String) ?: StoreBackend.PLAY_MARKET
                val status = install(
                    InstallRequest(
                        appId = appId,
                        backend = backend,
                        title = (params["title"] as? String).orEmpty().ifBlank { appId },
                        downloadUrl = params["download_url"] as? String,
                        versionCode = (params["version_code"] as? Number)?.toLong() ?: 0L,
                        preferSilent = params["prefer_silent"] as? Boolean ?: currentConfig().preferSilentInstaller,
                    ),
                )
                PluginActionResult(
                    success = status.state in setOf(InstallState.COMPLETED, InstallState.LAUNCHED_EXTERNAL),
                    message = status.message,
                    data = mapOf("state" to status.state.wireName, "method" to status.methodUsed),
                )
            }
            ACTION_CHECK_UPDATES -> {
                val updates = checkAllUpdates()
                PluginActionResult(
                    success = true,
                    message = "${updates.size} update(s) available",
                    data = mapOf("count" to updates.size),
                )
            }
            else -> super.executeAction(actionId, params)
        }
    }

    suspend fun searchCatalog(query: String, limit: Int = 20): List<StoreAppListing> {
        val merged = LinkedHashMap<String, StoreAppListing>()
        standard.search(query, limit).forEach { merged[it.id] = it }
        if (currentConfig().isGplayApiPermitted && powerUser.isAvailable) {
            powerUser.search(query, limit).forEach { merged.putIfAbsent(it.id, it) }
        }
        return merged.values.take(limit.coerceAtLeast(1))
    }

    suspend fun checkAllUpdates(): List<StoreUpdateNotice> {
        val installed = standard.auditInstalledPackages()
        val notices = LinkedHashMap<String, StoreUpdateNotice>()
        standard.checkUpdates(installed).forEach { notices[it.appId] = it }
        if (currentConfig().isGplayApiPermitted && powerUser.isAvailable) {
            powerUser.checkUpdates(installed).forEach { notices.putIfAbsent(it.appId, it) }
        }
        return notices.values.toList()
    }

    suspend fun install(request: InstallRequest): InstallStatus = when (request.backend) {
        StoreBackend.GPLAY_API -> powerUser.requestInstall(request)
        StoreBackend.WINGET -> InstallStatus(
            appId = request.appId,
            backend = StoreBackend.WINGET,
            state = InstallState.UNSUPPORTED,
            message = "WinGet installs are only supported on Windows Desktop.",
        )
        else -> standard.requestInstall(request)
    }

    companion object {
        private const val TAG = "AppStorePlugin"
        const val SLUG = "app-store"
        const val ACTION_INSTALL = "install_app"
        const val ACTION_CHECK_UPDATES = "check_updates"

        fun defaultManifest(): PluginManifest = PluginManifest(
            slug = SLUG,
            name = "Native App Store",
            version = "1.0.0",
            schemaVersion = "1.0",
            author = "FaserF",
            description = "Unified Google TV-style native App Store.",
            builtin = true,
            removable = false,
            engine = "native:app-store",
            capabilities = listOf(
                PluginCapability.HOME_SHELVES,
                PluginCapability.SEARCH_PROVIDER,
                PluginCapability.AUTOMATION_ACTIONS,
                PluginCapability.SETTINGS_PANEL,
            ),
            permissions = listOf(
                PluginPermission.NETWORK,
                PluginPermission.STORAGE,
                PluginPermission.NOTIFICATIONS,
                PluginPermission.SECRETS,
                PluginPermission.BACKGROUND_SYNC,
            ),
            allowedDomains = listOf("f-droid.org", "api.github.com", "auroraoss.com"),
            options = mapOf(
                "enabled" to true,
                "enable_play_intents" to true,
                "enable_fdroid" to true,
                "enable_github_releases" to true,
                "enable_gplayapi" to false,
                "gplayapi_tos_accepted" to false,
                "gplayapi_auth_mode" to "anonymous",
                "prefer_silent_installer" to true,
                "enable_winget_desktop" to true,
            ),
            secrets = listOf("gplay_email", "gplay_aas_token"),
        )
    }
}
