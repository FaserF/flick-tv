// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.cinemaproto.badges.JellyfinLibraryBadgeResolver

/**
 * Compatibility facade delegating to the centralized SSoT
 * [JellyfinLibraryBadgeResolver] in `repo-template/android-packages/cinema-protocol-core`
 * (contract: `contracts/jellyfin-library-badge-mapping.v1.json`).
 */
object JellyfinLibraryBadgeMapper {
    const val DEFAULT_MAPPING_SPEC: String = JellyfinLibraryBadgeResolver.DEFAULT_MAPPING_SPEC

    typealias LibraryBadgeRule = JellyfinLibraryBadgeResolver.LibraryBadgeRule

    fun resetToDefaults(): String = JellyfinLibraryBadgeResolver.resetToDefaults()

    fun parseRules(raw: String?): List<LibraryBadgeRule> = JellyfinLibraryBadgeResolver.parseRules(raw)

    fun serializeRules(rules: List<LibraryBadgeRule>): String = JellyfinLibraryBadgeResolver.serializeRules(rules)

    fun resolveJellyfinBadge(
        libraryName: String?,
        rawSpec: String = DEFAULT_MAPPING_SPEC,
        fallbackWhenUnknown: String = "Jellyfin",
    ): String = JellyfinLibraryBadgeResolver.resolveBadge(libraryName, rawSpec, fallbackWhenUnknown)

    fun formatSummary(rawSpec: String): String = JellyfinLibraryBadgeResolver.formatSummary(rawSpec)
}
