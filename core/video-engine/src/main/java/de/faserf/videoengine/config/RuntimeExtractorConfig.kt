// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.config

import de.faserf.common.FaserfLogger
import de.faserf.videobridge.innertube.YouTubeClientProfile
import de.faserf.videobridge.innertube.YouTubeClientProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class InnerTubeClientProfile(
    val id: String,
    val clientName: String,
    val clientVersion: String,
    val clientHeaderId: String,
    val userAgent: String,
    val deviceMake: String = "",
    val deviceModel: String = "",
    val osName: String = "",
    val osVersion: String = "",
    val androidSdkVersion: Int = 0,
    val supportsOAuth: Boolean = false,
    val requiresPoToken: Boolean = false,
    val supportsAdaptive: Boolean = true,
    val supportsHdr: Boolean = false,
    val maxHeight: Int = 2160,
    val priority: Int = 100,
    val clientScreen: String = "WATCH",
    val referer: String = "https://www.youtube.com/",
    val origin: String = "https://www.youtube.com",
    val signatureTimestamp: Int = YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP,
    val thirdPartyEmbedUrl: String = "",
) {
    fun toContextJson(hl: String = "en", gl: String = "US", visitorData: String = ""): JSONObject =
        JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", clientName)
                put("clientVersion", clientVersion)
                put("clientScreen", clientScreen)
                put("hl", hl)
                put("gl", gl)
                if (visitorData.isNotBlank()) put("visitorData", visitorData.trim())
                if (deviceMake.isNotBlank()) put("deviceMake", deviceMake)
                if (deviceModel.isNotBlank()) put("deviceModel", deviceModel)
                if (osName.isNotBlank()) put("osName", osName)
                if (osVersion.isNotBlank()) put("osVersion", osVersion)
                if (androidSdkVersion > 0) put("androidSdkVersion", androidSdkVersion)
            })
            if (thirdPartyEmbedUrl.isNotBlank()) {
                put("thirdParty", JSONObject().put("embedUrl", thirdPartyEmbedUrl))
            }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("clientName", clientName)
        put("clientVersion", clientVersion)
        put("clientHeaderId", clientHeaderId)
        put("userAgent", userAgent)
        put("deviceMake", deviceMake)
        put("deviceModel", deviceModel)
        put("osName", osName)
        put("osVersion", osVersion)
        put("androidSdkVersion", androidSdkVersion)
        put("supportsOAuth", supportsOAuth)
        put("requiresPoToken", requiresPoToken)
        put("supportsAdaptive", supportsAdaptive)
        put("supportsHdr", supportsHdr)
        put("maxHeight", maxHeight)
        put("priority", priority)
        put("clientScreen", clientScreen)
        put("referer", referer)
        put("origin", origin)
        put("signatureTimestamp", signatureTimestamp)
        if (thirdPartyEmbedUrl.isNotBlank()) put("thirdPartyEmbedUrl", thirdPartyEmbedUrl)
    }

    companion object {
        fun fromBridgeProfile(p: YouTubeClientProfile, priority: Int = 100): InnerTubeClientProfile =
            InnerTubeClientProfile(
                id = p.id,
                clientName = p.clientName,
                clientVersion = p.clientVersion,
                clientHeaderId = p.clientId.toString(),
                userAgent = p.userAgent,
                deviceMake = p.deviceMake.orEmpty(),
                deviceModel = p.deviceModel.orEmpty(),
                osName = p.osName.orEmpty(),
                osVersion = p.osVersion.orEmpty(),
                androidSdkVersion = p.androidSdkVersion ?: 0,
                supportsOAuth = p.supportsOAuth,
                requiresPoToken = p.requiresPoToken,
                supportsAdaptive = true,
                supportsHdr = p.id in setOf("TVHTML5", "IOS", "WEB", "ANDROID", "VISIONOS"),
                maxHeight = 2160,
                priority = priority,
                clientScreen = p.clientScreen,
                referer = p.referer,
                origin = p.origin,
                signatureTimestamp = p.signatureTimestamp,
                thirdPartyEmbedUrl = p.thirdPartyEmbedUrl.orEmpty(),
            )

        fun fromJson(obj: JSONObject, fallback: InnerTubeClientProfile? = null): InnerTubeClientProfile {
            val id = obj.optString("id")
                .ifBlank { obj.optString("clientName") }
                .ifBlank { obj.optString("client_name") }
                .ifBlank { fallback?.id.orEmpty() }
            require(id.isNotBlank()) { "Client profile missing id/clientName" }
            val bridgeFallback = fallback ?: YouTubeClientProfiles.byId(id)?.let { fromBridgeProfile(it) }
            val clientName = obj.optString("clientName")
                .ifBlank { obj.optString("client_name") }
                .ifBlank { bridgeFallback?.clientName ?: id }
            val clientVersion = obj.optString("clientVersion")
                .ifBlank { obj.optString("client_version") }
                .ifBlank { bridgeFallback?.clientVersion ?: "1.0" }
            val headerId = obj.optString("clientHeaderId")
                .ifBlank { obj.optString("client_header_id") }
                .ifBlank { obj.optInt("client_id", -1).takeIf { it > 0 }?.toString().orEmpty() }
                .ifBlank { bridgeFallback?.clientHeaderId ?: "1" }
            return InnerTubeClientProfile(
                id = id,
                clientName = clientName,
                clientVersion = clientVersion,
                clientHeaderId = headerId,
                userAgent = obj.optString("userAgent")
                    .ifBlank { obj.optString("user_agent") }
                    .ifBlank { bridgeFallback?.userAgent.orEmpty() },
                deviceMake = obj.optString("deviceMake")
                    .ifBlank { obj.optString("device_make") }
                    .ifBlank { bridgeFallback?.deviceMake.orEmpty() },
                deviceModel = obj.optString("deviceModel")
                    .ifBlank { obj.optString("device_model") }
                    .ifBlank { bridgeFallback?.deviceModel.orEmpty() },
                osName = obj.optString("osName")
                    .ifBlank { obj.optString("os_name") }
                    .ifBlank { bridgeFallback?.osName.orEmpty() },
                osVersion = obj.optString("osVersion")
                    .ifBlank { obj.optString("os_version") }
                    .ifBlank { bridgeFallback?.osVersion.orEmpty() },
                androidSdkVersion = obj.optIntDual("androidSdkVersion", "android_sdk_version", bridgeFallback?.androidSdkVersion ?: 0),
                supportsOAuth = obj.optBoolDual("supportsOAuth", "supports_oauth", bridgeFallback?.supportsOAuth ?: false),
                requiresPoToken = obj.optBoolDual("requiresPoToken", "requires_po_token", bridgeFallback?.requiresPoToken ?: false),
                supportsAdaptive = obj.optBoolDual("supportsAdaptive", "supports_adaptive", bridgeFallback?.supportsAdaptive ?: true),
                supportsHdr = obj.optBoolDual("supportsHdr", "supports_hdr", bridgeFallback?.supportsHdr ?: false),
                maxHeight = obj.optIntDual("maxHeight", "max_height", bridgeFallback?.maxHeight ?: 2160),
                priority = obj.optInt("priority", bridgeFallback?.priority ?: 100),
                clientScreen = obj.optString("clientScreen")
                    .ifBlank { obj.optString("client_screen") }
                    .ifBlank { bridgeFallback?.clientScreen ?: "WATCH" },
                referer = obj.optString("referer").ifBlank { bridgeFallback?.referer ?: "https://www.youtube.com/" },
                origin = obj.optString("origin").ifBlank { bridgeFallback?.origin ?: "https://www.youtube.com" },
                signatureTimestamp = obj.optIntDual(
                    "signatureTimestamp",
                    "signature_timestamp",
                    bridgeFallback?.signatureTimestamp ?: YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP,
                ),
                thirdPartyEmbedUrl = obj.optString("thirdPartyEmbedUrl")
                    .ifBlank { obj.optString("third_party_embed_url") }
                    .ifBlank { bridgeFallback?.thirdPartyEmbedUrl.orEmpty() },
            )
        }

        private fun JSONObject.optBoolDual(camel: String, snake: String, default: Boolean): Boolean = when {
            has(camel) -> optBoolean(camel, default)
            has(snake) -> optBoolean(snake, default)
            else -> default
        }

        private fun JSONObject.optIntDual(camel: String, snake: String, default: Int): Int = when {
            has(camel) -> optInt(camel, default)
            has(snake) -> optInt(snake, default)
            else -> default
        }
    }
}

