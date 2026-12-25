// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class TvChannelKind(val wire: String) {
    BUILTIN("builtin"),
    PREVIEW_CHANNEL("preview"),
    CUSTOM_APPS("custom_apps"),
    ;

    companion object {
        fun fromWire(raw: String): TvChannelKind =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: BUILTIN
    }
}

enum class TvChannelCardSize(val wire: String, val widthScale: Float, val label: String) {
    SMALL("small", 0.82f, "Compact"),
    MEDIUM("medium", 1.0f, "Standard"),
    LARGE("large", 1.22f, "Large"),
    ;

    companion object {
        fun fromWire(raw: String): TvChannelCardSize =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

enum class TvChannelLayoutMode(val wire: String, val label: String) {
    ROW("row", "Row"),
    GRID("grid", "Grid"),
    ;

    companion object {
        fun fromWire(raw: String): TvChannelLayoutMode =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: ROW
    }
}

/**
 * Projectivy-style TV Home channel configuration supporting built-in rows,
 * individual Android TV Preview Channels, and user-created custom app categories.
 */
data class TvHomeChannelConfig(
    val id: String,
    val kind: TvChannelKind,
    val customTitle: String = "",
    val showTitle: Boolean = true,
    val visible: Boolean = true,
    val cardSize: TvChannelCardSize = TvChannelCardSize.MEDIUM,
    val layoutMode: TvChannelLayoutMode = TvChannelLayoutMode.ROW,
    val maxItems: Int = 14,
    val appPackages: List<String> = emptyList(),
    val previewChannelId: Long? = null,
    val previewPackageName: String = "",
)

object TvHomeChannelsCodec {
    const val DEFAULT_LEGACY_ROW_ORDER = "hero_carousel,your_apps,continue_watching,smart_feed,jellyfin_recs,channels"

    val DEFAULT_BUILTIN_ORDER = listOf(
        "hero_carousel",
        "your_apps",
        "continue_watching",
        "smart_feed",
        "jellyfin_recs",
        "seerr_trending",
        "video_subscriptions",
        "video_recommended",
        "music_continue",
        "tv_inputs",
    )

    private val BUILTIN_DEFAULT_VISIBLE = setOf(
        "hero_carousel",
        "your_apps",
        "continue_watching",
        "smart_feed",
        "jellyfin_recs",
        "seerr_trending",
        "video_subscriptions",
        "video_recommended",
        "music_continue",
        "tv_inputs",
    )

    fun previewId(channelId: Long): String = "preview:$channelId"

    fun builtinDefaultTitle(id: String): String = when (id) {
        "hero_carousel" -> "For You · Featured"
        "your_apps" -> "Your Apps"
        "continue_watching" -> "Continue Watching"
        "smart_feed" -> "Smart Feed"
        "jellyfin_recs" -> "Jellyfin Picks"
        "seerr_trending" -> "Trending · Seerr"
        "video_subscriptions" -> "Subscriptions · Video"
        "video_recommended" -> "Recommended · Video"
        "music_continue" -> "Music"
        "tv_inputs" -> "TV Inputs"
        else -> id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    fun decode(json: String): List<TvHomeChannelConfig> {
        val raw = json.trim()
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) continue
                    val pkgs = mutableListOf<String>()
                    val pkgArr = o.optJSONArray("appPackages")
                    if (pkgArr != null) {
                        for (j in 0 until pkgArr.length()) {
                            pkgArr.optString(j).trim().takeIf { it.isNotEmpty() }?.let(pkgs::add)
                        }
                    }
                    add(
                        TvHomeChannelConfig(
                            id = id,
                            kind = TvChannelKind.fromWire(o.optString("kind")),
                            customTitle = o.optString("customTitle").trim(),
                            showTitle = o.optBoolean("showTitle", true),
                            visible = o.optBoolean("visible", true),
                            cardSize = TvChannelCardSize.fromWire(o.optString("cardSize")),
                            layoutMode = TvChannelLayoutMode.fromWire(o.optString("layoutMode")),
                            maxItems = o.optInt("maxItems", 14).coerceIn(4, 30),
                            appPackages = pkgs.distinct(),
                            previewChannelId = if (o.has("previewChannelId") && !o.isNull("previewChannelId")) {
                                o.optLong("previewChannelId")
                            } else null,
                            previewPackageName = o.optString("previewPackageName").trim(),
                        ),
                    )
                }
            }.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    fun encode(channels: List<TvHomeChannelConfig>): String {
        val arr = JSONArray()
        channels.distinctBy { it.id }.forEach { ch ->
            arr.put(
                JSONObject().apply {
                    put("id", ch.id)
                    put("kind", ch.kind.wire)
                    if (ch.customTitle.isNotBlank()) put("customTitle", ch.customTitle)
                    put("showTitle", ch.showTitle)
                    put("visible", ch.visible)
                    put("cardSize", ch.cardSize.wire)
                    put("layoutMode", ch.layoutMode.wire)
                    put("maxItems", ch.maxItems.coerceIn(4, 30))
                    if (ch.appPackages.isNotEmpty()) {
                        put("appPackages", JSONArray(ch.appPackages.distinct()))
                    }
                    ch.previewChannelId?.let { put("previewChannelId", it) }
                    if (ch.previewPackageName.isNotBlank()) put("previewPackageName", ch.previewPackageName)
                },
            )
        }
        return arr.toString()
    }

    /**
     * Resolves the complete ordered channel list combining saved JSON (if present),
     * legacy `homeRowOrder`/`hiddenHomeRows` migration, built-in rows, and newly discovered
     * Android TV preview channels `(id, displayName, packageName)`.
     */
    fun resolveEffectiveChannels(
        savedJson: String,
        legacyRowOrder: List<String>,
        legacyHiddenRows: Set<String>,
        previewChannels: List<Triple<Long, String, String>> = emptyList(),
    ): List<TvHomeChannelConfig> {
        val saved = decode(savedJson)
        val channelsHiddenLegacy = "channels" in legacyHiddenRows
        val previewById = previewChannels.associateBy { it.first }

        val base = if (saved.isNotEmpty()) {
            saved.map { ch ->
                if (ch.kind == TvChannelKind.PREVIEW_CHANNEL && ch.previewChannelId != null) {
                    val meta = previewById[ch.previewChannelId]
                    if (meta != null && ch.previewPackageName.isBlank()) ch.copy(previewPackageName = meta.third) else ch
                } else ch
            }.toMutableList()
        } else {
            migrateLegacy(legacyRowOrder, legacyHiddenRows, previewChannels).toMutableList()
        }

        val existingIds = base.mapTo(HashSet()) { it.id }

        // Ensure hero_carousel is present (prepend when migrating older configs without it).
        if ("hero_carousel" !in existingIds) {
            base.add(
                0,
                TvHomeChannelConfig(
                    id = "hero_carousel",
                    kind = TvChannelKind.BUILTIN,
                    showTitle = false,
                    visible = "hero_carousel" !in legacyHiddenRows,
                ),
            )
            existingIds.add("hero_carousel")
        }

        // Ensure all built-in rows exist in the manager list so hidden rows can always be restored.
        for (builtinId in DEFAULT_BUILTIN_ORDER) {
            if (builtinId !in existingIds) {
                val insertAt = if (builtinId == "tv_inputs") base.size else base.indexOfFirst { it.id == "tv_inputs" }.takeIf { it >= 0 } ?: base.size
                base.add(
                    insertAt,
                    TvHomeChannelConfig(
                        id = builtinId,
                        kind = TvChannelKind.BUILTIN,
                        showTitle = builtinId != "hero_carousel",
                        visible = builtinId in BUILTIN_DEFAULT_VISIBLE && builtinId !in legacyHiddenRows,
                    ),
                )
                existingIds.add(builtinId)
            }
        }

        // Append any newly discovered Android TV preview channels.
        for ((chId, name, pkg) in previewChannels) {
            val pid = previewId(chId)
            if (pid !in existingIds) {
                val insertAt = base.indexOfFirst { it.id == "tv_inputs" }.takeIf { it >= 0 } ?: base.size
                base.add(
                    insertAt,
                    TvHomeChannelConfig(
                        id = pid,
                        kind = TvChannelKind.PREVIEW_CHANNEL,
                        customTitle = name,
                        showTitle = true,
                        visible = !channelsHiddenLegacy,
                        previewChannelId = chId,
                        previewPackageName = pkg,
                    ),
                )
                existingIds.add(pid)
            }
        }

        return base
    }

    private fun migrateLegacy(
        legacyRowOrder: List<String>,
        legacyHiddenRows: Set<String>,
        previewChannels: List<Triple<Long, String, String>>,
    ): List<TvHomeChannelConfig> {
        val result = mutableListOf<TvHomeChannelConfig>()
        val seen = HashSet<String>()
        val normalized = legacyRowOrder.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val orderWithHero = if ("hero_carousel" in normalized) normalized else listOf("hero_carousel") + normalized
        for (key in orderWithHero) {
            if (key == "channels") {
                for ((chId, name, pkg) in previewChannels) {
                    val pid = previewId(chId)
                    if (seen.add(pid)) {
                        result.add(
                            TvHomeChannelConfig(
                                id = pid,
                                kind = TvChannelKind.PREVIEW_CHANNEL,
                                customTitle = name,
                                showTitle = true,
                                visible = "channels" !in legacyHiddenRows,
                                previewChannelId = chId,
                                previewPackageName = pkg,
                            ),
                        )
                    }
                }
            } else if (key in DEFAULT_BUILTIN_ORDER && seen.add(key)) {
                result.add(
                    TvHomeChannelConfig(
                        id = key,
                        kind = TvChannelKind.BUILTIN,
                        showTitle = key != "hero_carousel",
                        visible = key !in legacyHiddenRows,
                    ),
                )
            }
        }
        return result
    }

    fun moveChannel(list: List<TvHomeChannelConfig>, channelId: String, delta: Int): List<TvHomeChannelConfig> {
        if (delta == 0) return list
        val idx = list.indexOfFirst { it.id == channelId }
        if (idx < 0) return list
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return list
        val mutable = list.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(target, moved)
        return mutable
    }

    fun setChannelVisible(list: List<TvHomeChannelConfig>, channelId: String, visible: Boolean): List<TvHomeChannelConfig> =
        list.map { if (it.id == channelId) it.copy(visible = visible) else it }

    fun updateChannel(
        list: List<TvHomeChannelConfig>,
        channelId: String,
        transform: (TvHomeChannelConfig) -> TvHomeChannelConfig,
    ): List<TvHomeChannelConfig> = list.map { if (it.id == channelId) transform(it) else it }

    fun addCustomAppCategory(
        list: List<TvHomeChannelConfig>,
        title: String,
        packages: List<String>,
        cardSize: TvChannelCardSize = TvChannelCardSize.MEDIUM,
        layoutMode: TvChannelLayoutMode = TvChannelLayoutMode.ROW,
        idOverride: String? = null,
    ): Pair<List<TvHomeChannelConfig>, TvHomeChannelConfig> {
        val cleanTitle = title.trim().ifBlank { "Custom Apps" }
        val newId = idOverride?.takeIf { it.startsWith("custom:") } ?: "custom:${UUID.randomUUID().toString().take(8)}"
        val entry = TvHomeChannelConfig(
            id = newId,
            kind = TvChannelKind.CUSTOM_APPS,
            customTitle = cleanTitle,
            showTitle = true,
            visible = true,
            cardSize = cardSize,
            layoutMode = layoutMode,
            appPackages = packages.distinct(),
        )
        val insertAt = list.indexOfFirst { it.id == "tv_inputs" }.takeIf { it >= 0 } ?: list.size
        val mutable = list.toMutableList()
        mutable.add(insertAt, entry)
        return mutable to entry
    }

    fun deleteCustomChannel(list: List<TvHomeChannelConfig>, channelId: String): List<TvHomeChannelConfig> =
        list.filterNot { it.id == channelId && it.kind == TvChannelKind.CUSTOM_APPS }

    fun resetDefaults(previewChannels: List<Triple<Long, String, String>> = emptyList()): List<TvHomeChannelConfig> =
        resolveEffectiveChannels(
            savedJson = "",
            legacyRowOrder = DEFAULT_LEGACY_ROW_ORDER.split(','),
            legacyHiddenRows = emptySet(),
            previewChannels = previewChannels,
        )

    /** Syncs legacy `homeRowOrder` / `hiddenHomeRows` strings alongside `tvHomeChannelsJson`. */
    fun toLegacyRowOrder(list: List<TvHomeChannelConfig>): String =
        list.filter { it.kind == TvChannelKind.BUILTIN && it.visible }
            .map { it.id }
            .ifEmpty { listOf("your_apps") }
            .joinToString(",")

    fun toLegacyHiddenRows(list: List<TvHomeChannelConfig>): String =
        list.filter { it.kind == TvChannelKind.BUILTIN && !it.visible }
            .joinToString(",") { it.id }
}
