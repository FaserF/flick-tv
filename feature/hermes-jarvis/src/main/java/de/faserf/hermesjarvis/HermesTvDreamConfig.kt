package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.UnifiedWallpaperStore
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class TvDreamWallpaper(val url: String, val title: String, val source: String, val author: String = "")
data class TvDreamHourlyForecast(val time: String, val icon: String, val temp: String)
data class TvDreamInsightCard(val category: String, val icon: String, val title: String, val subtitle: String, val accentHex: String = "#06B6D4")

data class TvDreamSettings(
    val intervalSeconds: Int = 60,
    val wallpaperSource: String = "all",
    val subreddits: String = "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper",
    val customUrl: String = "",
    val dimPercent: Int = 35,
    val kenBurnsEnabled: Boolean = true,
    val oledShiftEnabled: Boolean = true,
    val showWeather: Boolean = true,
    val showSmartHome: Boolean = true,
    val showAgents: Boolean = true,
    val showMedia: Boolean = true,
    val showDreamLyrics: Boolean = true,
    val showSeconds: Boolean = false,
    val energySaver: Boolean = true,
    val haUrl: String = "",
    val haFallbackUrl: String = "",
    val haToken: String = "",
    val tvScreensaverPath: String = "/lovelace/0?kiosk",
    val useHaWebViewDream: Boolean = true,
    val hermesUrl: String = "",
    val hermesToken: String = "",
    val deviceId: String = "",
)

data class TvDreamIntelligence(
    val weatherFormatted: String = "",
    val weatherSubtitle: String = "",
    val location: String = "",
    val warning: String = "",
    val hourlyForecast: List<TvDreamHourlyForecast> = emptyList(),
    val commuteStatus: String = "",
    val mediaPlaying: List<String> = emptyList(),
    val aiGreeting: String = "",
    val aiNarrative: String = "",
    val activeAgents: Int = 0,
    val insights: List<TvDreamInsightCard> = emptyList(),
    val kpis: List<String> = emptyList(),
    val wallpapers: List<TvDreamWallpaper> = emptyList(),
    val isFallback: Boolean = false,
)

/**
 * Full-parity zero-hardcoding configuration, HTTP intelligence fetcher, and disk/memory
 * 4K bitmap cache for [HermesTvDreamService].
 */
object HermesTvDreamConfig {
    private const val PREFS_NAME = "faserf_tv_dream_prefs"
    private const val STATE_CACHE_FILE = "screensaver_state_cache.json"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val memoryCache = object : LruCache<String, Bitmap>(6) {}

