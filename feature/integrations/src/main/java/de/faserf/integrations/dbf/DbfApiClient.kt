// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.integration.transit.NearbyTransitStation
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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

    suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        defaultWalkMinutes: Int = 5,
    ): Result<List<NearbyTransitStation>> = withContext(Dispatchers.IO) {
        if (!lat.isFinite() || !lon.isFinite()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid coordinates"))
        }
        val base = normalizedBaseUrl()
        val urls = listOf(
            "$base/_auto?lat=$lat&lon=$lon",
            "$base/?mode=json&lat=$lat&lon=$lon",
        )
        var lastError: Throwable? = null
        for (url in urls) {
            val attempt = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "DBF nearby HTTP ${resp.code}" }
                    TransitLocationResolver.parseNearbyStationsJson(
                        json = resp.body?.string().orEmpty(),
                        userLat = lat,
                        userLon = lon,
                        defaultWalkMinutes = defaultWalkMinutes,
                    )
                }
            }
            val parsed = attempt.getOrNull()
            if (parsed != null && parsed.isNotEmpty()) {
                return@withContext Result.success(parsed)
            }
            attempt.exceptionOrNull()?.let { lastError = it }
        }
        if (lastError != null) Result.failure(lastError) else Result.success(emptyList())
    }

    companion object {
        const val DEFAULT_PUBLIC_DBF_URL = "https://dbf.finalrewind.org"
        private val defaultClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)

        internal fun parseBoard(station: String, json: String, limit: Int = 12): DbfStationBoard {
            val normalized = normalizeCancelledFlags(json)
            val board = TransitDepartureFormatter.parseDbfJson(station, normalized, limit)
            return DbfStationBoard(
                station = board.station,
                departures = board.departures.map { dep ->
                    DbfDeparture(
                        train = dep.train,
                        destination = dep.destination,
                        platform = dep.platform,
                        scheduledDeparture = dep.scheduledDeparture,
                        scheduledArrival = dep.scheduledArrival,
                        delayDepartureMinutes = dep.delayDepartureMinutes,
                        delayArrivalMinutes = dep.delayArrivalMinutes,
                        isCancelled = dep.isCancelled,
                        messages = dep.messages,
                        scheduledPlatform = dep.scheduledPlatform,
                        minutesUntilDeparture = dep.minutesUntilDeparture,
                        via = dep.via,
                        occupancy = dep.occupancy,
                    )
                },
                fetchedAtMs = board.fetchedAtMs,
            )
        }

        /** Coerces DBF integer cancellation flags (0/1) to booleans before shared parser runs. */
        private fun normalizeCancelledFlags(json: String): String {
            if (!json.contains("\"isCancelled\"") && !json.contains("\"cancelled\"")) return json
            return runCatching {
                val trimmed = json.trim()
                if (trimmed.startsWith("[")) {
                    JSONArray(trimmed).also(::normalizeCancelledInArray).toString()
                } else {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("departures")?.let(::normalizeCancelledInArray)
                    root.toString()
                }
            }.getOrDefault(json)
        }

        private fun normalizeCancelledInArray(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                for (key in arrayOf("isCancelled", "cancelled")) {
                    val v = obj.opt(key)
                    if (v is Number) obj.put(key, v.toInt() == 1)
                }
            }
        }
    }
}
