package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Unified wallpaper source providers shared across Launcher & Screensaver:
 * - All HA screensaver providers (All, Bing, Unsplash/Picsum, Wikimedia, NASA, Pexels, Reddit)
 * - Local Built-in (1 single image)
 * - Custom URL
 * - Seerr Recommendations (dynamic IMDb/TMDB-style overlay — shown ONLY when Seerr is connected)
 */
enum class WallpaperSourceMode(val id: String, val label: String) {
    All("all", "All HA Providers"),
    Bing("bing", "Bing Daily 4K"),
    Unsplash("unsplash", "Picsum / Unsplash 4K"),
    Wikimedia("wikimedia", "Wikimedia Featured"),
    Nasa("nasa", "NASA Space & Earth"),
    Pexels("pexels", "Pexels Curated"),
    Reddit("reddit", "Reddit Subreddits"),
    Local("local", "Local Built-in (1)"),
    Url("url", "Custom URL"),
    Seerr("seerr", "Seerr Recommendations"),
    ;

    companion object {
        fun fromId(id: String?): WallpaperSourceMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: All

        fun availableModes(seerrConnected: Boolean): List<WallpaperSourceMode> =
            if (seerrConnected) entries else entries.filter { it != Seerr }
    }
}

data class UnifiedWallpaperState(
    val sourceMode: WallpaperSourceMode = WallpaperSourceMode.All,
    val intervalSeconds: Int = 60,
    val dimPercent: Int = 38,
    val currentUrl: String = "",
    val currentTitle: String = "",
    val currentCredit: String = "",
    val customUrl: String = "",
    val lastUpdatedMs: Long = 0L,
)

/**
 * Single source of truth for wallpapers shared by the Launcher Home backdrop
 * and the Screensaver's 4K Ambient fallback so both display the same image,
 * dimming, credit metadata, and refresh cadence.
 */
object UnifiedWallpaperStore {
    private const val PREFS_NAME = "faserf_unified_wallpaper"
    private const val KEY_SOURCE = "source_mode"
    private const val KEY_INTERVAL = "interval_sec"
    private const val KEY_DIM = "dim_percent"
    private const val KEY_URL = "current_url"
    private const val KEY_TITLE = "current_title"
    private const val KEY_CREDIT = "current_credit"
    private const val KEY_CUSTOM_URL = "custom_url"
    private const val KEY_UPDATED = "last_updated_ms"

    val FALLBACK_POOL: List<Triple<String, String, String>> = listOf(
        Triple("https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1920&q=85", "Yosemite Valley Mist", "Unsplash 4K"),
        Triple("https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?auto=format&fit=crop&w=1920&q=85", "Alpine Peaks & Clouds", "Unsplash 4K"),
        Triple("https://images.unsplash.com/photo-1511497584788-87676104235f?auto=format&fit=crop&w=1920&q=85", "Forest Morning Fog", "Unsplash 4K"),
        Triple("https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?auto=format&fit=crop&w=1920&q=85", "Highland Valley Glow", "Unsplash 4K"),
        Triple("https://images.unsplash.com/photo-1451187580459-43490279c0fa?auto=format&fit=crop&w=1920&q=85", "Orbital Earth Night Lights", "NASA / Unsplash"),
        Triple("https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1920&q=85", "Starry Night Peaks", "Unsplash 4K"),
    )

