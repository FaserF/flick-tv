// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import de.faserf.common.intelligence.CustomApiCardSpec
import de.faserf.common.intelligence.FinanceTickerSpec
import de.faserf.common.news.CustomRssFeed
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.NewsTopic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class DiscoverPreset(val id: String) {
    ALL_IN("ALL_IN"),
    SMART_HOME_PRO("SMART_HOME_PRO"),
    NEWS_FOCUS("NEWS_FOCUS"),
    MINIMAL("MINIMAL");

    fun label(german: Boolean): String = when (this) {
        ALL_IN -> if (german) "All-In" else "All-In"
        SMART_HOME_PRO -> if (german) "Smart Home Pro" else "Smart Home Pro"
        NEWS_FOCUS -> if (german) "News Fokus" else "News Focus"
        MINIMAL -> if (german) "Minimal" else "Minimal"
    }
}

enum class DiscoverModuleId(val id: String) {
    LIVE_UPDATES("LIVE_UPDATES"),
    WEATHER_BENTO("WEATHER_BENTO"),
    SMART_HOME_PRO("SMART_HOME_PRO"),
    CALENDAR_ALARM("CALENDAR_ALARM"),
    AI_FLEET_HUB("AI_FLEET_HUB"),
    GOOGLE_NEWS("GOOGLE_NEWS"),
    MEDIA_CONTINUITY("MEDIA_CONTINUITY"),
    DEVICE_MONITOR("DEVICE_MONITOR"),
    FINANCE_TRANSIT_PACKAGES("FINANCE_TRANSIT_PACKAGES"),
    PLUGINS_CUSTOM_API("PLUGINS_CUSTOM_API");

    fun label(german: Boolean): String = when (this) {
        LIVE_UPDATES -> if (german) "Live Updates" else "Live Updates"
        WEATHER_BENTO -> if (german) "Wetter & Forecast" else "Weather & Forecast"
        SMART_HOME_PRO -> if (german) "Smart Home Pro" else "Smart Home Pro"
        CALENDAR_ALARM -> if (german) "Kalender & Wecker" else "Calendar & Alarm"
        AI_FLEET_HUB -> if (german) "KI & Fleet Hub" else "AI & Fleet Hub"
        GOOGLE_NEWS -> if (german) "Google News & RSS" else "Google News & RSS"
        MEDIA_CONTINUITY -> if (german) "Medien & Continuity" else "Media & Continuity"
        DEVICE_MONITOR -> if (german) "Gerät, Akku & BT" else "Device, Battery & BT"
        FINANCE_TRANSIT_PACKAGES -> if (german) "Finanzen, Pakete & ÖPNV" else "Finance, Packages & Transit"
        PLUGINS_CUSTOM_API -> if (german) "Plugins & Custom APIs" else "Plugins & Custom APIs"
    }
}

enum class DiscoverDensity(val id: String) {
    COMFORTABLE("COMFORTABLE"),
    COMPACT("COMPACT");

    fun label(german: Boolean): String = when (this) {
        COMFORTABLE -> if (german) "Komfortabel" else "Comfortable"
        COMPACT -> if (german) "Kompakt" else "Compact"
    }
}

enum class SmartSpaceSurfaceStyle(val id: String) {
    ADAPTIVE_BORDERLESS("ADAPTIVE_BORDERLESS"),
    LIQUID_GLASS_PILL("LIQUID_GLASS_PILL"),
    RICH_SMART_CARD("RICH_SMART_CARD"),
    ULTRA_COMPACT("ULTRA_COMPACT");

    fun label(german: Boolean): String = when (this) {
        ADAPTIVE_BORDERLESS -> if (german) "Adaptiv Randlos" else "Adaptive Borderless"
        LIQUID_GLASS_PILL -> if (german) "Liquid Glass Pill" else "Liquid Glass Pill"
        RICH_SMART_CARD -> if (german) "Rich Smart Card" else "Rich Smart Card"
        ULTRA_COMPACT -> if (german) "Ultra Kompakt" else "Ultra Compact"
    }
}

enum class SmartSpaceAlignment(val id: String) {
    START("START"),
    CENTER("CENTER");

