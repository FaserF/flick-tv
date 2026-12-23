// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.DetectionState
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategory
import de.faserf.updater.UpdateTargetKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fetches Home Assistant `update.*` entities via HA REST API with Smart Fleet Grouping
 * and deduplication against sibling Android Launchers publishing over MQTT.
 */
class HaFleetUpdateClient(
    private val configStore: EcosystemConfigStore,
    private val http: OkHttpClient,
) {
    suspend fun fetchUpdateEntities(
        excludedDeviceIds: Set<String> = emptySet(),
    ): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (!cfg.haConfigured || cfg.haToken.isBlank() || !cfg.updateIncludeHaFleet) {
            return@withContext emptyList()
        }
        runCatching {
            val req = Request.Builder()
                .url("${cfg.haUrl.trimEnd('/')}/api/states")
                .header("Authorization", "Bearer ${cfg.haToken}")
                .header("Accept", "application/json")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseStatesJson(resp.body?.string().orEmpty(), excludedDeviceIds)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun callUpdateService(service: String, entityId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (!cfg.haConfigured || cfg.haToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Home Assistant not configured"))
        }
        val domain = if (service == "update_entity") "homeassistant" else "update"
        val payload = JSONObject().put("entity_id", entityId).toString()
        runCatching {
            val req = Request.Builder()
                .url("${cfg.haUrl.trimEnd('/')}/api/services/$domain/$service")
                .header("Authorization", "Bearer ${cfg.haToken}")
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HA service $domain.$service HTTP ${resp.code}")
            }
        }
    }

    companion object {
        const val HA_DEVICE_ID = "home_assistant_fleet"

        fun classifyGroup(entityId: String, friendlyName: String): String {
            val hay = "$entityId $friendlyName".lowercase()
            return when {
                hay.contains("home_assistant") || hay.contains("supervisor") || hay.contains("operating_system") || hay.contains("core_") -> "HA Core & OS"
                hay.contains("komodo") || hay.contains("docker") || hay.contains("oracle") || hay.contains("dell") || hay.contains("runner") -> "Servers & Komodo"
                hay.contains("addon") || hay.contains("add-on") || hay.contains("mcphub") || hay.contains("hermes") || hay.contains("omniroute") -> "Add-ons & Fleet"
                hay.contains("firmware") || hay.contains("esp") || hay.contains("tasmota") || hay.contains("zigbee") || hay.contains("openwrt") -> "Smart Home Firmware"
                else -> "Integrations & Apps"
            }
        }

        fun parseStatesJson(raw: String, excludedDeviceIds: Set<String> = emptySet()): List<ManagedUpdateItem> {
            val arr = JSONArray(raw)
            val normExcluded = excludedDeviceIds.map { it.lowercase().replace('-', '_') }.toSet()
            val nowMs = System.currentTimeMillis()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val entityId = o.optString("entity_id")
                    if (!entityId.startsWith("update.")) continue
                    val normId = entityId.lowercase().replace('-', '_')
                    if (normExcluded.any { it.isNotBlank() && normId.contains(it) }) continue
                    val state = o.optString("state")
                    if (state.equals("unavailable", true) || state.equals("unknown", true)) continue
                    val attrs = o.optJSONObject("attributes") ?: JSONObject()
                    val name = attrs.optString("friendly_name").ifBlank { entityId.removePrefix("update.") }
                    val installed = attrs.optString("installed_version")
                    val latest = attrs.optString("latest_version")
                    val inProgress = attrs.optBoolean("in_progress", false)
                    val pct = if (attrs.has("update_percentage") && !attrs.isNull("update_percentage")) {
                        attrs.optInt("update_percentage")
                    } else {
                        null
                    }
                    add(
                        ManagedUpdateItem(
                            id = entityId,
                            deviceId = HA_DEVICE_ID,
                            deviceName = "Home Assistant",
                            devicePlatform = "ha",
                            title = name,
                            subtitle = attrs.optString("title"),
                            kind = UpdateTargetKind.HA_ENTITY,
                            category = UpdateCategory.FLEET_HA,
                            sourceLabel = "HA",
                            sourceRef = entityId,
                            detectionState = DetectionState.DETECTED,
                            installedVersion = installed,
                            latestVersion = latest,
                            hasUpdate = state.equals("on", ignoreCase = true),
                            phase = if (inProgress) InstallPhase.INSTALLING else InstallPhase.IDLE,
                            progressPct = pct,
                            changelogMarkdown = attrs.optString("release_summary"),
                            releaseUrl = attrs.optString("release_url"),
                            supportsRemoteTrigger = true,
                            fleetGroup = classifyGroup(entityId, name),
                            updatedAtMs = nowMs,
                        ),
                    )
                }
            }
        }
    }
}
