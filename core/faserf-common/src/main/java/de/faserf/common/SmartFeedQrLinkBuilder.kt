// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Builds direct action/entity/item deep links for every Launcher Smart Feed QR code,
 * eliminating dummy root redirects to Home Assistant.
 */
object SmartFeedQrLinkBuilder {
    private fun enc(value: String): String =
        URLEncoder.encode(value.trim(), StandardCharsets.UTF_8.name())

    private fun haBase(cfg: FaserfRuntimeConfig): String =
        cfg.haPublicUrl.trimEnd('/').ifBlank { cfg.haUrl.trimEnd('/') }

    private fun hubBase(cfg: FaserfRuntimeConfig): String =
        cfg.mediaHubPublicUrl.trimEnd('/').ifBlank { cfg.mediaHubUrl.trimEnd('/') }

    private fun dashPath(cfg: FaserfRuntimeConfig): String =
        cfg.haDashboardPath.trim().let { p ->
            when {
                p.isBlank() -> "/lovelace/0"
                p.startsWith("/") -> p
                else -> "/$p"
            }
        }

    fun haEntityDirectUrl(cfg: FaserfRuntimeConfig, entityId: String): String {
        val base = haBase(cfg)
        if (base.isBlank()) return ""
        val cleanId = entityId.trim()
        return if (cleanId.isNotBlank()) {
            "$base${dashPath(cfg)}?more-info-entity-id=${enc(cleanId)}"
        } else {
            "$base${dashPath(cfg)}"
        }
    }

    fun haCalendarDirectUrl(cfg: FaserfRuntimeConfig): String {
        val base = haBase(cfg)
        return if (base.isBlank()) "" else "$base/calendar"
    }

    fun haLightsDirectUrl(cfg: FaserfRuntimeConfig, entityIds: List<String>): String {
        val base = haBase(cfg)
        if (base.isBlank()) return ""
        val first = entityIds.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (first.isNotBlank()) {
            "$base${dashPath(cfg)}?more-info-entity-id=${enc(first)}"
        } else {
            "$base/config/entities?domain=light"
        }
    }

    fun mediaPickDirectUrl(cfg: FaserfRuntimeConfig, item: SeerrWallpaperItem): String {
        val isLocal = item.jellyfinItemId.isNotBlank() ||
            item.source.equals("jellyfin", ignoreCase = true) ||
            item.source.equals("local", ignoreCase = true)
        if (isLocal) {
            val jfBase = cfg.jellyfinUrl.trimEnd('/')
            val jfId = item.jellyfinItemId.ifBlank { item.id.removePrefix("jf_") }
            if (jfBase.isNotBlank() && jfId.isNotBlank()) {
                return "$jfBase/web/index.html#!/details?id=${enc(jfId)}"
            }
        }
        val seerrBase = cfg.seerrUrl.trimEnd('/')
        if (seerrBase.isNotBlank() && item.tmdbId != null) {
            val kind = if (item.mediaType.lowercase() in setOf("tv", "series", "show")) "tv" else "movie"
            return "$seerrBase/$kind/${item.tmdbId}"
        }
        if (seerrBase.isNotBlank() && item.title.isNotBlank()) {
            return "$seerrBase/search?query=${enc(item.title)}"
        }
        val hub = hubBase(cfg)
        return if (hub.isNotBlank()) "$hub/cinema" else ""
    }

    fun nowPlayingDirectUrl(cfg: FaserfRuntimeConfig, trackId: String = ""): String {
        val base = hubBase(cfg)
        if (base.isBlank()) return ""
        return if (trackId.isNotBlank()) "$base/music?track=${enc(trackId)}" else "$base/music"
    }

    fun mediaHubDirectUrl(cfg: FaserfRuntimeConfig, period: String): String {
        val base = hubBase(cfg)
        if (base.isBlank()) return ""
        val section = if (period.equals("EVENING", ignoreCase = true)) "cinema" else "music"
        return "$base/$section"
    }

    fun ambilightDirectUrl(cfg: FaserfRuntimeConfig): String {
        val hub = hubBase(cfg)
        if (hub.isNotBlank()) return "$hub/ambilight"
        val ha = haBase(cfg)
        return if (ha.isNotBlank()) "$ha/config/entities?domain=light" else ""
    }

    fun hermesDirectUrl(cfg: FaserfRuntimeConfig): String {
        val base = cfg.hermesHubUrl.trimEnd('/').ifBlank { cfg.hermesUrl.trimEnd('/') }
        return if (base.isBlank()) "" else "$base/chat"
    }
}
