// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class LiveMediaSource(val label: String) {
    JELLYFIN("Cinema"),
    SEERR("Seerr"),
    VIDEO("Video"),
    SPOTIFY("Spotify"),
    MUSIC_HUB("Music Hub"),
    STREAMING("Streaming"),
    LIVE_TV("Live TV"),
}

data class LiveMediaSearchHit(
    val id: String,
    val title: String,
    val subtitle: String,
    val source: LiveMediaSource,
    val imageUrl: String? = null,
    val query: String = "",
    val deepLinkUri: String = "",
    val serverId: String = "",
)

data class LiveStoreSearchHit(
    val packageName: String,
    val name: String,
    val summary: String,
    val iconUrl: String? = null,
    val sourceLabel: String = "F-Droid",
)

data class LiveSearchBundle(
    val googleSuggestions: List<String> = emptyList(),
    val mediaHits: List<LiveMediaSearchHit> = emptyList(),
    val storeHits: List<LiveStoreSearchHit> = emptyList(),
) {
    val isEmpty: Boolean get() = googleSuggestions.isEmpty() && mediaHits.isEmpty() && storeHits.isEmpty()
}

/**
 * Parallel debounced live search fan-out across Google Autocomplete, configured Jellyfin,
 * Spotify / Music Hub quick actions, and Aurora / F-Droid Store search API.
 */
