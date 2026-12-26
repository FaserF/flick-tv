// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import de.faserf.cinemaproto.badges.JellyfinLibraryBadgeResolver
import de.faserf.common.SeerrWallpaperItem
import de.faserf.plugin.HeroCarouselProvider
import de.faserf.plugin.HeroCarouselRegistry
import de.faserf.plugin.HeroSlide
import de.faserf.plugin.HeroSlideAction

/**
 * Modular plugin adapters exposing built-in Hero Carousel sources
 * (Jellyfin, Seerr, StreamHub AI, 4K Ambient) through the centralized
 * `de.faserf.plugin.HeroCarouselProvider` facet from `repo-template`.
 */
object HeroCarouselPluginBridge {
    fun toHeroSlide(
        item: SeerrWallpaperItem,
        badgeMappingSpec: String = JellyfinLibraryBadgeResolver.DEFAULT_MAPPING_SPEC,
    ): HeroSlide {
        val providerId = normalizeProviderId(item)
        val badgeLabel = resolveSourceBadge(item, badgeMappingSpec)
        val accentHex = when (providerId) {
            "streamhub_ai" -> "#7DD3FC"
            "jellyfin" -> "#A78BFA"
            "seerr" -> "#34D399"
            else -> "#38BDF8"
        }
        val deepLink = when {
            item.jellyfinItemId.isNotBlank() -> "faserf-app://cinema/play?id=${item.jellyfinItemId}"
            else -> ""
        }
        val actions = buildList {
            if (providerId == "ambient") {
                add(HeroSlideAction("next", "Next Slide", "", isPrimary = true))
            } else {
                add(HeroSlideAction("open", if (deepLink.isNotBlank()) "Play · Details" else "Details", deepLink, isPrimary = true))
            }
        }
        return HeroSlide(
            id = "${providerId}:${item.id}",
            providerId = providerId,
            sourceLabel = badgeLabel,
            title = item.title,
            subtitle = item.reason,
            overview = item.overview,
            backdropUrl = item.backdropUrl,
            logoUrl = item.logoUrl,
            libraryName = item.libraryName,
            rating = item.rating,
            year = item.year,
            genres = item.genres,
            accentHex = accentHex,
            priority = when (providerId) {
                "jellyfin" -> 90
                "streamhub_ai" -> 85
                "seerr" -> 75
                else -> 40
            },
            deepLink = deepLink,
            actions = actions,
        )
    }

    fun normalizeProviderId(item: SeerrWallpaperItem): String = when {
        item.source.equals("streamhub", true) || item.source.equals("ai", true) -> "streamhub_ai"
        item.source.equals("jellyfin", true) || item.source.equals("local", true) || item.jellyfinItemId.isNotBlank() -> "jellyfin"
        item.source.equals("seerr", true) -> "seerr"
        item.source.equals("ambient", true) -> "ambient"
        else -> "custom"
    }

    fun resolveSourceBadge(
        item: SeerrWallpaperItem,
        badgeMappingSpec: String = JellyfinLibraryBadgeResolver.DEFAULT_MAPPING_SPEC,
    ): String = when {
        item.source.equals("streamhub", true) || item.source.equals("ai", true) -> "AI PICK"
        item.source.equals("jellyfin", true) || item.source.equals("local", true) || item.jellyfinItemId.isNotBlank() ->
            JellyfinLibraryBadgeResolver.resolveBadge(item.libraryName, badgeMappingSpec)
        item.source.equals("seerr", true) -> "SEERR"
        item.source.equals("ambient", true) -> "4K AMBIENT"
        else -> item.recommendedFor.ifBlank { "FEATURED" }
    }

    fun createDefaultRegistry(
        sourceProvider: () -> List<SeerrWallpaperItem>,
        badgeSpecProvider: () -> String = { JellyfinLibraryBadgeResolver.DEFAULT_MAPPING_SPEC },
    ): HeroCarouselRegistry = HeroCarouselRegistry().apply {
        register(FilteredHeroPlugin("jellyfin", "Jellyfin Libraries", 90, sourceProvider, badgeSpecProvider))
        register(FilteredHeroPlugin("streamhub_ai", "StreamHub AI Picks", 85, sourceProvider, badgeSpecProvider))
        register(FilteredHeroPlugin("seerr", "Seerr Trending", 75, sourceProvider, badgeSpecProvider))
        register(FilteredHeroPlugin("ambient", "4K Ambient", 40, sourceProvider, badgeSpecProvider))
    }

    private class FilteredHeroPlugin(
        override val providerId: String,
        override val displayName: String,
        override val defaultPriority: Int,
        private val itemsProvider: () -> List<SeerrWallpaperItem>,
        private val badgeSpecProvider: () -> String,
    ) : HeroCarouselProvider {
        override suspend fun fetchSlides(limit: Int): List<HeroSlide> = itemsProvider()
            .filter { normalizeProviderId(it) == providerId }
            .take(limit)
            .map { toHeroSlide(it, badgeSpecProvider()) }
    }
}
