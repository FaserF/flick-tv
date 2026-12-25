package de.faserf.common

import de.faserf.aitransport.DiskCoalescingAiCache
import de.faserf.aitransport.LlmJsonExtractor
import de.faserf.aitransport.OmniRouteCascadeRole
import de.faserf.aitransport.OmniRouteChatRequest
import de.faserf.aitransport.OmniRouteClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class MusicRecItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val reason: String = "",
    val mood: String = "",
    val source: String = "ai",
    val artworkUrl: String = "",
    val spotifyQuery: String = "",
    val streamUrl: String = "",
)

data class MusicRecShelf(
    val id: String,
    val title: String,
    val badge: String = "",
    val items: List<MusicRecItem>,
)

data class SmartMusicDiscovery(
    val hero: MusicRecItem?,
    val shelves: List<MusicRecShelf>,
    val source: String,
)

/**
 * 3-tier Smart Music Recommendation Engine:
 * 1) Media Hub `/api/v1/ecosystem/music/recommendations`
 * 2) Direct OmniRoute AI via [OmniRouteClient] (strict JSON, coalescing cache)
 * 3) Deterministic time-of-day mood shelves fallback
 *
 * Missing artwork is enriched via the cached iTunes Search API (600x600bb).
 */
object SmartMusicRecommendationEngine {
    val MODEL_PRESETS: List<String> = listOf("auto/fast", "auto/smart", "auto/coding")
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val THINK_UNCLOSED_REGEX = Regex("""(?s)<think>.*?(?=\{\s*"(?:shelves|title|items)")""")
    private val ARTWORK_SIZE_REGEX = Regex("""/\d+x\d+(bb|sr)\.""")
    private const val MAX_ARTWORK_CACHE = 200
    private val artworkCache = ConcurrentHashMap<String, String>()