object PhoneLiveSearchEngine {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1800, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun searchAll(
        query: String,
        ecoCfg: FaserfRuntimeConfig,
        phoneCfg: PhoneLauncherConfig,
        ecosystem: app.flick.tv.FaserfEcosystemHost? = null,
    ): LiveSearchBundle = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext LiveSearchBundle()
        coroutineScope {
            val googleDef = if (phoneCfg.liveSearchGoogle) {
                async { withTimeoutOrNull(1800L) { fetchGoogleSuggestions(q) }.orEmpty() }
            } else null
            val mediaDef = if (phoneCfg.liveSearchMedia) {
                async {
                    if (ecosystem != null) {
                        val orch = app.flick.tv.media.GlobalMediaSearchOrchestrator.searchAll(q, ecosystem)
                        orch.hits
                            .filter { it.provider != app.flick.tv.media.GlobalMediaProvider.APP }
                            .take(12)
                            .map { hit ->
                                val src = when (hit.provider) {
                                    app.flick.tv.media.GlobalMediaProvider.CINEMA -> LiveMediaSource.JELLYFIN
                                    app.flick.tv.media.GlobalMediaProvider.SEERR -> LiveMediaSource.SEERR
                                    app.flick.tv.media.GlobalMediaProvider.VIDEO -> LiveMediaSource.VIDEO
                                    app.flick.tv.media.GlobalMediaProvider.MUSIC -> LiveMediaSource.MUSIC_HUB
                                    app.flick.tv.media.GlobalMediaProvider.STREAMING -> LiveMediaSource.STREAMING
                                    app.flick.tv.media.GlobalMediaProvider.LIVE_TV -> LiveMediaSource.LIVE_TV
                                    app.flick.tv.media.GlobalMediaProvider.APP -> LiveMediaSource.JELLYFIN
                                }
                                LiveMediaSearchHit(
                                    id = hit.id,
                                    title = hit.title,
                                    subtitle = hit.subtitle,
                                    source = src,
                                    imageUrl = hit.imageUrl,
                                    query = q,
                                    deepLinkUri = hit.deepLinkUri,
                                    serverId = hit.serverId,
                                )
                            }
                    } else if (ecoCfg.jellyfinUrl.isNotBlank() && ecoCfg.jellyfinApiKey.isNotBlank()) {
                        withTimeoutOrNull(1800L) { fetchJellyfinHits(ecoCfg, q) }.orEmpty()
                    } else {
                        emptyList()
                    }
                }
            } else null
            val storeDef = if (phoneCfg.liveSearchStore) {
                async { withTimeoutOrNull(1800L) { fetchFDroidHits(q) }.orEmpty() }
            } else null

            LiveSearchBundle(
                googleSuggestions = googleDef?.await().orEmpty(),
                mediaHits = mediaDef?.await().orEmpty(),
                storeHits = storeDef?.await().orEmpty(),
            )
        }
    }

    private fun fetchGoogleSuggestions(query: String): List<String> = runCatching {
        val enc = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://suggestqueries.google.com/complete/search?client=firefox&q=$enc")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            val body = res.body?.string().orEmpty()
            val arr = JSONArray(body).optJSONArray(1) ?: return emptyList()
            (0 until minOf(arr.length(), 5)).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }
    }.onFailure { err ->
        FaserfLogger.d("LiveSearch", "Google suggest skipped: ${err.message}")
    }.getOrDefault(emptyList())

    private fun fetchJellyfinHits(cfg: FaserfRuntimeConfig, query: String): List<LiveMediaSearchHit> = runCatching {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val enc = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$base/Items?searchTerm=$enc&Recursive=true&IncludeItemTypes=Movie,Series,Audio&Limit=5")
            .header("X-Emby-Token", cfg.jellyfinApiKey)
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            val items = JSONObject(res.body?.string().orEmpty()).optJSONArray("Items") ?: return emptyList()
            (0 until items.length()).mapNotNull { idx ->
                val obj = items.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("Id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val name = obj.optString("Name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val type = obj.optString("Type", "Media")
                val year = obj.optInt("ProductionYear", 0)
                val sub = if (year > 0) "$type · $year" else type
                val img = "$base/Items/$id/Images/Primary?maxHeight=220&api_key=${URLEncoder.encode(cfg.jellyfinApiKey, "UTF-8")}"
                LiveMediaSearchHit(id = id, title = name, subtitle = sub, source = LiveMediaSource.JELLYFIN, imageUrl = img, query = query)
            }
        }
    }.onFailure { err ->
        FaserfLogger.d("LiveSearch", "Jellyfin search skipped: ${err.message}")
    }.getOrDefault(emptyList())

    private fun fetchFDroidHits(query: String): List<LiveStoreSearchHit> = runCatching {
        val enc = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://search.f-droid.org/api/search_apps?q=$enc")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            val apps = JSONObject(res.body?.string().orEmpty()).optJSONArray("apps") ?: return emptyList()
            (0 until minOf(apps.length(), 5)).mapNotNull { idx ->
                val obj = apps.optJSONObject(idx) ?: return@mapNotNull null
                val name = obj.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val url = obj.optString("url")
                val pkg = url.substringAfterLast('/').takeIf { it.contains('.') }.orEmpty()
                LiveStoreSearchHit(
                    packageName = pkg,
                    name = name,
                    summary = obj.optString("summary", "F-Droid app"),
                    iconUrl = obj.optString("icon").takeIf(String::isNotBlank),
                    sourceLabel = "F-Droid",
                )
            }
        }
    }.onFailure { err ->
        FaserfLogger.d("LiveSearch", "F-Droid search skipped: ${err.message}")
    }.getOrDefault(emptyList())

    fun openSpotifySearch(context: Context, query: String) {
        val enc = URLEncoder.encode(query, "UTF-8")
        val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$enc")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(appIntent); true }.getOrDefault(false)
        if (!ok) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/search/$enc")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { err -> FaserfLogger.d("LiveSearch", "Spotify fallback failed: ${err.message}") }
        }
    }

    /** Prefers Aurora Store if installed, then Play Store / market://, then F-Droid web page. */
    fun openInStoreOrAurora(context: Context, packageName: String, query: String) {
        val hasAurora = runCatching { context.packageManager.getPackageInfo("com.aurora.store", 0); true }.getOrDefault(false)
        val marketUri = if (packageName.isNotBlank()) Uri.parse("market://details?id=$packageName")
        else Uri.parse("market://search?q=${URLEncoder.encode(query, "UTF-8")}")
        if (hasAurora) {
            val aurora = Intent(Intent.ACTION_VIEW, marketUri).setPackage("com.aurora.store").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(aurora); true }.getOrDefault(false)) return
        }
        val market = Intent(Intent.ACTION_VIEW, marketUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(market); true }.getOrDefault(false)) return
        val fallbackUrl = if (packageName.isNotBlank()) "https://f-droid.org/packages/$packageName/"
        else "https://search.f-droid.org/?q=${URLEncoder.encode(query, "UTF-8")}"
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { err -> FaserfLogger.d("LiveSearch", "Store fallback failed: ${err.message}") }
    }
}