    @Volatile
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(UnifiedWallpaperState())
    val state: StateFlow<UnifiedWallpaperState> = _state.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    _state.value = readPrefs()
                }
            }
        }
    }

    private fun ensurePrefs(context: Context): SharedPreferences {
        init(context)
        return prefs!!
    }

    private fun readPrefs(): UnifiedWallpaperState {
        val sp = prefs ?: return UnifiedWallpaperState()
        val rawUrl = sp.getString(KEY_URL, "").orEmpty()
        val fallback = FALLBACK_POOL.first()
        return UnifiedWallpaperState(
            sourceMode = WallpaperSourceMode.fromId(sp.getString(KEY_SOURCE, "all")),
            intervalSeconds = sp.getInt(KEY_INTERVAL, 60).coerceIn(15, 900),
            dimPercent = sp.getInt(KEY_DIM, 38).coerceIn(10, 85),
            currentUrl = rawUrl.ifBlank { fallback.first },
            currentTitle = sp.getString(KEY_TITLE, fallback.second).orEmpty().ifBlank { fallback.second },
            currentCredit = sp.getString(KEY_CREDIT, fallback.third).orEmpty().ifBlank { fallback.third },
            customUrl = sp.getString(KEY_CUSTOM_URL, "").orEmpty(),
            lastUpdatedMs = sp.getLong(KEY_UPDATED, 0L),
        )
    }

    fun get(context: Context): UnifiedWallpaperState {
        ensurePrefs(context)
        return _state.value
    }

    fun updateSettings(
        context: Context,
        sourceMode: WallpaperSourceMode? = null,
        intervalSeconds: Int? = null,
        dimPercent: Int? = null,
        customUrl: String? = null,
    ) {
        val sp = ensurePrefs(context)
        val cur = _state.value
        val next = cur.copy(
            sourceMode = sourceMode ?: cur.sourceMode,
            intervalSeconds = (intervalSeconds ?: cur.intervalSeconds).coerceIn(15, 900),
            dimPercent = (dimPercent ?: cur.dimPercent).coerceIn(10, 85),
            customUrl = customUrl ?: cur.customUrl,
        )
        sp.edit()
            .putString(KEY_SOURCE, next.sourceMode.id)
            .putInt(KEY_INTERVAL, next.intervalSeconds)
            .putInt(KEY_DIM, next.dimPercent)
            .putString(KEY_CUSTOM_URL, next.customUrl)
            .apply()
        _state.value = next
    }

    fun setCurrent(context: Context, url: String, title: String, credit: String) {
        if (url.isBlank()) return
        val sp = ensurePrefs(context)
        val now = System.currentTimeMillis()
        sp.edit()
            .putString(KEY_URL, url)
            .putString(KEY_TITLE, title)
            .putString(KEY_CREDIT, credit)
            .putLong(KEY_UPDATED, now)
            .apply()
        _state.value = _state.value.copy(
            currentUrl = url,
            currentTitle = title,
            currentCredit = credit,
            lastUpdatedMs = now,
        )
    }

    fun advanceFallback(context: Context): UnifiedWallpaperState {
        val cur = get(context)
        if (cur.sourceMode == WallpaperSourceMode.Url && cur.customUrl.isNotBlank()) {
            setCurrent(context, cur.customUrl, "Custom Wallpaper", "Custom URL")
            return _state.value
        }
        if (cur.sourceMode == WallpaperSourceMode.Local) {
            return _state.value
        }
        val idx = FALLBACK_POOL.indexOfFirst { it.first == cur.currentUrl }
        val next = FALLBACK_POOL[(idx + 1).mod(FALLBACK_POOL.size)]
        setCurrent(context, next.first, next.second, next.third)
        return _state.value
    }

    fun poolAsHeroItems(currentUrl: String = "", currentTitle: String = "", currentCredit: String = ""): List<SeerrWallpaperItem> {
        val base = FALLBACK_POOL.mapIndexed { idx, (url, title, credit) ->
            SeerrWallpaperItem(
                id = "ambient_$idx",
                title = title,
                year = "",
                rating = "",
                genres = emptyList(),
                overview = credit,
                backdropUrl = url,
                recommendedFor = "AMBIENT 4K",
                mediaType = "ambient",
                source = "ambient",
            )
        }
        return if (currentUrl.isNotBlank() && base.none { it.backdropUrl == currentUrl }) {
            listOf(
                SeerrWallpaperItem(
                    id = "ambient_current",
                    title = currentTitle.ifBlank { "Featured Wallpaper" },
                    year = "",
                    rating = "",
                    genres = emptyList(),
                    overview = currentCredit.ifBlank { "4K Ambient" },
                    backdropUrl = currentUrl,
                    recommendedFor = "AMBIENT 4K",
                    mediaType = "ambient",
                    source = "ambient",
                ),
            ) + base
        } else {
            base
        }
    }

    fun summaryJson(context: Context): JSONObject {
        val st = get(context)
        return JSONObject()
            .put("source_mode", st.sourceMode.id)
            .put("interval_sec", st.intervalSeconds)
            .put("dim_percent", st.dimPercent)
            .put("current_title", st.currentTitle)
            .put("current_credit", st.currentCredit)
    }
}