    fun label(german: Boolean): String = when (this) {
        START -> if (german) "Links" else "Left"
        CENTER -> if (german) "Zentriert" else "Centered"
    }
}

enum class SmartSpaceProviderId(val id: String, val defaultPriority: Int) {
    WEATHER("WEATHER", 65),
    SMART_HOME("SMART_HOME", 95),
    CALENDAR_ALARM("CALENDAR_ALARM", 80),
    LIVE_UPDATES_PACKAGES("LIVE_UPDATES_PACKAGES", 88),
    MEDIA_CONTINUITY_AI("MEDIA_CONTINUITY_AI", 75),
    DEVICE_SYSTEM("DEVICE_SYSTEM", 70),
    COMMUTE_FITNESS("COMMUTE_FITNESS", 62),
    NEWS_FINANCE("NEWS_FINANCE", 48);

    fun label(german: Boolean): String = when (this) {
        WEATHER -> if (german) "Wetter & Warnungen" else "Weather & Alerts"
        SMART_HOME -> if (german) "Smart Home & Geräte" else "Smart Home & Appliances"
        CALENDAR_ALARM -> if (german) "Kalender, Wecker & Timer" else "Calendar, Alarm & Timer"
        LIVE_UPDATES_PACKAGES -> if (german) "Live Updates & Pakete" else "Live Updates & Packages"
        MEDIA_CONTINUITY_AI -> if (german) "Medien, TV & KI-Digest" else "Media, TV & AI Digest"
        DEVICE_SYSTEM -> if (german) "Akku, BT & System" else "Battery, BT & System"
        COMMUTE_FITNESS -> if (german) "ÖPNV & Pendeln" else "Transit & Commute"
        NEWS_FINANCE -> if (german) "Eilmeldungen & Kurse" else "Breaking News & Finance"
    }
}

