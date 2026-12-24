// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.config

import de.faserf.common.FaserfLogger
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
) {
    fun toContextJson(hl: String = "en", gl: String = "US"): JSONObject = JSONObject().apply {
        put("client", JSONObject().apply {
            put("clientName", clientName)
            put("clientVersion", clientVersion)
            put("hl", hl)
            put("gl", gl)
            if (deviceMake.isNotBlank()) put("deviceMake", deviceMake)
            if (deviceModel.isNotBlank()) put("deviceModel", deviceModel)
            if (osName.isNotBlank()) put("osName", osName)
            if (osVersion.isNotBlank()) put("osVersion", osVersion)
            if (androidSdkVersion > 0) put("androidSdkVersion", androidSdkVersion)
        })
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
    }

    companion object {
        fun fromJson(obj: JSONObject): InnerTubeClientProfile = InnerTubeClientProfile(
            id = obj.getString("id"),
            clientName = obj.getString("clientName"),
            clientVersion = obj.getString("clientVersion"),
            clientHeaderId = obj.optString("clientHeaderId", "1"),
            userAgent = obj.optString("userAgent", ""),
            deviceMake = obj.optString("deviceMake", ""),
            deviceModel = obj.optString("deviceModel", ""),
            osName = obj.optString("osName", ""),
            osVersion = obj.optString("osVersion", ""),
            androidSdkVersion = obj.optInt("androidSdkVersion", 0),
            supportsOAuth = obj.optBoolean("supportsOAuth", false),
        )
    }
}

data class RuntimeExtractorConfig(
    val version: Int = 1,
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

    fun toJsonString(): String = JSONObject().apply {
        put("version", version)
        put("updatedAt", updatedAt)
        put("innertubeBaseUrl", innertubeBaseUrl)
        put("pipedFallbackInstances", JSONArray(pipedFallbackInstances))
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
        if (oauthClientId.isNotBlank()) put("oauthClientId", oauthClientId)
        if (oauthClientSecret.isNotBlank()) put("oauthClientSecret", oauthClientSecret)
        if (sha256.isNotBlank()) put("sha256", sha256)
    }.toString()

    companion object {
        val DEFAULT_PROFILES: List<InnerTubeClientProfile> = listOf(
            InnerTubeClientProfile(
                id = "TVHTML5",
                clientName = "TVHTML5",
                clientVersion = "7.20250401.00.00",
                clientHeaderId = "7",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                supportsOAuth = true,
            ),
            InnerTubeClientProfile(
                id = "IOS",
                clientName = "IOS",
                clientVersion = "20.10.4",
                clientHeaderId = "5",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3 like Mac OS X)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.0.22D63",
            ),
            InnerTubeClientProfile(
                id = "ANDROID_VR",
                clientName = "ANDROID_VR",
                clientVersion = "1.61.48",
                clientHeaderId = "28",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                androidSdkVersion = 32,
            ),
            InnerTubeClientProfile(
                id = "WEB_REMIX",
                clientName = "WEB_REMIX",
                clientVersion = "1.20250401.01.00",
                clientHeaderId = "67",
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
            ),
            InnerTubeClientProfile(
                id = "WEB",
                clientName = "WEB",
                clientVersion = "2.20250401.01.00",
                clientHeaderId = "1",
                userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
            ),
        )

        val DEFAULT_CONFIG: RuntimeExtractorConfig = RuntimeExtractorConfig()

        fun fromJson(raw: String): RuntimeExtractorConfig {
            val obj = JSONObject(raw)
            val profilesArr = obj.optJSONArray("profiles")
            val parsedProfiles = buildList {
                if (profilesArr != null) {
                    for (i in 0 until profilesArr.length()) {
                        val entry = profilesArr.optJSONObject(i) ?: continue
                        add(InnerTubeClientProfile.fromJson(entry))
                    }
                }
            }.ifEmpty { DEFAULT_PROFILES }
            val pipedArr = obj.optJSONArray("pipedFallbackInstances")
            val piped = buildList {
                if (pipedArr != null) {
                    for (i in 0 until pipedArr.length()) {
                        val inst = pipedArr.optString(i).trim().trimEnd('/')
                        if (inst.isNotEmpty()) add(inst)
                    }
                }
            }.ifEmpty { DEFAULT_CONFIG.pipedFallbackInstances }
            return RuntimeExtractorConfig(
                version = obj.optInt("version", 1),
                updatedAt = obj.optString("updatedAt", ""),
                innertubeBaseUrl = obj.optString("innertubeBaseUrl", DEFAULT_CONFIG.innertubeBaseUrl).trimEnd('/'),
                pipedFallbackInstances = piped,
                profiles = parsedProfiles,
                oauthClientId = obj.optString("oauthClientId", ""),
                oauthClientSecret = obj.optString("oauthClientSecret", ""),
                sha256 = obj.optString("sha256", ""),
            )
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
            val text = file.readText(StandardCharsets.UTF_8)
            RuntimeExtractorConfig.fromJson(text)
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
                val parsed = parseAndVerify(body, expectedHeaderSha256 = headerSha)
                    ?: return@withContext activeConfig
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
            if (expectedHeaderSha256.isNotBlank()) {
                val actual = sha256Hex(rawJson)
                if (!actual.equals(expectedHeaderSha256.trim(), ignoreCase = true)) {
                    FaserfLogger.w(TAG, "Extractor config header SHA-256 mismatch")
                    return null
                }
            }
            val fieldSha = obj.optString("sha256", "").trim()
            if (fieldSha.isNotBlank() && obj.has("payload")) {
                val payloadRaw = obj.get("payload").toString()
                val actualPayloadSha = sha256Hex(payloadRaw)
                if (!actualPayloadSha.equals(fieldSha, ignoreCase = true)) {
                    FaserfLogger.w(TAG, "Extractor config payload SHA-256 mismatch")
                    return null
                }
                return RuntimeExtractorConfig.fromJson(payloadRaw)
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
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
        }

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(input.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