data class RuntimeExtractorConfig(
    val version: Int = 1,
    val versionLabel: String = "",
    val updatedAt: String = "",
    val innertubeBaseUrl: String = "https://www.youtube.com/youtubei/v1",
    val pipedFallbackInstances: List<String> = listOf("https://pipedapi.kavin.rocks"),
    val profiles: List<InnerTubeClientProfile> = DEFAULT_PROFILES,
    val oauthClientId: String = "",
    val oauthClientSecret: String = "",
    val sha256: String = "",
) {
    fun profileById(id: String): InnerTubeClientProfile? =
        profiles.firstOrNull { it.id.equals(id, ignoreCase = true) || it.clientName.equals(id, ignoreCase = true) }

    fun highestPriorityOAuthProfile(): InnerTubeClientProfile? =
        profiles.filter { it.supportsOAuth }
            .sortedWith(compareBy<InnerTubeClientProfile> { it.priority }.thenBy { if (it.id.equals("TVHTML5", ignoreCase = true)) 0 else 1 })
            .firstOrNull()

    fun toJsonString(): String = JSONObject().apply {
        put("version", version)
        if (versionLabel.isNotBlank()) put("versionLabel", versionLabel)
        put("updatedAt", updatedAt)
        put("innertubeBaseUrl", innertubeBaseUrl)
        put("pipedFallbackInstances", JSONArray(pipedFallbackInstances))
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
        if (oauthClientId.isNotBlank()) put("oauthClientId", oauthClientId)
        if (oauthClientSecret.isNotBlank()) put("oauthClientSecret", oauthClientSecret)
        if (sha256.isNotBlank()) put("sha256", sha256)
    }.toString()

    companion object {
        val DEFAULT_PROFILES: List<InnerTubeClientProfile> =
            YouTubeClientProfiles.all.mapIndexed { idx, p -> InnerTubeClientProfile.fromBridgeProfile(p, priority = idx + 1) }

        val DEFAULT_CONFIG: RuntimeExtractorConfig = RuntimeExtractorConfig()

        fun fromJson(raw: String): RuntimeExtractorConfig {
            val root = JSONObject(raw)
            val payloadObj = root.optJSONObject("payload")
                ?: root.optString("payload").trim().takeIf { it.startsWith("{") }?.let {
                    runCatching { JSONObject(it) }.getOrNull()
                }
            val obj = when {
                root.optJSONObject("config") != null -> root.getJSONObject("config")
                payloadObj != null -> payloadObj
                else -> root
            }
            val merged = LinkedHashMap<String, InnerTubeClientProfile>()
            parseProfileList(obj.optJSONArray("profiles") ?: root.optJSONArray("profiles")).forEach { p ->
                merged[p.id.uppercase()] = p
            }
            parseProfileList(obj.optJSONArray("clients") ?: root.optJSONArray("clients"), merged).forEach { p ->
                merged[p.id.uppercase()] = p
            }
            val parsedProfiles = merged.values.toList()
                .ifEmpty { DEFAULT_PROFILES }
                .let { list -> if (list.any { it.priority != 100 }) list.sortedBy { it.priority } else list }

            val endpoints = obj.optJSONObject("endpoints") ?: root.optJSONObject("endpoints")
            val piped = parseStringArray(
                obj.optJSONArray("pipedFallbackInstances")
                    ?: obj.optJSONArray("piped_fallback_instances")
                    ?: endpoints?.optJSONArray("piped_fallbacks")
                    ?: endpoints?.optJSONArray("pipedFallbacks"),
            ).ifEmpty { DEFAULT_CONFIG.pipedFallbackInstances }

            val rawVersion = obj.opt("version") ?: root.opt("version")
            val (verInt, verLabel) = parseVersion(rawVersion)
            val baseUrl = obj.optString("innertubeBaseUrl")
                .ifBlank { obj.optString("innertube_base_url") }
                .ifBlank { endpoints?.optString("innertube_base").orEmpty() }
                .ifBlank { endpoints?.optString("innertubeBase").orEmpty() }
                .ifBlank { DEFAULT_CONFIG.innertubeBaseUrl }
                .trimEnd('/')
            return RuntimeExtractorConfig(
                version = verInt,
                versionLabel = verLabel,
                updatedAt = obj.optString("updatedAt")
                    .ifBlank { obj.optString("updated_at") }
                    .ifBlank { root.optString("updatedAt") }
                    .ifBlank { root.optString("updated_at") },
                innertubeBaseUrl = baseUrl,
                pipedFallbackInstances = piped,
                profiles = parsedProfiles,
                oauthClientId = obj.optString("oauthClientId").ifBlank { obj.optString("oauth_client_id") },
                oauthClientSecret = obj.optString("oauthClientSecret").ifBlank { obj.optString("oauth_client_secret") },
                sha256 = root.optString("sha256").ifBlank { obj.optString("sha256") },
            )
        }

        private fun parseProfileList(
            arr: JSONArray?,
            existing: Map<String, InnerTubeClientProfile> = emptyMap(),
        ): List<InnerTubeClientProfile> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val key = entry.optString("id")
                    .ifBlank { entry.optString("clientName") }
                    .ifBlank { entry.optString("client_name") }
                    .uppercase()
                val base = existing[key]
                runCatching { InnerTubeClientProfile.fromJson(entry, fallback = base) }
                    .onSuccess { add(it) }
                    .onFailure { FaserfLogger.w("RuntimeExtractorConfig", "Skipping invalid profile entry: ${it.message}") }
            }
        }

        private fun parseStringArray(arr: JSONArray?): List<String> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val inst = arr.optString(i).trim().trimEnd('/')
                if (inst.isNotEmpty()) add(inst)
            }
        }

        private fun parseVersion(raw: Any?): Pair<Int, String> = when (raw) {
            is Number -> raw.toInt() to raw.toString()
            is String -> {
                val trimmed = raw.trim()
                val leading = trimmed.substringBefore('.').toIntOrNull() ?: 1
                leading to trimmed
            }
            else -> 1 to ""
        }
    }
}

