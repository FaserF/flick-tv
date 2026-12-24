// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.enhancements

import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoSettingsConfig

/** Pure-JVM feed filter for Shorts, Live streams, keywords, and channels. */
object ContentFilterEngine {
    fun filter(cards: List<VideoFeedCard>, settings: VideoSettingsConfig): List<VideoFeedCard> {
        val keywords = settings.keywordFilters.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val channels = settings.channelFilters.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return cards.filter { card -> shouldKeep(card, settings.hideShorts, settings.hideLive, keywords, channels) }
    }

    fun shouldKeep(
        card: VideoFeedCard,
        hideShorts: Boolean,
        hideLive: Boolean,
        normalizedKeywords: List<String>,
        normalizedChannels: List<String>,
    ): Boolean {
        if (hideShorts && (card.isShort || card.badge.equals("SHORTS", ignoreCase = true))) return false
        if (hideLive && card.isLive) return false
        val titleLower = card.title.lowercase()
        val channelNameLower = card.channelName.lowercase()
        val channelIdLower = card.channelId.lowercase()
        if (normalizedKeywords.any { kw -> titleLower.contains(kw) || channelNameLower.contains(kw) }) return false
        if (normalizedChannels.any { ch ->
                channelIdLower == ch || channelNameLower == ch || channelNameLower.contains(ch)
            }
        ) {
            return false
        }
        return true
    }
}
