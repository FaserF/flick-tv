package app.flick.tv.weather

import app.flick.tv.platform.cancelAsync
import app.flick.tv.platform.closeAsync
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

class WeatherRepository {
    private val client = de.faserf.ecosystem.http.FaserfHttpPool.client(callTimeoutMs = 8_000, followRedirects = false)
    private val closed = AtomicBoolean()
    private val conditionsLock = Mutex()
    private data class CachedConditions(val location: WeatherLocation, val reading: WeatherReading, val atNanos: Long)
    private var cached: CachedConditions? = null

    suspend fun search(query: String): List<PlaceResult> = withContext(Dispatchers.IO) {
        check(!closed.get()) { "Weather is closed" }
        val name = query.trim()
        require(name.length in 2..100) { "Enter at least two characters" }
        val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", name).addQueryParameter("count", "5").addQueryParameter("language", "en").build()
        val result = read(url.toString()).optJSONArray("results") ?: return@withContext emptyList()
        (0 until minOf(result.length(), 5)).mapNotNull { index ->
            val row = result.getJSONObject(index)
            val latitude = row.optDouble("latitude")
            val longitude = row.optDouble("longitude")
            val place = row.optString("name").take(100)
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || place.isBlank()) null else
                PlaceResult(place, listOf(row.optString("admin1"), row.optString("country")).filter(String::isNotBlank).distinct().joinToString(", "), latitude, longitude)
        }
    }

    suspend fun conditions(location: WeatherLocation): WeatherReading = conditionsLock.withLock {
        check(!closed.get()) { "Weather is closed" }
        cached?.takeIf { it.location == location && System.nanoTime() - it.atNanos < 600_000_000_000L }
            ?.let { return@withLock it.reading }
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day")
            .addQueryParameter("hourly", "temperature_2m,precipitation_probability,weather_code")
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max")
            .addQueryParameter("forecast_days", "2")
            .addQueryParameter("timezone", "auto")
            .addQueryParameter("temperature_unit", if (location.fahrenheit) "fahrenheit" else "celsius")
            .build()
        val forecastJson = read(url.toString())
        val aqi = runCatching { fetchEuropeanAqi(location) }.getOrNull()
        parseExtendedConditions(forecastJson, aqi, location.fahrenheit)
            .also { cached = CachedConditions(location, it, System.nanoTime()) }
    }

    private suspend fun fetchEuropeanAqi(location: WeatherLocation): Int? {
        val url = "https://air-quality-api.open-meteo.com/v1/air-quality".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "european_aqi")
            .build()
        return read(url.toString()).optJSONObject("current")?.optDouble("european_aqi", Double.NaN)
            ?.takeIf { it.isFinite() }?.roundToInt()
    }

    private suspend fun read(url: String): JSONObject = suspendCancellableCoroutine { continuation ->
        if (!continuation.isActive) return@suspendCancellableCoroutine
        if (closed.get()) {
            continuation.resumeWithException(IllegalStateException("Weather is closed"))
            return@suspendCancellableCoroutine
        }
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { client.cancelAsync(call) }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("Weather is unavailable"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        check(it.isSuccessful) { "Weather is unavailable" }
                        val source = requireNotNull(it.body).source()
                        require(!source.request(512 * 1024L + 1)) { "Weather response is too large" }
                        JSONObject(source.readUtf8())
                    }
                }
                if (continuation.isActive) result.fold(continuation::resume) {
                    continuation.resumeWithException(IOException("Weather is unavailable"))
                }
            }
        })
    }

    fun close() {
        if (closed.compareAndSet(false, true)) client.closeAsync()
    }
}

