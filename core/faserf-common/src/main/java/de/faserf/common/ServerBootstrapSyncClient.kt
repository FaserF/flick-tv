// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Result of applying a server `/api/v1/client-bootstrap` payload to [FaserfRuntimeConfig]. */
data class BootstrapApplyResult(
    val config: FaserfRuntimeConfig,
    val appliedPreset: String,
    val appliedKeys: List<String>,
    val skippedOverrideKeys: List<String>,
)

/**
 * Fetches and merges non-secret central defaults from `GET <serverUrl>/api/v1/client-bootstrap`.
 * Explicit local user overrides tracked in [FaserfRuntimeConfig.localOverrideKeysJson] are
 * preserved unless `force = true`.
 */
object ServerBootstrapSyncClient {
    const val BOOTSTRAP_PATH = "/api/v1/client-bootstrap"

    fun parseOverrideKeys(rawJson: String): Set<String> {
        if (rawJson.isBlank()) return emptySet()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildSet {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun encodeOverrideKeys(keys: Set<String>): String =
        JSONArray(keys.filter { it.isNotBlank() }.sorted()).toString()

    fun addOverrideKeys(rawJson: String, vararg newKeys: String): String {
        val merged = parseOverrideKeys(rawJson) + newKeys.map { it.trim() }.filter { it.isNotEmpty() }
        return encodeOverrideKeys(merged)
    }

    /**
     * Pure merge function applying server preset, non-secret `client_defaults`, and
     * `smarthome_entities` onto [current] while honoring local overrides unless [force] is true.
     */
    fun applyServerBootstrap(
        current: FaserfRuntimeConfig,
        bootstrapJson: JSONObject,
        isTv: Boolean,
        force: Boolean = false,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): BootstrapApplyResult {
        val overrides = if (force) emptySet() else parseOverrideKeys(current.localOverrideKeysJson)
        val skipped = mutableListOf<String>()
        val applied = mutableListOf<String>()

        var working = current
        val presetId = bootstrapJson.optString("preset").trim()
        if (presetId.isNotBlank()) {
            if ("active_preset" in overrides) {
                skipped.add("active_preset")
            } else {
                val presetCfg = LauncherPresetEngine.applyPreset(
                    current = working,
                    preset = LauncherPreset.fromId(presetId),
                    isTv = isTv,
                    preserveConnections = true,
                )
                // Preserve explicitly overridden local fields even when applying a server preset
                working = if (overrides.isEmpty()) {
                    presetCfg
                } else {
                    val restore = JSONObject()
                    for (key in overrides) {
                        if (isSecretKey(key)) continue
                        val existing = EcosystemConfigKeys.getValue(current, key)
                        if (existing != null) restore.put(key, existing)
                    }
                    if (restore.length() > 0) FaserfRuntimeConfig.applyJsonPatch(presetCfg, restore) else presetCfg
                }
                applied.add("active_preset")
            }
        }
        var next = working

        val clientDefaults = bootstrapJson.optJSONObject("client_defaults")
        val mergedPatch = JSONObject()
        fun collectPatch(src: JSONObject?) {
            if (src == null) return
            val keys = src.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (isSecretKey(key)) continue
                if (key in overrides) {
                    skipped.add(key)
                    continue
                }
                mergedPatch.put(key, src.get(key))
                applied.add(key)
            }
        }

        if (clientDefaults != null) {
            collectPatch(clientDefaults.optJSONObject("common"))
            collectPatch(clientDefaults.optJSONObject(if (isTv) "tv" else "phone"))
        }

        val entitiesObj = bootstrapJson.optJSONObject("smarthome_entities")
        if (entitiesObj != null && entitiesObj.length() > 0) {
            if ("server_entity_mappings_json" in overrides) {
                skipped.add("server_entity_mappings_json")
            } else {
                mergedPatch.put("server_entity_mappings_json", entitiesObj.toString())
                applied.add("server_entity_mappings_json")
            }
        }

        if (mergedPatch.length() > 0) {
            next = FaserfRuntimeConfig.applyJsonPatch(next, mergedPatch)
        }
        next = next.copy(
            lastServerBootstrapSyncAt = nowEpochMs,
            localOverrideKeysJson = if (force) "[]" else current.localOverrideKeysJson,
        )
        return BootstrapApplyResult(
            config = next,
            appliedPreset = if (presetId.isNotBlank()) LauncherPreset.fromId(presetId).id else next.activePreset,
            appliedKeys = applied.distinct(),
            skippedOverrideKeys = skipped.distinct(),
        )
    }

    private fun isSecretKey(key: String): Boolean {
        val k = key.lowercase()
        return "token" in k || "password" in k || "secret" in k || "api_key" in k || "oauth" in k
    }

    suspend fun fetchBootstrapJson(
        serverBaseUrl: String,
        bearerToken: String = "",
        timeoutMs: Int = 6_000,
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        val cleanBase = serverBaseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Server URL is empty"))
        }
        runCatching {
            val url = URL("$cleanBase$BOOTSTRAP_PATH")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (bearerToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
                }
            }
            try {
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    error("Bootstrap sync failed (HTTP $code)")
                }
                JSONObject(body)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun syncAndApply(
        configStore: EcosystemConfigStore,
        tuningStore: TuningConfigStore? = null,
        isTv: Boolean,
        force: Boolean = false,
    ): Result<BootstrapApplyResult> {
        val cur = configStore.current
        val baseUrl = cur.hermesHubUrl.ifBlank { cur.mediaHubUrl.ifBlank { cur.hermesUrl } }
        val token = cur.hermesToken.ifBlank { cur.mediaHubToken }
        return fetchBootstrapJson(baseUrl, token).map { payload ->
            val res = applyServerBootstrap(configStore.current, payload, isTv = isTv, force = force)
            configStore.update { res.config }
            if (tuningStore != null && "active_preset" in res.appliedKeys) {
                val preset = LauncherPreset.fromId(res.appliedPreset)
                tuningStore.update { LauncherPresetEngine.applyTuningPreset(it, preset, isTv = isTv) }
            }
            res
        }
    }
}
