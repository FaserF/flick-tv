// SPDX-License-Identifier: MIT
package de.faserf.appstore

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Optional power-user backend powered by `com.auroraoss:gplayapi`.
 *
 * SECURITY & POLICY INVARIANT:
 * Every operation strictly checks [AppStoreConfig.isGplayApiPermitted]
 * (`enable_gplayapi && gplayapi_tos_accepted`). Requests are blocked immediately
 * when either flag is false.
 */
class GPlayApiPowerUserDriver(
    private val configProvider: () -> AppStoreConfig,
    private val secretProvider: (String) -> String? = { null },
    private val bridge: GPlayApiBridge = GPlayApiBridgeFactory.create(),
    private val installerBridge: StorePackageInstallerBridge? = null,
) : AppStoreBackendDriver {
    override val backend: StoreBackend = StoreBackend.GPLAY_API
    override val isAvailable: Boolean
        get() = bridge.compiledIn && configProvider().isGplayApiPermitted

    @Volatile
    private var cachedSession: GPlayApiSession? = null

    fun isTosBlocked(): Boolean = !configProvider().isGplayApiPermitted

    override suspend fun search(query: String, limit: Int): List<StoreAppListing> {
        if (!configProvider().isGplayApiPermitted || !bridge.compiledIn) return emptyList()
        val session = ensureSession().getOrElse { return emptyList() }
        return bridge.search(session, query, limit).getOrDefault(emptyList())
    }

    override suspend fun featured(category: StoreCategory?, limit: Int): List<StoreAppListing> {
        if (!configProvider().isGplayApiPermitted || !bridge.compiledIn) return emptyList()
        val q = category?.label ?: "popular tv apps"
        return search(q, limit)
    }

    override suspend fun details(appId: String): StoreAppListing? {
        if (!configProvider().isGplayApiPermitted || !bridge.compiledIn) return null
        val session = ensureSession().getOrElse { return null }
        return bridge.details(session, appId).getOrNull()
    }

    override suspend fun checkUpdates(installed: List<InstalledPackageInfo>): List<StoreUpdateNotice> {
        if (!configProvider().isGplayApiPermitted || !bridge.compiledIn) return emptyList()
        val session = ensureSession().getOrElse { return emptyList() }
        val candidates = installed.filter { !it.isSystemApp }
        val sem = Semaphore(permits = 4)
        return coroutineScope {
            candidates.map { pkg ->
                async {
                    sem.withPermit {
                        val remote = bridge.details(session, pkg.packageName).getOrNull() ?: return@withPermit null
                        if (remote.versionCode > pkg.versionCode) {
                            StoreUpdateNotice(
                                appId = pkg.packageName,
                                title = pkg.label.ifBlank { remote.title },
                                backend = StoreBackend.GPLAY_API,
                                currentVersion = pkg.versionName,
                                availableVersion = remote.versionName.ifBlank { remote.versionCode.toString() },
                                detail = "Direct Play API update",
                            )
                        } else {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    override suspend fun requestInstall(request: InstallRequest): InstallStatus {
        val cfg = configProvider()
        if (!cfg.isGplayApiPermitted) {
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.GPLAY_API,
                state = InstallState.BLOCKED_TOS,
                message = "Power-user gplayapi backend requires both enable_gplayapi and explicit ToS acceptance.",
            )
        }
        if (!bridge.compiledIn) {
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.GPLAY_API,
                state = InstallState.UNSUPPORTED,
                message = "gplayapi module was not compiled into this build.",
            )
        }
        val session = ensureSession().getOrElse { err ->
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.GPLAY_API,
                state = InstallState.FAILED,
                message = "gplayapi authentication failed: ${err.message}",
            )
        }
        val versionCode = if (request.versionCode > 0L) {
            request.versionCode
        } else {
            bridge.details(session, request.appId).getOrNull()?.versionCode ?: 0L
        }
        if (versionCode <= 0L) {
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.GPLAY_API,
                state = InstallState.FAILED,
                message = "Could not resolve Play versionCode for ${request.appId}.",
            )
        }
        val urls = bridge.resolveDownloadUrls(session, request.appId, versionCode, request.offerType)
            .getOrElse { err ->
                return InstallStatus(
                    appId = request.appId,
                    backend = StoreBackend.GPLAY_API,
                    state = InstallState.FAILED,
                    message = "Download URL resolution failed: ${err.message}",
                )
            }
        if (urls.isEmpty()) {
            return InstallStatus(
                appId = request.appId,
                backend = StoreBackend.GPLAY_API,
                state = InstallState.FAILED,
                message = "No downloadable APK URLs returned for ${request.appId}.",
            )
        }
        val bridgeInstaller = installerBridge ?: return InstallStatus(
            appId = request.appId,
            backend = StoreBackend.GPLAY_API,
            state = InstallState.FAILED,
            message = "Android installer bridge unavailable.",
        )
        return bridgeInstaller.downloadAndInstallAll(
            request = request.copy(preferSilent = cfg.preferSilentInstaller && request.preferSilent),
            downloadUrls = urls,
        )
    }

    private suspend fun ensureSession(): Result<GPlayApiSession> {
        val cfg = configProvider()
        val existing = cachedSession
        if (existing != null && existing.authMode == cfg.gplayApiAuthMode &&
            (System.currentTimeMillis() - existing.createdAtMs) < SESSION_TTL_MS
        ) {
            return Result.success(existing)
        }
        val result = when (cfg.gplayApiAuthMode) {
            StoreAuthMode.GOOGLE_ACCOUNT -> {
                val email = secretProvider("gplay_email").orEmpty().trim()
                val token = secretProvider("gplay_aas_token").orEmpty().trim()
                if (email.isEmpty() || token.isEmpty()) {
                    FaserfLogger.w(TAG, "gplayapi google_account selected but vault secrets are empty")
                    Result.failure(IllegalStateException("Configure gplay_email and gplay_aas_token in plugin secrets."))
                } else {
                    bridge.authenticateAccount(email, token)
                }
            }
            StoreAuthMode.ANONYMOUS_DISPENSER -> {
                bridge.authenticateAnonymous(cfg.auroraDispenserUrl)
            }
        }
        return result.onSuccess { cachedSession = it }
    }

    fun clearSession() {
        cachedSession = null
    }

    private companion object {
        const val TAG = "GPlayApiPowerUserDriver"
        const val SESSION_TTL_MS = 45 * 60 * 1000L
    }
}