    private val aiHttp = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 18_000)

    private val artworkHttp = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 2_500, readTimeoutMs = 3_500)

    @Volatile
    private var aiCache: DiskCoalescingAiCache = DiskCoalescingAiCache(
        defaultTtlSeconds = 6 * 3600L,
        maxEntries = 64,
    )

    @Volatile
    private var omniClient: OmniRouteClient = OmniRouteClient(httpClient = aiHttp, cache = aiCache)

    fun configureAiCache(filesDir: File) {
        val disk = DiskCoalescingAiCache(
            cacheFile = File(filesDir, "smart_music_ai_cache_v1.json"),
            defaultTtlSeconds = 6 * 3600L,
            maxEntries = 64,
        )
        aiCache = disk
        omniClient = OmniRouteClient(httpClient = aiHttp, cache = disk)
    }

    suspend fun fetchRecommendations(
        cfg: FaserfRuntimeConfig,
        mood: String = "",
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): SmartMusicDiscovery = withContext(Dispatchers.IO) {
        val activeMood = mood.trim().ifBlank { moodForHour(hourOfDay) }
        val fromHub = fetchFromMediaHub(cfg, activeMood)
        if (fromHub != null && fromHub.shelves.any { it.items.isNotEmpty() }) {
            return@withContext enrichDiscovery(fromHub)
        }
        val fromAi = fetchFromOmniRoute(cfg, activeMood, hourOfDay)
        if (fromAi != null && fromAi.shelves.any { it.items.isNotEmpty() }) {
            return@withContext enrichDiscovery(fromAi)
        }
        enrichDiscovery(buildTimeOfDayFallback(hourOfDay, mood))
    }

    suspend fun generateAiPlaylist(
        cfg: FaserfRuntimeConfig,
        moodOrPrompt: String,
        limit: Int = 10,
    ): MusicRecShelf = withContext(Dispatchers.IO) {
        val safeLimit = limit.coerceIn(3, 25)
        val prompt = moodOrPrompt.trim().ifBlank { moodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }

        fetchPlaylistFromMediaHub(cfg, prompt, safeLimit)?.let { return@withContext it.copy(items = enrichItems(it.items)) }
        fetchPlaylistFromOmniRoute(cfg, prompt, safeLimit)?.let { return@withContext it.copy(items = enrichItems(it.items)) }

        val fallback = buildTimeOfDayFallback(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), prompt)
        val items = fallback.shelves.flatMap { it.items }.distinctBy { it.id }.take(safeLimit)
        MusicRecShelf("ai_playlist_${slug(prompt)}", "AI Mix · $prompt", "Curated", enrichItems(items))
    }

    suspend fun syncOmniRouteToMediaHub(cfg: FaserfRuntimeConfig): Boolean = withContext(Dispatchers.IO) {
        val hub = cfg.mediaHubUrl.trimEnd('/')
        val omni = cfg.omniRouteUrl.trimEnd('/')
        if (hub.isBlank() || omni.isBlank()) return@withContext false
        val body = JSONObject()
            .put("omniroute_url", omni)
            .put("omniroute_api_key", cfg.omniRouteApiKey.trim())
            .put("omniroute_model", cfg.omniRouteModel.trim().ifBlank { "auto/fast" })
            .toString()
            .toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$hub/api/v1/ecosystem/ai-config").post(body).applyMediaHubAuth(cfg.mediaHubToken).build()
        runCatching { aiHttp.newCall(req).execute().use { it.isSuccessful } }
            .onFailure { FaserfLogger.i("SmartMusic", "syncOmniRouteToMediaHub failed: ${it.message}") }
            .getOrDefault(false)
    }

    fun moodForHour(hourOfDay: Int): String = when (Math.floorMod(hourOfDay, 24)) {
        in 5..11 -> "Morning Focus"
        in 12..17 -> "Afternoon Flow"
        in 18..21 -> "Evening Chill"
        else -> "Late Night Synth"
    }

    fun upgradeItunesArtworkUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (ARTWORK_SIZE_REGEX.containsMatchIn(trimmed)) {
            ARTWORK_SIZE_REGEX.replace(trimmed) { "/600x600${it.groupValues[1]}." }
        } else {
            trimmed.replace("100x100bb", "600x600bb")
        }
    }

    fun parseMediaHubResponse(raw: String): SmartMusicDiscovery? = runCatching {
        val root = JSONObject(raw)
        if (root.has("ok") && !root.optBoolean("ok", true)) return null
        val shelves = parseShelvesArray(root.optJSONArray("shelves"), "media_hub")
        if (shelves.isEmpty()) return null
        val hero = root.optJSONObject("hero")?.let { parseItem(it, "media_hub", "") }
            ?: shelves.firstNotNullOfOrNull { it.items.firstOrNull() }
        SmartMusicDiscovery(hero, shelves, root.optString("source", "media_hub").ifBlank { "media_hub" })
    }.getOrNull()

    fun parseOmniRouteJson(raw: String, fallbackMood: String = "", hourOfDay: Int = 12): SmartMusicDiscovery? = runCatching {
        val activeMood = fallbackMood.trim().ifBlank { moodForHour(hourOfDay) }
        val payload = extractJsonPayload(unwrapOpenAiContent(raw)) ?: return null
        if (payload.startsWith("[")) {
            val items = parseItemsArray(JSONArray(payload), "omniroute", activeMood)
            if (items.isEmpty()) return null
            return SmartMusicDiscovery(items.first(), buildThreeShelvesFromItems(items, activeMood), "omniroute")
        }
        val obj = JSONObject(payload)
        val shelves = parseShelvesArray(obj.optJSONArray("shelves"), "omniroute").ifEmpty {
            val flat = parseItemsArray(obj.optJSONArray("items") ?: obj.optJSONArray("tracks"), "omniroute", activeMood)
            if (flat.isEmpty()) emptyList() else buildThreeShelvesFromItems(flat, activeMood)
        }
        if (shelves.isEmpty()) return null
        val hero = obj.optJSONObject("hero")?.let { parseItem(it, "omniroute", activeMood) }
            ?: shelves.firstNotNullOfOrNull { it.items.firstOrNull() }
        SmartMusicDiscovery(hero, shelves, "omniroute")
    }.getOrNull()

    fun parseOmniRoutePlaylistJson(raw: String, moodOrPrompt: String, limit: Int = 10): MusicRecShelf? = runCatching {
        val payload = extractJsonPayload(unwrapOpenAiContent(raw)) ?: return null
        if (payload.startsWith("[")) {
            val items = parseItemsArray(JSONArray(payload), "omniroute", moodOrPrompt).take(limit)
            return if (items.isEmpty()) null else MusicRecShelf("ai_playlist_${slug(moodOrPrompt)}", "AI Mix · $moodOrPrompt", "OmniRoute AI", items)
        }
        val obj = JSONObject(payload)
        val items = parseItemsArray(obj.optJSONArray("items") ?: obj.optJSONArray("tracks"), "omniroute", moodOrPrompt).take(limit)
        if (items.isEmpty()) return null
        MusicRecShelf(
            id = obj.optString("id").trim().ifBlank { "ai_playlist_${slug(moodOrPrompt)}" },
            title = obj.optString("title").trim().ifBlank { "AI Mix · $moodOrPrompt" },
            badge = obj.optString("badge").trim().ifBlank { "OmniRoute AI" },
            items = items,
        )
    }.getOrNull()

    fun buildTimeOfDayFallback(hourOfDay: Int, mood: String = ""): SmartMusicDiscovery =
        SmartMusicFallbackCatalog.build(hourOfDay, mood)

    private fun fetchFromMediaHub(cfg: FaserfRuntimeConfig, mood: String): SmartMusicDiscovery? {
        val hub = cfg.mediaHubUrl.trimEnd('/')
        if (hub.isBlank()) return null
        val encodedMood = URLEncoder.encode(mood, "UTF-8")
        val req = Request.Builder().url("$hub/api/v1/ecosystem/music/recommendations?mood=$encodedMood&limit=12").applyMediaHubAuth(cfg.mediaHubToken).build()
        return runCatching { aiHttp.newCall(req).execute().use { if (!it.isSuccessful) null else parseMediaHubResponse(it.body?.string().orEmpty()) } }.getOrNull()
    }

    private fun fetchPlaylistFromMediaHub(cfg: FaserfRuntimeConfig, prompt: String, limit: Int): MusicRecShelf? {
        val hub = cfg.mediaHubUrl.trimEnd('/')
        if (hub.isBlank()) return null
        val body = JSONObject().put("mood", prompt).put("prompt", prompt).put("limit", limit).toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$hub/api/v1/ecosystem/music/ai-playlist").post(body).applyMediaHubAuth(cfg.mediaHubToken).build()
        return runCatching {
            aiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.has("ok") && !obj.optBoolean("ok", true)) return@use null
                val items = parseItemsArray(obj.optJSONArray("items"), "media_hub", prompt)
                if (items.isEmpty()) null else MusicRecShelf("hub_playlist_${slug(prompt)}", obj.optString("title").ifBlank { "AI Mix · $prompt" }, obj.optString("badge").ifBlank { "Media Hub AI" }, items)
            }
        }.getOrNull()
    }

    private fun fetchFromOmniRoute(cfg: FaserfRuntimeConfig, mood: String, hourOfDay: Int): SmartMusicDiscovery? {
        val system = "No markdown fences, no <think> blocks, concise <=6-word reasons. Return ONLY valid JSON matching {\"shelves\":[{\"id\":\"\",\"title\":\"\",\"badge\":\"\",\"items\":[{\"id\":\"\",\"title\":\"\",\"artist\":\"\",\"album\":\"\",\"reason\":\"\",\"mood\":\"\",\"spotify_query\":\"\"}]}]} with 3 shelves: 'For You · AI Picks', 'Spotify Discovery Mix', and '$mood' (4 tracks each)."
        val body = callOmniRoute(cfg, system, "Hour: $hourOfDay:00. Mood: $mood. Pick vibrant real songs with concise reasons.") ?: return null
        val parsed = parseOmniRouteJson(body, mood, hourOfDay)
        if (parsed == null) FaserfLogger.i("SmartMusic", "OmniRoute recommendations JSON parse failed (len=${body.length}); using fallback")
        return parsed
    }

    private fun fetchPlaylistFromOmniRoute(cfg: FaserfRuntimeConfig, prompt: String, limit: Int): MusicRecShelf? {
        val system = "Return ONLY strict JSON: {\"title\":\"...\",\"badge\":\"OmniRoute AI\",\"items\":[{\"id\":\"\",\"title\":\"\",\"artist\":\"\",\"album\":\"\",\"reason\":\"\",\"mood\":\"\",\"spotify_query\":\"\"}]} with $limit real songs."
        val body = callOmniRoute(cfg, system, "Create a playlist for: $prompt") ?: return null
        return parseOmniRoutePlaylistJson(body, prompt, limit)
    }

    private fun callOmniRoute(cfg: FaserfRuntimeConfig, systemPrompt: String, userPrompt: String): String? {
        val base = cfg.omniRouteUrl.trimEnd('/')
        if (base.isBlank()) return null
        val model = cfg.omniRouteModel.trim().ifBlank { "auto/fast" }
        val request = OmniRouteChatRequest(
            endpointUrl = base,
            apiKey = cfg.omniRouteApiKey.trim().ifBlank { null },
            role = OmniRouteCascadeRole.FAST,
            modelOverride = listOf(model),
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            temperature = 0.7,
            maxTokens = 2048,
            sessionSource = "smart_music",
            stripThinkTags = true,
            cacheTtlSeconds = 6 * 3600L,
        )
        return runCatching {
            omniClient.completeBlocking(request).content
        }.onFailure { err ->
            FaserfLogger.w("SmartMusic", "OmniRoute request failed for $model: ${err.message}", err)
        }.getOrNull()
    }

    private fun enrichDiscovery(discovery: SmartMusicDiscovery): SmartMusicDiscovery {
        var online = true
        val shelves = discovery.shelves.map { shelf ->
            val (updated, stillOnline) = enrichItemsWithState(shelf.items, online)
            online = stillOnline
            shelf.copy(items = updated)
        }
        val hero = discovery.hero?.let { h -> shelves.asSequence().flatMap { it.items }.firstOrNull { it.id == h.id } ?: h }
            ?: shelves.firstOrNull()?.items?.firstOrNull()
        return discovery.copy(hero = hero, shelves = shelves)
    }

    private fun enrichItems(items: List<MusicRecItem>): List<MusicRecItem> = enrichItemsWithState(items, true).first

    private fun enrichItemsWithState(items: List<MusicRecItem>, startOnline: Boolean): Pair<List<MusicRecItem>, Boolean> {
        var online = startOnline
        val out = items.map { item ->
            if (item.artworkUrl.isNotBlank() || !online) item
            else {
                val fetched = fetchItunesArtwork(item.artist, item.title)
                if (fetched == null) online = false
                if (!fetched.isNullOrBlank()) item.copy(artworkUrl = fetched) else item
            }
        }
        return out to online
    }

    private fun fetchItunesArtwork(artist: String, title: String): String? {
        val query = "$artist $title".trim()
        if (query.isBlank()) return ""
        val key = query.lowercase(Locale.ROOT)
        artworkCache[key]?.let { return it }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder().url("https://itunes.apple.com/search?term=$encoded&entity=song&limit=1").build()
        return runCatching {
            artworkHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: JSONArray()
                val upgraded = upgradeItunesArtworkUrl(results.optJSONObject(0)?.optString("artworkUrl100").orEmpty())
                if (artworkCache.size >= MAX_ARTWORK_CACHE) artworkCache.clear()
                artworkCache[key] = upgraded
                upgraded
            }
        }.getOrNull()
    }

    private fun parseShelvesArray(arr: JSONArray?, defaultSource: String): List<MusicRecShelf> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val title = s.optString("title").trim().ifBlank { "Picks ${i + 1}" }
            val items = parseItemsArray(s.optJSONArray("items"), defaultSource, title)
            if (items.isNotEmpty()) add(MusicRecShelf(s.optString("id").trim().ifBlank { slug(title) }, title, s.optString("badge").trim(), items))
        }
    }

    private fun parseItemsArray(arr: JSONArray?, defaultSource: String, fallbackMood: String): List<MusicRecItem> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { parseItem(it, defaultSource, fallbackMood)?.let(::add) }
    }

    private fun parseItem(obj: JSONObject, defaultSource: String, fallbackMood: String): MusicRecItem? {
        val title = obj.optString("title").trim()
        val artist = obj.optString("artist").trim()
        if (title.isBlank() || artist.isBlank()) return null
        val query = obj.optString("spotify_query").ifBlank { obj.optString("spotify_uri") }.trim().ifBlank { "$artist $title" }
        val art = obj.optString("artwork_url").ifBlank { obj.optString("artworkUrl") }.trim()
        val stream = obj.optString("stream_url").ifBlank { obj.optString("streamUrl") }.trim()
        return MusicRecItem(
            id = obj.optString("id").trim().ifBlank { slug("$artist-$title") },
            title = title, artist = artist, album = obj.optString("album").trim(), reason = obj.optString("reason").trim(),
            mood = obj.optString("mood").trim().ifBlank { fallbackMood }, source = obj.optString("source").trim().ifBlank { defaultSource },
            artworkUrl = upgradeItunesArtworkUrl(art), spotifyQuery = query, streamUrl = stream,
        )
    }

    private fun buildThreeShelvesFromItems(items: List<MusicRecItem>, mood: String): List<MusicRecShelf> {
        val chunk = (items.size / 3).coerceAtLeast(1)
        return listOf(
            MusicRecShelf("for_you_ai", "For You · AI Picks", "OmniRoute AI", items.take(chunk)),
            MusicRecShelf("spotify_discovery", "Spotify Discovery Mix", "Discovery", items.drop(chunk).take(chunk).ifEmpty { items }),
            MusicRecShelf("mood_${slug(mood)}", mood, "Time of Day", items.drop(chunk * 2).ifEmpty { items }),
        )
    }

    private fun unwrapOpenAiContent(raw: String): String = runCatching {
        LlmJsonExtractor.extractContentFromResponseJson(raw, stripThinking = true).ifBlank { raw }
    }.getOrDefault(raw)

    private fun extractJsonPayload(text: String): String? {
        val candidate = if (text.contains("<think>", ignoreCase = true) && !text.contains("</think>", ignoreCase = true)) {
            THINK_UNCLOSED_REGEX.replace(text, "")
        } else {
            text
        }
        return LlmJsonExtractor.extractBalancedJson(candidate)
    }

    private fun slug(raw: String): String = raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "mix" }

    private fun Request.Builder.applyMediaHubAuth(token: String): Request.Builder = apply {
        token.trim().takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
    }
}