/** Fetches, verifies (optional SHA-256), and atomically caches [RuntimeExtractorConfig] on disk. */
class RuntimeExtractorConfigStore(
    private val cacheFile: File? = null,
    private val httpClient: OkHttpClient = defaultClient,
) {
    @Volatile
    private var activeConfig: RuntimeExtractorConfig = loadCachedOrDefault()

    fun current(): RuntimeExtractorConfig = activeConfig

    private fun loadCachedOrDefault(): RuntimeExtractorConfig {
        val file = cacheFile ?: return RuntimeExtractorConfig.DEFAULT_CONFIG
        if (!file.isFile) return RuntimeExtractorConfig.DEFAULT_CONFIG
        return runCatching {
            RuntimeExtractorConfig.fromJson(file.readText(StandardCharsets.UTF_8))
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Cached extractor config unreadable; falling back to default: ${err.message}", err)
        }.getOrDefault(RuntimeExtractorConfig.DEFAULT_CONFIG)
    }

    suspend fun refresh(
        configUrl: String = "",
        mediaHubBaseUrl: String = "",
        mediaHubToken: String = "",
    ): RuntimeExtractorConfig = withContext(Dispatchers.IO) {
        val targetUrl = when {
            configUrl.isNotBlank() -> configUrl.trim()
            mediaHubBaseUrl.isNotBlank() -> "${mediaHubBaseUrl.trim().trimEnd('/')}/api/v1/video/config"
            else -> return@withContext activeConfig
        }
        val reqBuilder = Request.Builder().url(targetUrl)
        if (mediaHubToken.isNotBlank() && configUrl.isBlank()) {
            reqBuilder.header("Authorization", "Bearer $mediaHubToken")
        }
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "Extractor config fetch HTTP ${resp.code} from $targetUrl")
                    return@withContext activeConfig
                }
                val body = resp.body?.string().orEmpty()
                val headerSha = resp.header("X-Config-Sha256")?.trim().orEmpty()
                val parsed = parseAndVerify(body, expectedHeaderSha256 = headerSha) ?: return@withContext activeConfig
                writeAtomically(body)
                activeConfig = parsed
                parsed
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Extractor config refresh failed: ${err.message}", err)
        }.getOrDefault(activeConfig)
    }

    fun parseAndVerify(rawJson: String, expectedHeaderSha256: String = ""): RuntimeExtractorConfig? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            if (expectedHeaderSha256.isNotBlank() && !sha256Hex(rawJson).equals(expectedHeaderSha256.trim(), ignoreCase = true)) {
                FaserfLogger.w(TAG, "Extractor config header SHA-256 mismatch")
                return null
            }
            val fieldSha = obj.optString("sha256", "").trim()
            if (fieldSha.isNotBlank()) {
                val envelopeKey = when {
                    obj.has("payload") -> "payload"
                    obj.has("config") -> "config"
                    else -> null
                }
                if (envelopeKey != null) {
                    val innerRaw = obj.get(envelopeKey).toString()
                    if (!sha256Hex(innerRaw).equals(fieldSha, ignoreCase = true)) {
                        FaserfLogger.w(TAG, "Extractor config $envelopeKey SHA-256 mismatch")
                        return null
                    }
                    return RuntimeExtractorConfig.fromJson(rawJson)
                }
            }
            RuntimeExtractorConfig.fromJson(rawJson)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Invalid extractor config JSON: ${err.message}", err)
        }.getOrNull()
    }

    private fun writeAtomically(rawJson: String) {
        val target = cacheFile ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(rawJson, StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed writing extractor config cache: ${err.message}", err)
        }
    }

    companion object {
        private const val TAG = "RuntimeExtractorConfig"
        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }

        fun sha256Hex(input: String): String =
            MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
