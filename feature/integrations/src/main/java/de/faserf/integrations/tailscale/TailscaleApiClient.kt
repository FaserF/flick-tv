// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TailnetNode(
    val id: String,
    val name: String,
    val hostname: String,
    val os: String,
    val online: Boolean,
    val isExitNode: Boolean = false,
)

data class TailnetSummary(
    val totalNodes: Int,
    val onlineNodes: Int,
    val exitNodesAvailable: Int,
    val nodes: List<TailnetNode>,
)

/**
 * Dual-format client supporting both official Tailscale API (`/api/v2/tailnet/-/devices`)
 * and self-hosted Headscale API (`/api/v1/node`).
 */
class TailscaleApiClient(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun isConfigured(): Boolean =
        baseUrlProvider().trim().startsWith("http") && apiKeyProvider().trim().isNotEmpty()

    suspend fun fetchNodes(): Result<TailnetSummary> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Tailscale/Headscale API not configured"))
        val base = baseUrlProvider().trim().trimEnd('/')
        val isHeadscale = !base.contains("api.tailscale.com", ignoreCase = true)
        val endpoint = if (isHeadscale) "$base/api/v1/node" else "$base/api/v2/tailnet/-/devices"
        runCatching {
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer ${apiKeyProvider().trim()}")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Tailscale API HTTP ${resp.code}" }
                parseNodes(resp.body?.string().orEmpty(), isHeadscale)
            }
        }
    }

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        internal fun parseNodes(json: String, isHeadscale: Boolean): TailnetSummary {
            val root = JSONObject(json)
            val arr: JSONArray = if (isHeadscale) {
                root.optJSONArray("nodes") ?: JSONArray()
            } else {
                root.optJSONArray("devices") ?: JSONArray()
            }
            val nodes = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("givenName").ifBlank { o.optString("name", o.optString("hostname")) }
                    val online = if (isHeadscale) o.optBoolean("online", false) else o.optBoolean("connectedToControl", true)
                    val exitNode = o.optBoolean("isExitNode", false) || o.optBoolean("exitNodeOption", false)
                    add(
                        TailnetNode(
                            id = o.optString("id", name),
                            name = name,
                            hostname = o.optString("hostname", name),
                            os = o.optString("os", ""),
                            online = online,
                            isExitNode = exitNode,
                        ),
                    )
                }
            }
            return TailnetSummary(
                totalNodes = nodes.size,
                onlineNodes = nodes.count { it.online },
                exitNodesAvailable = nodes.count { it.isExitNode },
                nodes = nodes,
            )
        }
    }
}
