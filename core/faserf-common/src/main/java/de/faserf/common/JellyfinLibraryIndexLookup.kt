// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class JellyfinLibraryMatch(
    val itemId: String,
    val libraryName: String,
    val tmdbId: Int? = null,
    val title: String = "",
)

data class JellyfinLibraryIndex(
    val byTmdbKey: Map<String, JellyfinLibraryMatch> = emptyMap(),
    val byTitleKey: Map<String, JellyfinLibraryMatch> = emptyMap(),
) {
    fun find(item: SeerrWallpaperItem): JellyfinLibraryMatch? {
        val typePrefix = normalizeType(item.mediaType)
        item.tmdbId?.let { id ->
            byTmdbKey["$typePrefix:$id"]?.let { return it }
            byTmdbKey["any:$id"]?.let { return it }
        }
        val titleKey = normalizeTitle(item.title)
        if (titleKey.isNotEmpty()) {
            byTitleKey["$typePrefix:$titleKey"]?.let { return it }
            byTitleKey["any:$titleKey"]?.let { return it }
        }
        return null
    }

    val isEmpty: Boolean get() = byTmdbKey.isEmpty() && byTitleKey.isEmpty()

    companion object {
        fun normalizeType(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
            "tv", "series", "show" -> "series"
            else -> "movie"
        }

        fun normalizeTitle(raw: String): String =
            raw.trim().lowercase(Locale.ROOT)
                .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
                .replace(Regex("""[^a-z0-9äöüß]+"""), " ")
                .trim()
    }
}

/**
 * Lightweight cached Jellyfin library index resolving whether a wallpaper/recommendation item
 * already exists locally in Jellyfin (and which library folder it belongs to).
 */
internal object JellyfinLibraryIndexLookup {
    private const val INDEX_TTL_MS = 10 * 60 * 1000L

    @Volatile
    private var cachedIndex: JellyfinLibraryIndex = JellyfinLibraryIndex()

    @Volatile
    private var cachedKey: String = ""

    @Volatile
    private var lastFetchMs: Long = 0L

    fun fetchIndex(
        http: OkHttpClient,
        jfBase: String,
        jfKey: String,
        jfUserId: String,
        forceRefresh: Boolean = false,
    ): JellyfinLibraryIndex {
        val base = jfBase.trimEnd('/')
        if (base.isBlank() || jfKey.isBlank() || jfUserId.isBlank()) return JellyfinLibraryIndex()
        val key = "$base|$jfUserId"
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedKey == key && !cachedIndex.isEmpty && (now - lastFetchMs) < INDEX_TTL_MS) {
            return cachedIndex
        }
        val built = runCatching {
            val viewNames = fetchViews(http, base, jfKey, jfUserId)
            val byTmdb = LinkedHashMap<String, JellyfinLibraryMatch>()
            val byTitle = LinkedHashMap<String, JellyfinLibraryMatch>()
            val fields = "ProviderIds,Path"
            if (viewNames.isNotEmpty()) {
                for ((parentId, libName) in viewNames) {
                    val arr = JellyfinHistoryMapper.getJsonObjectArray(
                        http,
                        "$base/Users/$jfUserId/Items?ParentId=$parentId&Recursive=true&IncludeItemTypes=Movie,Series&Fields=$fields&Limit=400",
                        jfKey,
                    )
                    indexItems(arr, libName, byTmdb, byTitle)
                }
            } else {
                val arr = JellyfinHistoryMapper.getJsonObjectArray(
                    http,
                    "$base/Users/$jfUserId/Items?Recursive=true&IncludeItemTypes=Movie,Series&Fields=$fields&Limit=500",
                    jfKey,
                )
                indexItems(arr, "Jellyfin", byTmdb, byTitle)
            }
            JellyfinLibraryIndex(byTmdbKey = byTmdb, byTitleKey = byTitle)
        }.onFailure { err ->
            FaserfLogger.d("SeerrWallpaper", "Jellyfin library index lookup skipped: ${err.message}")
        }.getOrDefault(cachedIndex)

        if (!built.isEmpty) {
            cachedIndex = built
            cachedKey = key
            lastFetchMs = now
        }
        return built
    }

    private fun fetchViews(
        http: OkHttpClient,
        base: String,
        jfKey: String,
        jfUserId: String,
    ): List<Pair<String, String>> {
        val arr = JellyfinHistoryMapper.getJsonObjectArray(http, "$base/Users/$jfUserId/Views", jfKey) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("Id").trim()
                val name = o.optString("Name").trim()
                val coll = o.optString("CollectionType").trim().lowercase(Locale.ROOT)
                if (id.isBlank() || name.isBlank()) continue
                if (coll in setOf("music", "playlists", "books", "boxsets", "folders", "livetv")) continue
                add(id to name)
            }
        }
    }

    private fun indexItems(
        arr: JSONArray?,
        libraryName: String,
        byTmdb: MutableMap<String, JellyfinLibraryMatch>,
        byTitle: MutableMap<String, JellyfinLibraryMatch>,
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val o: JSONObject = arr.optJSONObject(i) ?: continue
            val id = o.optString("Id").trim()
            val title = o.optString("Name").trim()
            if (id.isBlank() || title.isBlank()) continue
            val type = JellyfinLibraryIndex.normalizeType(o.optString("Type"))
            val providerIds = o.optJSONObject("ProviderIds")
            val tmdbId = providerIds?.optString("Tmdb")?.toIntOrNull()?.takeIf { it > 0 }
                ?: providerIds?.optString("TMDB")?.toIntOrNull()?.takeIf { it > 0 }
            val match = JellyfinLibraryMatch(itemId = id, libraryName = libraryName, tmdbId = tmdbId, title = title)
            if (tmdbId != null) {
                byTmdb.putIfAbsent("$type:$tmdbId", match)
                byTmdb.putIfAbsent("any:$tmdbId", match)
            }
            val titleKey = JellyfinLibraryIndex.normalizeTitle(title)
            if (titleKey.isNotEmpty()) {
                byTitle.putIfAbsent("$type:$titleKey", match)
                byTitle.putIfAbsent("any:$titleKey", match)
            }
        }
    }

    fun clearCache() {
        cachedIndex = JellyfinLibraryIndex()
        cachedKey = ""
        lastFetchMs = 0L
    }
}
