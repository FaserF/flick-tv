// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Direct HTTP client for DBF (DB Infoscreen / `hassio-addons/dbf` port 8092).
 * Works standalone against any public or self-hosted DBF instance with zero HA requirement.
 */
class DbfApiClient(
    private val baseUrlProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun normalizedBaseUrl(): String =
        baseUrlProvider().trim().trimEnd('/').ifEmpty { DEFAULT_PUBLIC_DBF_URL }

    suspend fun fetchDepartures(station: String, limit: Int = 12): Result<DbfStationBoard> = withContext(Dispatchers.IO) {
        val cleanStation = station.trim()
        if (cleanStation.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Station name is empty"))
        val encoded = URLEncoder.encode(cleanStation, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val url = "${normalizedBaseUrl()}/$encoded.json"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "DBF HTTP ${resp.code} for $cleanStation" }
                parseBoard(cleanStation, resp.body?.string().orEmpty(), limit)
            }
        }
    }

    companion object {
        const val DEFAULT_PUBLIC_DBF_URL = "https://dbf.finalrewind.org"
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        internal fun parseBoard(station: String, json: String, limit: Int = 12): DbfStationBoard {
            val root = JSONObject(json)
            val arr = root.optJSONArray("departures") ?: return DbfStationBoard(station, emptyList())
            val items = buildList {
                val max = minOf(arr.length(), limit)
                for (i in 0 until max) {
                    val o = arr.optJSONObject(i) ?: continue
                    val msgArr = o.optJSONArray("messages")
                    val msgs = buildList {
                        if (msgArr != null) {
                            for (j in 0 until msgArr.length()) {
                                val m = msgArr.optJSONObject(j)?.optString("text") ?: msgArr.optString(j)
                                if (!m.isNullOrBlank()) add(m.trim())
                            }
                        }
                    }
                    add(
                        DbfDeparture(
                            train = o.optString("train").trim(),
                            destination = o.optString("destination").trim(),
                            platform = o.optString("platform").trim(),
                            scheduledDeparture = o.optString("scheduledDeparture").trim(),
                            scheduledArrival = o.optString("scheduledArrival").trim(),
                            delayDepartureMinutes = o.optInt("delayDeparture", 0),
                            delayArrivalMinutes = o.optInt("delayArrival", 0),
                            isCancelled = o.optInt("isCancelled", 0) == 1 || o.optBoolean("isCancelled", false),
                            messages = msgs,
                        ),
                    )
                }
            }
            return DbfStationBoard(station = station, departures = items)
        }
    }
}
