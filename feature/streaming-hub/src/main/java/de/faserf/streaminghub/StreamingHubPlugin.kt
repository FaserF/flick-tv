// SPDX-License-Identifier: MIT
package de.faserf.streaminghub

import android.content.Context
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.streaming.StreamingConfig
import de.faserf.streaming.StreamingDeepLinkBuilder
import de.faserf.streaming.StreamingPlatform
import de.faserf.streaming.StreamingService

/**
 * Native [LauncherPlugin] implementation backing the official `streaming-hub` plugin.
 */
class StreamingHubPlugin(
    override val manifest: PluginManifest,
    private val configStore: PluginConfigStore,
    private val controllerProvider: () -> StreamingHubController,
    private val launcherContext: Context? = null,
    private val isTvProvider: () -> Boolean = { false },
) : LauncherPlugin {

    override suspend fun checkHealth(): PluginHealthReport {
        val stored = configStore.load(manifest)
        if (!stored.enabled) {
            return PluginHealthReport(
                slug = manifest.slug,
                status = PluginHealthStatus.DISABLED,
                message = "${manifest.name} is disabled.",
            )
        }
        val state = controllerProvider().state.value
        val enabledCount = state.enabledServices.size
        val status = when {
            enabledCount == 0 -> PluginHealthStatus.DEGRADED
            state.errorMessage != null && state.allMerged.isEmpty() -> PluginHealthStatus.DEGRADED
            else -> PluginHealthStatus.HEALTHY
        }
        val message = when (status) {
            PluginHealthStatus.HEALTHY -> "$enabledCount streaming service(s) active"
            PluginHealthStatus.DEGRADED -> state.errorMessage ?: "Enable at least one streaming service"
            else -> "${manifest.name} status updated"
        }
        return PluginHealthReport(
            slug = manifest.slug,
            status = status,
            message = message,
            details = mapOf(
                "services" to state.enabledServices.joinToString(",") { it.id },
                "titles" to state.allMerged.size.toString(),
            ),
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val stored = configStore.load(manifest)
        if (!stored.enabled) return emptyList()
        val controller = controllerProvider()
        val cur = controller.state.value
        val snapshot = if (cur.allMerged.isEmpty()) controller.refresh() else cur
        val platform = if (isTvProvider()) StreamingPlatform.ANDROID_TV else StreamingPlatform.ANDROID_PHONE
        return snapshot.shelves.map { shelf ->
            PluginShelf(
                id = "${manifest.slug}:${shelf.id}",
                title = shelf.title,
                items = shelf.items.take(15).map { title ->
                    val target = StreamingDeepLinkBuilder.buildForTitle(title, platform)
                    PluginShelfItem(
                        id = title.id,
                        title = title.title,
                        subtitle = title.subtitle.ifBlank { title.service.displayName },
                        imageUrl = title.posterUrl ?: title.backdropUrl,
                        deepLink = target.primaryUri,
                        badge = title.service.displayName,
                        aspectRatio = if (shelf.id == "continue_watching") 16.0 / 9.0 else 2.0 / 3.0,
                        metadata = mapOf(
                            "service" to title.service.id,
                            "source" to title.source.name.lowercase(),
                        ),
                    )
                },
            )
        }
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val stored = configStore.load(manifest)
        if (!stored.enabled || query.isBlank()) return emptyList()
        val platform = if (isTvProvider()) StreamingPlatform.ANDROID_TV else StreamingPlatform.ANDROID_PHONE
        return controllerProvider().search(query).map { title ->
            val target = StreamingDeepLinkBuilder.buildForTitle(title, platform)
            PluginSearchHit(
                id = title.id,
                pluginSlug = manifest.slug,
                title = title.title,
                subtitle = title.service.displayName,
                imageUrl = title.posterUrl ?: title.backdropUrl,
                deepLink = target.primaryUri,
                kind = title.contentType.wireName,
                score = title.rankScore,
            )
        }
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        val platform = if (isTvProvider()) StreamingPlatform.ANDROID_TV else StreamingPlatform.ANDROID_PHONE
        return when (actionId) {
            ACTION_REFRESH -> {
                val refreshed = controllerProvider().refresh()
                PluginActionResult(
                    success = true,
                    message = "Refreshed ${refreshed.allMerged.size} streaming title(s).",
                    data = mapOf("count" to refreshed.allMerged.size),
                )
            }

            ACTION_OPEN_SERVICE -> {
                val svc = StreamingService.fromId(params["service"] as? String)
                    ?: return PluginActionResult(success = false, message = "Unknown streaming service.")
                val target = StreamingDeepLinkBuilder.buildForServiceHome(svc, platform)
                val ctx = launcherContext
                val opened = ctx != null && StreamingDeepLinkLauncher.launchTarget(ctx, target)
                PluginActionResult(
                    success = opened || ctx == null,
                    message = if (opened) "Opened ${svc.displayName}." else "Prepared link for ${svc.displayName}.",
                    deepLink = target.primaryUri,
                )
            }

            ACTION_SEARCH -> {
                val svc = StreamingService.fromId(params["service"] as? String) ?: StreamingService.NETFLIX
                val query = (params["query"] as? String).orEmpty().trim()
                val target = StreamingDeepLinkBuilder.buildForSearch(svc, query, platform)
                val ctx = launcherContext
                val opened = ctx != null && StreamingDeepLinkLauncher.launchTarget(ctx, target)
                PluginActionResult(
                    success = opened || ctx == null,
                    message = "Search prepared for ${svc.displayName}.",
                    deepLink = target.primaryUri,
                )
            }

            else -> PluginActionResult(
                success = false,
                message = "Action '$actionId' is not supported by '${manifest.slug}'.",
            )
        }
    }

    companion object {
        const val SLUG = "streaming-hub"
        const val ACTION_REFRESH = "refresh"
        const val ACTION_OPEN_SERVICE = "open_service"
        const val ACTION_SEARCH = "search"

        fun buildConfigFromStore(
            manifest: PluginManifest,
            configStore: PluginConfigStore,
            runtime: FaserfRuntimeConfig,
        ): StreamingConfig {
            val stored = configStore.load(manifest)
            val opts = stored.options
            return StreamingConfig(
                enabled = stored.enabled && (opts["enabled"] as? Boolean ?: true),
                enableDisneyPlus = opts["enable_disney_plus"] as? Boolean ?: true,
                enablePrimeVideo = opts["enable_prime_video"] as? Boolean ?: true,
                enableNetflix = opts["enable_netflix"] as? Boolean ?: true,
                regionCode = (opts["region_code"] as? String)?.trim().orEmpty().ifEmpty { "DE" },
                useSeerrProxy = opts["use_seerr_proxy"] as? Boolean ?: true,
                enableTvContract = opts["enable_tv_contract"] as? Boolean ?: true,
                seerrUrl = runtime.seerrUrl,
                seerrApiKey = runtime.seerrApiKey,
                tmdbApiToken = configStore.getSecret(manifest.slug, "tmdb_api_token").orEmpty(),
                mediaHubUrl = runtime.mediaHubUrl,
                mediaHubToken = runtime.mediaHubToken,
            )
        }
    }
}