@Immutable
data class DiscoverConfig(
    val preset: DiscoverPreset = DiscoverPreset.ALL_IN,
    val moduleOrder: List<DiscoverModuleId> = DiscoverModuleId.entries,
    val enabledModules: Set<DiscoverModuleId> = DiscoverModuleId.entries.toSet(),
    val density: DiscoverDensity = DiscoverDensity.COMFORTABLE,
    val autoContextualBoost: Boolean = true,
    val pinnedHaEntityIds: List<String> = emptyList(),
    val pinnedSceneIds: List<String> = emptyList(),
    val newsTopics: List<NewsTopic> = listOf(NewsTopic.TOP, NewsTopic.TECHNOLOGY, NewsTopic.WORLD, NewsTopic.BUSINESS, NewsTopic.SCIENCE, NewsTopic.LOCAL),
    val newsCustomQueries: List<String> = emptyList(),
    val customRssFeeds: List<CustomRssFeed> = emptyList(),
    val mutedNewsSources: Set<String> = emptySet(),
    val bookmarkedArticles: List<NewsArticle> = emptyList(),
    val newsLanguageOverride: String = "",
    val financeTickers: List<FinanceTickerSpec> = emptyList(),
    val customApiCards: List<CustomApiCardSpec> = emptyList(),
) {
    fun orderedEnabledModules(): List<DiscoverModuleId> {
        val fullOrder = (moduleOrder + DiscoverModuleId.entries).distinct()
        return fullOrder.filter { it in enabledModules }
    }

    companion object {
        fun forPreset(preset: DiscoverPreset, current: DiscoverConfig = DiscoverConfig()): DiscoverConfig = when (preset) {
            DiscoverPreset.ALL_IN -> current.copy(
                preset = preset,
                enabledModules = DiscoverModuleId.entries.toSet(),
                moduleOrder = DiscoverModuleId.entries,
                density = DiscoverDensity.COMFORTABLE,
            )
            DiscoverPreset.SMART_HOME_PRO -> current.copy(
                preset = preset,
                enabledModules = setOf(
                    DiscoverModuleId.LIVE_UPDATES,
                    DiscoverModuleId.SMART_HOME_PRO,
                    DiscoverModuleId.WEATHER_BENTO,
                    DiscoverModuleId.CALENDAR_ALARM,
                    DiscoverModuleId.AI_FLEET_HUB,
                    DiscoverModuleId.MEDIA_CONTINUITY,
                    DiscoverModuleId.DEVICE_MONITOR,
                ),
                moduleOrder = listOf(
                    DiscoverModuleId.LIVE_UPDATES,
                    DiscoverModuleId.SMART_HOME_PRO,
                    DiscoverModuleId.WEATHER_BENTO,
                    DiscoverModuleId.CALENDAR_ALARM,
                    DiscoverModuleId.MEDIA_CONTINUITY,
                    DiscoverModuleId.AI_FLEET_HUB,
                    DiscoverModuleId.DEVICE_MONITOR,
                    DiscoverModuleId.GOOGLE_NEWS,
                    DiscoverModuleId.FINANCE_TRANSIT_PACKAGES,
                    DiscoverModuleId.PLUGINS_CUSTOM_API,
                ),
                density = DiscoverDensity.COMPACT,
            )
            DiscoverPreset.NEWS_FOCUS -> current.copy(
                preset = preset,
                enabledModules = setOf(
                    DiscoverModuleId.WEATHER_BENTO,
                    DiscoverModuleId.GOOGLE_NEWS,
                    DiscoverModuleId.CALENDAR_ALARM,
                    DiscoverModuleId.FINANCE_TRANSIT_PACKAGES,
                    DiscoverModuleId.LIVE_UPDATES,
                ),
                moduleOrder = listOf(
                    DiscoverModuleId.WEATHER_BENTO,
                    DiscoverModuleId.GOOGLE_NEWS,
                    DiscoverModuleId.FINANCE_TRANSIT_PACKAGES,
                    DiscoverModuleId.CALENDAR_ALARM,
                    DiscoverModuleId.LIVE_UPDATES,
                    DiscoverModuleId.SMART_HOME_PRO,
                    DiscoverModuleId.AI_FLEET_HUB,
                    DiscoverModuleId.MEDIA_CONTINUITY,
                    DiscoverModuleId.DEVICE_MONITOR,
                    DiscoverModuleId.PLUGINS_CUSTOM_API,
                ),
                density = DiscoverDensity.COMFORTABLE,
            )
            DiscoverPreset.MINIMAL -> current.copy(
                preset = preset,
                enabledModules = setOf(
                    DiscoverModuleId.WEATHER_BENTO,
                    DiscoverModuleId.SMART_HOME_PRO,
                    DiscoverModuleId.CALENDAR_ALARM,
                ),
                density = DiscoverDensity.COMPACT,
            )
        }
    }
}

@Immutable
data class SmartSpaceConfig(
    val surfaceStyle: SmartSpaceSurfaceStyle = SmartSpaceSurfaceStyle.ADAPTIVE_BORDERLESS,
    val alignment: SmartSpaceAlignment = SmartSpaceAlignment.START,
    val fontScale: Float = 1.0f,
    val maxCards: Int = 5,
    val autoRotateSeconds: Int = 0,
    val enabledProviders: Set<SmartSpaceProviderId> = SmartSpaceProviderId.entries.toSet(),
    val providerPriorities: Map<SmartSpaceProviderId, Int> = emptyMap(),
    val showSmartHomeInlineChip: Boolean = true,
    val showBreakingNewsInGlance: Boolean = true,
    val showFinanceAlertsInGlance: Boolean = true,
) {
    fun priorityOf(provider: SmartSpaceProviderId): Int =
        providerPriorities[provider] ?: provider.defaultPriority
}

/**
 * Pure JSON codec + SharedPreferences store for Discover+ Minus-One Hub and Universal SmartSpace.
 */
object DiscoverAndSmartSpaceCodec {
    fun encode(discover: DiscoverConfig, smartSpace: SmartSpaceConfig): JSONObject = JSONObject()
        .put("discover", encodeDiscover(discover))
        .put("smart_space", encodeSmartSpace(smartSpace))

