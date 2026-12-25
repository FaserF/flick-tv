// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortProviderStatus

/** Unified feed/search/resolve contract for YouTube Shorts, Instagram Reels, and TikTok adapters. */
interface ShortProviderAdapter {
    val provider: ShortProvider

    suspend fun fetchFeed(
        seedTopics: List<String>,
        cursor: String = "",
        anonymousMode: Boolean = false,
    ): Pair<List<ShortItem>, String>

    suspend fun search(
        query: String,
        cursor: String = "",
        anonymousMode: Boolean = false,
    ): Pair<List<ShortItem>, String>

    suspend fun resolveByUrlOrId(
        urlOrId: String,
        anonymousMode: Boolean = false,
    ): ShortItem?

    fun status(anonymousMode: Boolean): ShortProviderStatus
}
