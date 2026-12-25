// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.integrations.virtualandroid.VirtualAndroidApiClient
import de.faserf.integrations.virtualandroid.VirtualAndroidApp
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider

/**
 * Opt-in QSB search provider indexing installed Virtual Android apps (cached for 5 min)
 * and quick shortcuts. Returns empty immediately when Virtual Android is disabled.
 */
class PhoneVirtualAndroidSearchProvider(
    private val cfgProvider: () -> FaserfRuntimeConfig,
    private val ecosystem: FaserfEcosystemHost?,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "virtual_android"
    override val scope: SearchScope = SearchScope.APPS
    override val isAsync: Boolean = true

    @Volatile
    private var cachedApps: List<VirtualAndroidApp> = emptyList()

    @Volatile
    private var lastFetchMs: Long = 0L

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val cfg = cfgProvider()
        if (!cfg.virtualAndroidEnabled || cfg.virtualAndroidUrl.isBlank()) return emptyList()
        val ql = query.cleanQuery.trim().lowercase()
        if (!query.isExplicitCommand && ql.length < 2) return emptyList()

        val results = mutableListOf<UniversalSearchItem>()
        if (isHubKeyword(ql)) {
            results += UniversalSearchItem(
                id = "va:hub",
                kind = SearchResultKind.APP,
                scope = SearchScope.APPS,
                title = "Virtual Android",
                subtitle = "Open remote cloud smartphone PWA",
                badge = "CLOUD",
                iconKey = "phone_android",
                baseScore = 92.0,
                onPrimaryAction = {
                    onCloseDrawer()
                    ecosystem?.openOverlay(EcosystemOverlay.VirtualAndroid())
                },
            )
        }

        if (cfg.virtualAndroidApiToken.isNotBlank()) {
            val apps = loadAppsCached(cfg)
            apps.filter { app ->
                ql.isEmpty() ||
                    app.label.lowercase().contains(ql) ||
                    app.packageName.lowercase().contains(ql) ||
                    isHubKeyword(ql)
            }.take(5).forEachIndexed { idx, app ->
                results += UniversalSearchItem(
                    id = "va:app:${app.packageName}",
                    kind = SearchResultKind.APP,
                    scope = SearchScope.APPS,
                    title = app.label,
                    subtitle = "Virtual Android · ${app.packageName}",
                    badge = "CLOUD",
                    iconKey = "apps",
                    baseScore = 84.0 - idx * 2.0,
                    onPrimaryAction = {
                        onCloseDrawer()
                        ecosystem?.openOverlay(EcosystemOverlay.VirtualAndroid(initialPackage = app.packageName))
                    },
                )
            }
        }
        return results
    }

    private suspend fun loadAppsCached(cfg: FaserfRuntimeConfig): List<VirtualAndroidApp> {
        val now = System.currentTimeMillis()
        if (cachedApps.isNotEmpty() && now - lastFetchMs < CACHE_TTL_MS) return cachedApps
        val client = VirtualAndroidApiClient({ cfg.virtualAndroidUrl }, { cfg.virtualAndroidApiToken })
        val fetched = client.fetchApps().getOrNull() ?: return cachedApps
        cachedApps = fetched
        lastFetchMs = now
        return fetched
    }

    private fun isHubKeyword(ql: String): Boolean =
        ql in setOf("virtual", "virtual android", "cloud", "cloud phone", "cloud android", "handy", "gmx", "aurora")

    companion object {
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
    }
}