/** Reject incomplete readings so refresh can retain the last known conditions. */
internal fun parseConditions(current: JSONObject): WeatherReading {
    val temperature = current.getDouble("temperature_2m")
    require(temperature.isFinite() && temperature >= Int.MIN_VALUE && temperature <= Int.MAX_VALUE) {
        "Weather returned an invalid temperature"
    }
    val daylight = current.getDouble("is_day")
    require(daylight == 0.0 || daylight == 1.0) { "Weather returned an invalid day/night value" }
    val code = current.getDouble("weather_code")
    require(code.isFinite() && code >= Int.MIN_VALUE && code <= Int.MAX_VALUE && code % 1.0 == 0.0) {
        "Weather returned an invalid condition"
    }
    return WeatherReading(
        temperature = temperature.roundToInt(),
        code = code.toInt(),
        isDay = daylight == 1.0,
        apparentTemp = current.optDouble("apparent_temperature", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
        humidityPct = current.optDouble("relative_humidity_2m", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
        windKmh = current.optDouble("wind_speed_10m", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
    )
}

internal fun parseExtendedConditions(
    root: JSONObject,
    aqiEuropean: Int? = null,
    fahrenheit: Boolean = false,
): WeatherReading {
    val current = root.getJSONObject("current")
    val base = parseConditions(current)
    val currentTimePrefix = current.optString("time").take(13) // "YYYY-MM-DDTHH"
    val daily = root.optJSONObject("daily")
    val high = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.roundToInt()
    val low = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.roundToInt()
    val uv = daily?.optJSONArray("uv_index_max")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.toFloat()
    val sunrise = daily?.optJSONArray("sunrise")?.optString(0).orEmpty()
    val sunset = daily?.optJSONArray("sunset")?.optString(0).orEmpty()

    val hourly = root.optJSONObject("hourly")
    val times = hourly?.optJSONArray("time")
    val temps = hourly?.optJSONArray("temperature_2m")
    val probs = hourly?.optJSONArray("precipitation_probability")
    val codes = hourly?.optJSONArray("weather_code")
    val slots = mutableListOf<HourlyWeatherSlot>()
    if (times != null && temps != null) {
        var startIdx = 0
        if (currentTimePrefix.length == 13) {
            for (i in 0 until times.length()) {
                if (times.optString(i).startsWith(currentTimePrefix)) {
                    startIdx = i
                    break
                }
            }
        }
        val endIdx = minOf(times.length(), startIdx + 12)
        for (i in startIdx until endIdx) {
            val t = temps.optDouble(i, Double.NaN).takeIf(Double::isFinite)?.roundToInt() ?: continue
            val hour = times.optString(i).substringAfter('T', "").take(5).ifBlank { "+${i - startIdx}h" }
            val prob = probs?.optInt(i, 0)?.coerceIn(0, 100) ?: 0
            val c = codes?.optInt(i, base.code) ?: base.code
            slots.add(HourlyWeatherSlot(hourLabel = hour, temperature = t, code = c, precipProbPct = prob))
        }
    }
    val precipNext = slots.getOrNull(1)?.precipProbPct ?: slots.firstOrNull()?.precipProbPct
    val warning = deriveWeatherWarning(base.temperature, base.code, uv, aqiEuropean, precipNext, fahrenheit)
    return base.copy(
        highTemp = high,
        lowTemp = low,
        uvIndex = uv,
        aqiEuropean = aqiEuropean,
        precipProbNextHour = precipNext,
        sunriseIso = sunrise,
        sunsetIso = sunset,
        hourlySlots = slots,
        derivedWarning = warning,
    )
}

internal fun deriveWeatherWarning(
    temp: Int,
    code: Int,
    uv: Float?,
    aqi: Int?,
    precipNextHour: Int?,
    fahrenheit: Boolean,
): String {
    val freezeThresh = if (fahrenheit) 32 else 0
    val heatThresh = if (fahrenheit) 95 else 35
    return when {
        code in setOf(95, 96, 97, 99) -> "Thunderstorm alert"
        code in setOf(65, 67, 82) -> "Heavy rain warning"
        (precipNextHour ?: 0) >= 75 -> "Rain expected (${precipNextHour}%)"
        temp <= freezeThresh -> "Frost warning ($temp°)"
        temp >= heatThresh -> "Heat warning ($temp°)"
        (aqi ?: 0) >= 75 -> "Poor air quality (AQI $aqi)"
        (uv ?: 0f) >= 8f -> "High UV (${uv?.roundToInt()})"
        else -> ""
    }
}
