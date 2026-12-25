// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.os.Build
import app.flick.tv.apps.AppEntry
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.pixelai.AiSummaryRequest
import de.faserf.pixelai.GenAiTaskKind
import de.faserf.pixelai.InferenceBudget
import de.faserf.pixelai.PixelAiCoreRuntime
import de.faserf.pixelai.TensorG5HardwareProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class CachedAppCategory(
    val category: PhoneAppCategory,
    val versionCode: Long,
)

/**
 * Optional, non-blocking OmniRoute AI categorizer for apps still classified as `OTHER`.
 * - Sends only `(packageName, label, system)` metadata — never private user data.
 * - Persists results atomically in `app_categories_ai_v1.json` keyed by `versionCode`.
 * - Never blocks drawer open; emits updates through [overrides].
 */
object PhoneAppAiCategorizer {
    private const val CACHE_FILE = "app_categories_ai_v1.json"
    private const val MAX_BATCH_SIZE = 40
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val FENCE_REGEX = Regex("""(?s)```(?:json)?\s*(.*?)\s*```""")
    private val THINK_CLOSED_REGEX = Regex("""(?s)<think>.*?</think>""")
    private val THINK_LEADING_REGEX = Regex("""(?s)<think>.*?(?=\{)""")

    private val httpClient by lazy {
        FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000, callTimeoutMs = 8_000)
    }
    private val refreshMutex = Mutex()
    private val _overrides = MutableStateFlow<Map<String, PhoneAppCategory>>(emptyMap())
    val overrides: StateFlow<Map<String, PhoneAppCategory>> = _overrides.asStateFlow()

    @Volatile private var cacheLoaded = false
    @Volatile private var cacheEntries: Map<String, CachedAppCategory> = emptyMap()

    private val ALLOWED_CATEGORY_NAMES: List<String> =
        PhoneAppCategory.entries.filter { it != PhoneAppCategory.ALL }.map { it.name }

    /** Loads cached AI categories into [overrides] on IO without making any network call. */
    suspend fun loadCache(context: Context): Map<String, PhoneAppCategory> = withContext(Dispatchers.IO) {
        if (!cacheLoaded) {
            cacheEntries = readCacheFile(File(context.filesDir, CACHE_FILE))
            cacheLoaded = true
            _overrides.value = cacheEntries.mapValues { it.value.category }
        }
        _overrides.value
    }

    /**
     * Classifies up to [MAX_BATCH_SIZE] uncategorized (`OTHER`) apps whose cache entry is
     * missing or whose `versionCode` changed since the last classification.
     */
    suspend fun refreshIfNeeded(
        context: Context,
        apps: List<AppEntry>,
        resolvedWithoutAi: Map<String, PhoneAppCategory>,
        enabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        loadCache(context)
        if (!enabled) return@withContext
        val ecoCfg = runCatching { EcosystemConfigStore.get(context).current }.getOrNull() ?: return@withContext
        val baseUrl = ecoCfg.omniRouteUrl.trimEnd('/')
        if (baseUrl.isBlank()) return@withContext
        if (!refreshMutex.tryLock()) return@withContext
        try {
            val candidates = apps
                .distinctBy { it.packageName }
                .filter { (resolvedWithoutAi[it.packageName] ?: PhoneAppCategory.OTHER) == PhoneAppCategory.OTHER }
            if (candidates.isEmpty()) return@withContext

            val versionByPkg = HashMap<String, Long>(candidates.size)
            for (app in candidates) {
                versionByPkg[app.packageName] = readVersionCode(context, app.packageName)
            }

            // Drop stale cache entries whose installed versionCode has changed.
            val currentCache = cacheEntries.toMutableMap()
            var dirty = false
            val toClassify = ArrayList<AppEntry>()
            for (app in candidates) {
                val installedVersion = versionByPkg[app.packageName] ?: -1L
                val existing = currentCache[app.packageName]
                if (existing != null && existing.versionCode == installedVersion) {
                    continue
                }
                if (existing != null) {
                    currentCache.remove(app.packageName)
                    dirty = true
                }
                if (toClassify.size < MAX_BATCH_SIZE) {
                    toClassify.add(app)
                }
            }

            if (dirty) {
                cacheEntries = currentCache
                _overrides.value = currentCache.mapValues { it.value.category }
            }
            if (toClassify.isEmpty()) {
                if (dirty) writeCacheFile(File(context.filesDir, CACHE_FILE), currentCache)
                return@withContext
            }

            val raw = tryOnDeviceClassify(context, toClassify)
                ?: callOmniRoute(baseUrl, ecoCfg.omniRouteApiKey.trim(), toClassify)
                ?: return@withContext
            val allowedPkgs = toClassify.mapTo(HashSet(toClassify.size)) { it.packageName }
            val parsed = parseAiCategoryResponse(raw, allowedPkgs)
            if (parsed.isEmpty()) return@withContext

            for ((pkg, cat) in parsed) {
                currentCache[pkg] = CachedAppCategory(category = cat, versionCode = versionByPkg[pkg] ?: -1L)
            }
            cacheEntries = currentCache
            _overrides.value = currentCache.mapValues { it.value.category }
            writeCacheFile(File(context.filesDir, CACHE_FILE), currentCache)
        } finally {
            refreshMutex.unlock()
        }
    }

    /** Filters cached entries keeping only those matching the currently installed `versionCode`. */
    fun filterValidOverrides(
        cache: Map<String, CachedAppCategory>,
        currentVersions: Map<String, Long>,
    ): Map<String, PhoneAppCategory> {
        val valid = HashMap<String, PhoneAppCategory>()
        for ((pkg, entry) in cache) {
            val installed = currentVersions[pkg] ?: continue
            if (installed >= 0L && entry.versionCode == installed && entry.category != PhoneAppCategory.ALL) {
                valid[pkg] = entry.category
            }
        }
        return valid
    }

    /**
     * Parses an OpenAI-compatible or raw JSON mapping of `{"package.name": "CATEGORY_NAME"}`.
     * Strips optional `<think>...</think>` blocks and markdown code fences, validates every key
     * against [allowedPackages] and every category strictly against [PhoneAppCategory].
     * Never throws.
     */
    fun parseAiCategoryResponse(
        rawJson: String,
        allowedPackages: Set<String>,
    ): Map<String, PhoneAppCategory> {
        if (rawJson.isBlank() || allowedPackages.isEmpty()) return emptyMap()
        val unwrapped = unwrapChatCompletionContent(rawJson)
        val cleaned = extractJsonObject(stripThinkingAndFences(unwrapped)) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(cleaned)
            val result = LinkedHashMap<String, PhoneAppCategory>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                if (pkg !in allowedPackages) continue
                val catRaw = obj.optString(pkg, "").trim().uppercase(Locale.US)
                val cat = PhoneAppCategory.entries.firstOrNull {
                    it != PhoneAppCategory.ALL && it.name == catRaw
                } ?: continue
                result[pkg] = cat
            }
            result
        }.getOrDefault(emptyMap())
    }

    internal fun readCacheJson(raw: String): Map<String, CachedAppCategory> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val map = HashMap<String, CachedAppCategory>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val obj = root.optJSONObject(pkg) ?: continue
                val catName = obj.optString("c", "").trim().uppercase(Locale.US)
                val cat = PhoneAppCategory.entries.firstOrNull {
                    it != PhoneAppCategory.ALL && it.name == catName
                } ?: continue
                val ver = obj.optLong("v", -1L)
                map[pkg] = CachedAppCategory(category = cat, versionCode = ver)
            }
            map
        }.getOrDefault(emptyMap())
    }

    internal fun encodeCacheJson(entries: Map<String, CachedAppCategory>): String {
        val root = JSONObject()
        for ((pkg, entry) in entries) {
            root.put(pkg, JSONObject().put("c", entry.category.name).put("v", entry.versionCode))
        }
        return root.toString()
    }

    private suspend fun tryOnDeviceClassify(context: Context, batch: List<AppEntry>): String? {
        val profile = runCatching { TensorG5HardwareProfile.probe(context) }.getOrNull() ?: return null
        if (profile.budget == InferenceBudget.CLOUD_OR_HEURISTIC_ONLY) return null
        val runtime = PixelAiCoreRuntime(context)
        if (!runtime.hasOnDeviceAccelerator()) return null
        val lines = batch.map { "${it.packageName}=${it.name.take(32)}" }
        val prompt = "Classify apps into [${ALLOWED_CATEGORY_NAMES.joinToString(",")}]. Return flat JSON object only."
        return runtime.generateOnDevice(AiSummaryRequest(prompt, lines), GenAiTaskKind.PROMPT)
            .getOrNull()?.first
    }

    private fun callOmniRoute(baseUrl: String, apiKey: String, batch: List<AppEntry>): String? {
        val appsArray = JSONArray()
        for (app in batch) {
            appsArray.put(
                JSONObject()
                    .put("p", app.packageName)
                    .put("l", app.name.take(48))
                    .put("s", app.system),
            )
        }
        val categoriesList = ALLOWED_CATEGORY_NAMES.joinToString(",")
        val systemPrompt =
            "Classify Android apps into exactly one category from: [$categoriesList]. " +
                "Return ONLY a flat JSON object mapping package name to category name. No markdown, no explanations."
        val userPrompt = appsArray.toString()

        val payload = JSONObject()
            .put("model", "auto/fast")
            .put("temperature", 0.1)
            .put("max_tokens", 450)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt)),
            )
            .toString()
            .toRequestBody(JSON_MEDIA)

        val reqBuilder = Request.Builder().url("$baseUrl/chat/completions").post(payload)
        if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer $apiKey")
        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w("PhoneAppAiCategorizer", "OmniRoute returned HTTP ${resp.code}")
                    null
                } else {
                    resp.body?.string()
                }
            }
        }.onFailure { err ->
            FaserfLogger.w("PhoneAppAiCategorizer", "OmniRoute classification request failed: ${err.message}")
        }.getOrNull()
    }

    private fun unwrapChatCompletionContent(raw: String): String = runCatching {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return@runCatching trimmed
        val root = JSONObject(trimmed)
        val choices = root.optJSONArray("choices") ?: return@runCatching trimmed
        val first = choices.optJSONObject(0) ?: return@runCatching trimmed
        first.optJSONObject("message")?.optString("content", trimmed) ?: trimmed
    }.getOrDefault(raw)

    private fun stripThinkingAndFences(raw: String): String {
        val noThink = THINK_CLOSED_REGEX.replace(raw, "")
            .let { THINK_LEADING_REGEX.replace(it, "") }
            .trim()
        return FENCE_REGEX.find(noThink)?.groupValues?.getOrNull(1)?.trim() ?: noThink
    }

    private fun extractJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private fun readVersionCode(context: Context, packageName: String): Long = runCatching {
        val info = context.packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }.getOrDefault(-1L)

    private fun readCacheFile(file: File): Map<String, CachedAppCategory> {
        if (!file.exists()) return emptyMap()
        return runCatching { readCacheJson(file.readText(Charsets.UTF_8)) }
            .onFailure { FaserfLogger.w("PhoneAppAiCategorizer", "Cache read failed", it) }
            .getOrDefault(emptyMap())
    }

    private fun writeCacheFile(file: File, entries: Map<String, CachedAppCategory>) {
        runCatching {
            val encoded = encodeCacheJson(entries)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { FaserfLogger.w("PhoneAppAiCategorizer", "Cache write failed", it) }
    }
}
