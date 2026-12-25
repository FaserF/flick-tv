// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray

data class HaEntityOption(
    val entityId: String,
    val friendlyName: String,
    val state: String,
) {
    val domain: String get() = entityId.substringBefore(".")
}

/**
 * Lightweight live Home Assistant `/api/states` loader for the Automations Entity Picker.
 */
object HaEntityPickerClient {
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 10_000)

    suspend fun fetchEntities(context: Context, domains: Set<String> = emptySet()): List<HaEntityOption> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = EcosystemConfigStore.get(context).current
                val base = cfg.haUrl.trimEnd('/')
                if (base.isBlank() || cfg.haToken.isBlank()) return@withContext emptyList()
                val req = Request.Builder()
                    .url("$base/api/states")
                    .addHeader("Authorization", "Bearer ${cfg.haToken}")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext emptyList()
                    val arr = JSONArray(resp.body?.string().orEmpty())
                    buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val id = obj.optString("entity_id").trim()
                            if (id.isEmpty()) continue
                            val dom = id.substringBefore(".")
                            if (domains.isNotEmpty() && dom !in domains) continue
                            val attrs = obj.optJSONObject("attributes")
                            val friendly = attrs?.optString("friendly_name").orEmpty().ifBlank { id }
                            add(HaEntityOption(id, friendly, obj.optString("state")))
                        }
                    }.sortedBy { it.friendlyName.lowercase() }
                }
            }.getOrDefault(emptyList())
        }
}