    fun encodeDiscover(c: DiscoverConfig): JSONObject = JSONObject()
        .put("preset", c.preset.name)
        .put("order", JSONArray(c.moduleOrder.map { it.name }))
        .put("enabled", JSONArray(c.enabledModules.map { it.name }))
        .put("density", c.density.name)
        .put("auto_boost", c.autoContextualBoost)
        .put("pinned_ha", JSONArray(c.pinnedHaEntityIds))
        .put("pinned_scenes", JSONArray(c.pinnedSceneIds))
        .put("news_topics", JSONArray(c.newsTopics.map { it.name }))
        .put("news_queries", JSONArray(c.newsCustomQueries))
        .put("news_muted", JSONArray(c.mutedNewsSources.toList()))
        .put("news_lang", c.newsLanguageOverride)
        .put("rss_feeds", JSONArray().apply {
            c.customRssFeeds.forEach { f ->
                put(JSONObject().put("id", f.id).put("name", f.name).put("url", f.url).put("accent", f.accentHex).put("enabled", f.enabled))
            }
        })
        .put("bookmarks", JSONArray().apply {
            c.bookmarkedArticles.take(60).forEach { a ->
                put(JSONObject().put("id", a.id).put("title", a.title).put("summary", a.summary).put("url", a.url).put("imageUrl", a.imageUrl).put("sourceName", a.sourceName).put("topicId", a.topicId).put("publishedAtMs", a.publishedAtMs))
            }
        })
        .put("finance", JSONArray().apply {
            c.financeTickers.forEach { t ->
                put(JSONObject().put("symbol", t.symbol).put("label", t.label).apply {
                    t.alertAbove?.let { put("above", it) }
                    t.alertBelow?.let { put("below", it) }
                })
            }
        })
        .put("custom_apis", JSONArray().apply {
            c.customApiCards.forEach { a ->
                put(JSONObject().put("id", a.id).put("title", a.title).put("url", a.url).put("authHeader", a.authHeader).put("valuePath", a.valuePath).put("subtitlePath", a.subtitlePath).put("unit", a.unit).put("accentHex", a.accentHex).put("tapUrl", a.tapUrl).put("enabled", a.enabled))
            }
        })

    fun encodeSmartSpace(c: SmartSpaceConfig): JSONObject = JSONObject()
        .put("surface_style", c.surfaceStyle.name)
        .put("alignment", c.alignment.name)
        .put("font_scale", c.fontScale.toDouble())
        .put("max_cards", c.maxCards)
        .put("auto_rotate_sec", c.autoRotateSeconds)
        .put("enabled_providers", JSONArray(c.enabledProviders.map { it.name }))
        .put("priorities", JSONObject().apply { c.providerPriorities.forEach { (k, v) -> put(k.name, v) } })
        .put("show_ha_chip", c.showSmartHomeInlineChip)
        .put("show_breaking_news", c.showBreakingNewsInGlance)
        .put("show_finance_alerts", c.showFinanceAlertsInGlance)