    val FALLBACK_WALLPAPERS = listOf(
        TvDreamWallpaper("https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1920&q=85", "Yosemite Valley Mist", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?auto=format&fit=crop&w=1920&q=85", "Alpine Peaks & Clouds", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1511497584788-87676104235f?auto=format&fit=crop&w=1920&q=85", "Forest Morning Fog", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?auto=format&fit=crop&w=1920&q=85", "Highland Valley Glow", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1451187580459-43490279c0fa?auto=format&fit=crop&w=1920&q=85", "Orbital Earth Night Lights", "NASA / Unsplash"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1920&q=85", "Starry Night Peaks", "Unsplash 4K"),
    )

    fun getSettings(context: Context): TvDreamSettings {
        val eco = EcosystemConfigStore(context).current
        val wall = UnifiedWallpaperStore.get(context)
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return TvDreamSettings(
            intervalSeconds = wall.intervalSeconds,
            wallpaperSource = wall.sourceMode.id,
            subreddits = sp.getString("screensaver_reddit_subs", "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper").orEmpty(),
            customUrl = wall.customUrl,
            dimPercent = wall.dimPercent,
            kenBurnsEnabled = sp.getBoolean("screensaver_ken_burns", true),
            oledShiftEnabled = sp.getBoolean("screensaver_oled_shift", true),
            showWeather = sp.getBoolean("screensaver_show_weather", true),
            showSmartHome = sp.getBoolean("screensaver_show_smarthome", true),
            showAgents = sp.getBoolean("screensaver_show_agents", true),
            showMedia = sp.getBoolean("screensaver_show_media", true),
            showDreamLyrics = eco.mediaHubNativeEnabled && eco.mediaHubScreensaverLyricsEnabled,
            showSeconds = sp.getBoolean("screensaver_show_seconds", false),
            energySaver = sp.getBoolean("screensaver_energy_saver", true),
            haUrl = eco.haUrl.trimEnd('/'),
            haFallbackUrl = sp.getString("ha_fallback_url", "").orEmpty().trimEnd('/'),
            haToken = eco.haToken,
            tvScreensaverPath = eco.haScreensaverPath.ifBlank { "/lovelace/0?kiosk" },
            useHaWebViewDream = eco.useHaWebViewDream,
            hermesUrl = eco.hermesUrl.trimEnd('/'),
            hermesToken = eco.hermesToken,
            deviceId = eco.deviceId,
        )
    }

    private fun hashUrl(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    fun loadBitmapCached(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        memoryCache.get(url)?.let { if (!it.isRecycled) return it }
        val cacheDir = File(context.cacheDir, "screensaver_wallpapers").apply { mkdirs() }
        val diskFile = File(cacheDir, "${hashUrl(url)}.jpg")
        if (diskFile.exists() && diskFile.length() > 4096) {
            decodeSampled(diskFile.absolutePath, 1920, 1080)?.let { memoryCache.put(url, it); return it }
        }
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "SmartHomeLauncher/1.0 (Android TV)").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.size < 2048) return@use null
                FileOutputStream(diskFile).use { it.write(bytes) }
                cacheDir.listFiles()?.sortedBy { it.lastModified() }?.let { files ->
                    if (files.size > 40) files.take(files.size - 40).forEach { it.delete() }
                }
                decodeSampled(diskFile.absolutePath, 1920, 1080)?.also { memoryCache.put(url, it) }
            }
        }.getOrNull()
    }

    private fun decodeSampled(path: String, reqW: Int, reqH: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while ((bounds.outHeight / 2) / sample >= reqH && (bounds.outWidth / 2) / sample >= reqW) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
    } catch (_: OutOfMemoryError) {
        memoryCache.evictAll()
        null
    } catch (_: Exception) { null }

    fun getAnyCachedWallpaperBitmap(context: Context): Bitmap? {
        val latest = File(context.cacheDir, "screensaver_wallpapers").listFiles()
            ?.filter { it.isFile && it.length() > 4096 }?.maxByOrNull { it.lastModified() } ?: return null
        return decodeSampled(latest.absolutePath, 1920, 1080)
    }

    fun loadCachedDreamState(context: Context): TvDreamIntelligence? {
        val settings = getSettings(context)
        val file = File(context.cacheDir, STATE_CACHE_FILE)
        if (!file.exists() || file.length() < 10) return null
        return runCatching {
            val json = JSONObject(file.readText())
            if (json.optBoolean("ok", false)) parseHubJson(json, settings) else null
        }.getOrNull()
    }

    fun fetchLiveDreamState(context: Context): TvDreamIntelligence {
        val settings = getSettings(context)
        if (settings.hermesUrl.startsWith("http")) {
            runCatching {
                val url = "${settings.hermesUrl}/api/v1/tv/screensaver?source=${settings.wallpaperSource}&subreddits=${settings.subreddits}"
                val req = Request.Builder().url(url).header("X-Device-Id", settings.deviceId).apply {
                    if (settings.hermesToken.isNotBlank()) header("Authorization", "Bearer ${settings.hermesToken}")
                }.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string() ?: "{}"
                        val json = JSONObject(raw)
                        if (json.optBoolean("ok", false)) {
                            runCatching { File(context.cacheDir, STATE_CACHE_FILE).writeText(raw) }
                            return parseHubJson(json, settings)
                        }
                    }
                }
            }.onFailure { FaserfLogger.d("DreamConfig", "Hermes screensaver fetch unavailable: ${it.message}") }
        }
        val walls = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) walls.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        if (settings.wallpaperSource in listOf("all", "bing")) walls.addAll(fetchBingDirect())
        if (walls.isEmpty() || settings.wallpaperSource in listOf("all", "unsplash")) walls.addAll(FALLBACK_WALLPAPERS)
        val haInsights = if (settings.haUrl.startsWith("http") && settings.haToken.isNotBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url("${settings.haUrl}/api/states")
                    .header("Authorization", "Bearer ${settings.haToken}")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = org.json.JSONArray(resp.body?.string().orEmpty())
                    de.faserf.common.SmartContextParser.buildDreamInsights(arr).map { item ->
                        val icon = when (item.badge) {
                            "WEATHER" -> "☁️"
                            "LIGHTS ON" -> "💡"
                            "HOME ALERT" -> "⚠️"
                            else -> if (item.badge.contains("MYDEALZ")) "🔥" else "✨"
                        }
                        TvDreamInsightCard(item.badge, icon, item.title, item.detail, item.accentHex)
                    }
                }
            }.getOrDefault(emptyList())
        } else emptyList()
        val insights = haInsights.ifEmpty {
            listOf(TvDreamInsightCard("AMBIENT MODE", "✨", "Smart Home Ambient", "${walls.size} 4K wallpapers in rotation.", "#38BDF8"))
        }
        return TvDreamIntelligence(
            insights = insights,
            kpis = listOf("Wallpapers: ${walls.size}", "Insights: ${insights.size}", "Interval: ${settings.intervalSeconds}s"),
            wallpapers = walls.distinctBy { it.url },
            isFallback = haInsights.isEmpty(),
        )
    }

    private fun parseHubJson(json: JSONObject, settings: TvDreamSettings): TvDreamIntelligence {
        val wallpapers = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) wallpapers.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        json.optJSONArray("wallpapers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url")
                if (u.startsWith("http")) wallpapers.add(TvDreamWallpaper(u, o.optString("title", "Ambient Backdrop"), o.optString("source", "Hermes Hub"), o.optString("author", "")))
            }
        }
        if (wallpapers.isEmpty()) wallpapers.addAll(FALLBACK_WALLPAPERS)
        val weather = json.optJSONObject("weather") ?: JSONObject()
        val sh = json.optJSONObject("smarthome") ?: JSONObject()
        val briefing = json.optJSONObject("ai_briefing") ?: JSONObject()
        val fleet = json.optJSONObject("fleet") ?: JSONObject()
        val hourly = buildList {
            weather.optJSONArray("hourly_forecast")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    add(TvDreamHourlyForecast(h.optString("time"), h.optString("icon", "🌤"), h.optString("temp")))
                }
            }
        }
        val insights = buildList {
            json.optJSONArray("insights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = o.optString("category", "INSIGHT")
                    if (!settings.showSmartHome && cat.contains("SMART HOME", true)) continue
                    if (!settings.showAgents && cat.contains("SWARM", true)) continue
                    if (!settings.showMedia && cat.contains("PLAYING", true)) continue
                    add(TvDreamInsightCard(cat, o.optString("icon", "✨"), o.optString("title"), o.optString("subtitle"), o.optString("accent", "#06B6D4")))
                }
            }
        }
        val kpis = buildList { json.optJSONArray("kpis")?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) } }
        val media = buildList { sh.optJSONArray("media_playing")?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) } }
        return TvDreamIntelligence(
            weatherFormatted = weather.optString("formatted"),
            weatherSubtitle = weather.optString("subtitle"),
            location = weather.optString("location"),
            warning = weather.optString("dwd_warning"),
            hourlyForecast = hourly,
            commuteStatus = json.optString("commute"),
            mediaPlaying = media,
            aiGreeting = briefing.optString("greeting").trim(),
            aiNarrative = briefing.optString("narrative").trim(),
            activeAgents = fleet.optInt("paseo_running", json.optInt("active_agents", 0)),
            insights = insights,
            kpis = kpis,
            wallpapers = wallpapers,
        )
    }

    private fun fetchBingDirect(): List<TvDreamWallpaper> = runCatching {
        val req = Request.Builder().url("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=6").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val images = JSONObject(resp.body?.string() ?: "{}").optJSONArray("images") ?: return emptyList()
            buildList {
                for (i in 0 until images.length()) {
                    val img = images.optJSONObject(i) ?: continue
                    val rel = img.optString("url")
                    if (rel.isBlank()) continue
                    val full = if (rel.startsWith("/")) "https://www.bing.com$rel" else rel
                    add(TvDreamWallpaper(full, img.optString("title", "Bing Daily 4K").take(80), "Bing Daily 4K", "Microsoft Bing"))
                }
            }
        }
    }.getOrDefault(emptyList())
}