    fun decodeDiscover(obj: JSONObject?): DiscoverConfig {
        if (obj == null) return DiscoverConfig()
        val order = obj.optJSONArray("order").toStringList().mapNotNull { enumOrNull<DiscoverModuleId>(it) }
            .let { (it + DiscoverModuleId.entries).distinct() }
        val enabled = obj.optJSONArray("enabled")?.toStringList()?.mapNotNull { enumOrNull<DiscoverModuleId>(it) }?.toSet()
            ?: DiscoverModuleId.entries.toSet()
        val topics = obj.optJSONArray("news_topics")?.toStringList()?.mapNotNull { enumOrNull<NewsTopic>(it) }
            ?.takeIf { it.isNotEmpty() } ?: DiscoverConfig().newsTopics
        val rss = obj.optJSONArray("rss_feeds").toObjectList().mapNotNull { o ->
            val u = o.optString("url").trim()
            if (u.isBlank()) null else CustomRssFeed(
                id = o.optString("id").ifBlank { u.hashCode().toString() },
                name = o.optString("name", "RSS").trim(),
                url = u,
                accentHex = o.optString("accent", "#38BDF8"),
                enabled = o.optBoolean("enabled", true),
            )
        }
        val bookmarks = obj.optJSONArray("bookmarks").toObjectList().mapNotNull { o ->
            val u = o.optString("url").trim(); val t = o.optString("title").trim()
            if (u.isBlank() || t.isBlank()) null else NewsArticle(
                id = o.optString("id").ifBlank { u.hashCode().toString() },
                title = t, summary = o.optString("summary"), url = u, imageUrl = o.optString("imageUrl"),
                sourceName = o.optString("sourceName"), topicId = o.optString("topicId", "TOP"), publishedAtMs = o.optLong("publishedAtMs", 0L),
            )
        }
        val finance = obj.optJSONArray("finance").toObjectList().mapNotNull { o ->
            val s = o.optString("symbol").trim()
            if (s.isBlank()) null else FinanceTickerSpec(
                symbol = s, label = o.optString("label"),
                alertAbove = if (o.has("above")) o.optDouble("above").takeIf(Double::isFinite) else null,
                alertBelow = if (o.has("below")) o.optDouble("below").takeIf(Double::isFinite) else null,
            )
        }
        val apis = obj.optJSONArray("custom_apis").toObjectList().mapNotNull { o ->
            val u = o.optString("url").trim()
            if (u.isBlank()) null else CustomApiCardSpec(
                id = o.optString("id").ifBlank { u.hashCode().toString() }, title = o.optString("title", "API"),
                url = u, authHeader = o.optString("authHeader"), valuePath = o.optString("valuePath"),
                subtitlePath = o.optString("subtitlePath"), unit = o.optString("unit"),
                accentHex = o.optString("accentHex", "#38BDF8"), tapUrl = o.optString("tapUrl"), enabled = o.optBoolean("enabled", true),
            )
        }
        return DiscoverConfig(
            preset = enumOrNull(obj.optString("preset")) ?: DiscoverPreset.ALL_IN,
            moduleOrder = order, enabledModules = enabled,
            density = enumOrNull(obj.optString("density")) ?: DiscoverDensity.COMFORTABLE,
            autoContextualBoost = obj.optBoolean("auto_boost", true),
            pinnedHaEntityIds = obj.optJSONArray("pinned_ha").toStringList(),
            pinnedSceneIds = obj.optJSONArray("pinned_scenes").toStringList(),
            newsTopics = topics, newsCustomQueries = obj.optJSONArray("news_queries").toStringList(),
            customRssFeeds = rss, mutedNewsSources = obj.optJSONArray("news_muted").toStringList().toSet(),
            bookmarkedArticles = bookmarks, newsLanguageOverride = obj.optString("news_lang"),
            financeTickers = finance, customApiCards = apis,
        )
    }

    fun decodeSmartSpace(obj: JSONObject?): SmartSpaceConfig {
        if (obj == null) return SmartSpaceConfig()
        val enabled = obj.optJSONArray("enabled_providers")?.toStringList()
            ?.mapNotNull { enumOrNull<SmartSpaceProviderId>(it) }?.toSet()
            ?: SmartSpaceProviderId.entries.toSet()
        val prioObj = obj.optJSONObject("priorities")
        val priorities = buildMap {
            prioObj?.keys()?.forEach { key ->
                enumOrNull<SmartSpaceProviderId>(key)?.let { put(it, prioObj.optInt(key, it.defaultPriority).coerceIn(1, 120)) }
            }
        }
        return SmartSpaceConfig(
            surfaceStyle = enumOrNull(obj.optString("surface_style")) ?: SmartSpaceSurfaceStyle.ADAPTIVE_BORDERLESS,
            alignment = enumOrNull(obj.optString("alignment")) ?: SmartSpaceAlignment.START,
            fontScale = obj.optDouble("font_scale", 1.0).toFloat().coerceIn(0.85f, 1.20f),
            maxCards = obj.optInt("max_cards", 5).coerceIn(2, 8),
            autoRotateSeconds = obj.optInt("auto_rotate_sec", 0).coerceIn(0, 60),
            enabledProviders = enabled, providerPriorities = priorities,
            showSmartHomeInlineChip = obj.optBoolean("show_ha_chip", true),
            showBreakingNewsInGlance = obj.optBoolean("show_breaking_news", true),
            showFinanceAlertsInGlance = obj.optBoolean("show_finance_alerts", true),
        )
    }

    private fun JSONArray?.toStringList(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }

    private fun JSONArray?.toObjectList(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private inline fun <reified T : Enum<T>> enumOrNull(raw: String?): T? =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } }
}

class DiscoverAndSmartSpaceStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _discover = MutableStateFlow(loadDiscover())
    val discover: StateFlow<DiscoverConfig> = _discover.asStateFlow()
    private val _smartSpace = MutableStateFlow(loadSmartSpace())
    val smartSpace: StateFlow<SmartSpaceConfig> = _smartSpace.asStateFlow()

    val currentDiscover: DiscoverConfig get() = _discover.value
    val currentSmartSpace: SmartSpaceConfig get() = _smartSpace.value

    private fun loadDiscover(): DiscoverConfig = runCatching {
        prefs.getString(K_DISCOVER, null)?.let { DiscoverAndSmartSpaceCodec.decodeDiscover(JSONObject(it)) }
    }.getOrNull() ?: DiscoverConfig()

    private fun loadSmartSpace(): SmartSpaceConfig = runCatching {
        prefs.getString(K_SMARTSPACE, null)?.let { DiscoverAndSmartSpaceCodec.decodeSmartSpace(JSONObject(it)) }
    }.getOrNull() ?: SmartSpaceConfig()

    fun updateDiscover(transform: (DiscoverConfig) -> DiscoverConfig) {
        val next = transform(_discover.value)
        prefs.edit().putString(K_DISCOVER, DiscoverAndSmartSpaceCodec.encodeDiscover(next).toString()).apply()
        _discover.value = next
    }

    fun updateSmartSpace(transform: (SmartSpaceConfig) -> SmartSpaceConfig) {
        val next = transform(_smartSpace.value).let {
            it.copy(fontScale = it.fontScale.coerceIn(0.85f, 1.20f), maxCards = it.maxCards.coerceIn(2, 8))
        }
        prefs.edit().putString(K_SMARTSPACE, DiscoverAndSmartSpaceCodec.encodeSmartSpace(next).toString()).apply()
        _smartSpace.value = next
    }

    fun applyPreset(preset: DiscoverPreset) = updateDiscover { DiscoverConfig.forPreset(preset, it) }

    fun moveModule(moduleId: DiscoverModuleId, delta: Int) = updateDiscover { cur ->
        val list = (cur.moduleOrder + DiscoverModuleId.entries).distinct().toMutableList()
        val idx = list.indexOf(moduleId)
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (idx >= 0 && idx != target) { list.removeAt(idx); list.add(target, moduleId) }
        cur.copy(moduleOrder = list)
    }

    fun toggleBookmark(article: NewsArticle) = updateDiscover { cur ->
        val exists = cur.bookmarkedArticles.any { it.url == article.url }
        val updated = if (exists) cur.bookmarkedArticles.filterNot { it.url == article.url }
        else (listOf(article) + cur.bookmarkedArticles).take(60)
        cur.copy(bookmarkedArticles = updated)
    }

    fun muteNewsSource(sourceName: String) {
        val clean = sourceName.trim()
        if (clean.isBlank()) return
        updateDiscover { it.copy(mutedNewsSources = it.mutedNewsSources + clean) }
    }

    fun unmuteNewsSource(sourceName: String) = updateDiscover { it.copy(mutedNewsSources = it.mutedNewsSources - sourceName) }

    fun exportSyncJson(): JSONObject = DiscoverAndSmartSpaceCodec.encode(currentDiscover, currentSmartSpace)

    fun applySyncPatch(obj: JSONObject) {
        obj.optJSONObject("discover")?.let { d -> updateDiscover { DiscoverAndSmartSpaceCodec.decodeDiscover(d) } }
        obj.optJSONObject("smart_space")?.let { s -> updateSmartSpace { DiscoverAndSmartSpaceCodec.decodeSmartSpace(s) } }
    }

    companion object {
        private const val PREFS_NAME = "discover_smartspace_prefs_v1"
        private const val K_DISCOVER = "discover_config_json"
        private const val K_SMARTSPACE = "smartspace_config_json"

        @Volatile private var cached: DiscoverAndSmartSpaceStore? = null

        fun get(context: Context): DiscoverAndSmartSpaceStore =
            cached ?: synchronized(this) {
                cached ?: DiscoverAndSmartSpaceStore(context.applicationContext).also { cached = it }
            }
    }
}
