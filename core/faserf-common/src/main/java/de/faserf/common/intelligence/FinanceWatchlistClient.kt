// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class FinanceTickerSpec(
    val symbol: String,
    val label: String = "",
    val alertAbove: Double? = null,
    val alertBelow: Double? = null,
)

data class FinanceQuote(
    val symbol: String,
    val name: String,
    val price: Double,
    val changePercent: Double,
    val currency: String = "EUR",
    val sparkline: List<Double> = emptyList(),
    val alertTriggered: Boolean = false,
)

/**
 * Opt-in finance watchlist client (Yahoo Finance chart JSON for stocks/ETFs/indices,
 * CoinGecko simple price for crypto tickers). Sends 0 requests when watchlist is empty.
 */
object FinanceWatchlistClient {
    const val DEFAULT_CACHE_TTL_MS = 5 * 60 * 1000L
    private val CRYPTO_ID_MAP = mapOf(
        "BTC" to "bitcoin",
        "ETH" to "ethereum",
        "SOL" to "solana",
        "ADA" to "cardano",
        "XRP" to "ripple",
        "DOGE" to "dogecoin",
        "DOT" to "polkadot",
        "LINK" to "chainlink",
    )
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)

    suspend fun fetchQuotes(
        specs: List<FinanceTickerSpec>,
        currency: String = "EUR",
    ): List<FinanceQuote> = withContext(Dispatchers.IO) {
        val clean = specs.filter { it.symbol.isNotBlank() }.distinctBy { it.symbol.uppercase(Locale.ROOT) }.take(12)
        if (clean.isEmpty()) return@withContext emptyList()
        val cryptoSpecs = clean.filter { isCrypto(it.symbol) }
        val stockSpecs = clean.filterNot { isCrypto(it.symbol) }
        coroutineScope {
            val cryptoJob = if (cryptoSpecs.isNotEmpty()) async { fetchCrypto(cryptoSpecs, currency) } else null
            val stockJobs = stockSpecs.map { spec -> async { fetchYahooQuote(spec) } }
            (cryptoJob?.await().orEmpty() + stockJobs.awaitAll().filterNotNull())
        }
    }

    private fun isCrypto(symbol: String): Boolean {
        val upper = symbol.trim().uppercase(Locale.ROOT)
        return upper.startsWith("CRYPTO:") || upper in CRYPTO_ID_MAP
    }

    private fun fetchCrypto(specs: List<FinanceTickerSpec>, currency: String): List<FinanceQuote> = try {
        val vs = currency.lowercase(Locale.ROOT).ifBlank { "eur" }
        val idToSpec = specs.associateBy { spec ->
            val u = spec.symbol.trim().uppercase(Locale.ROOT)
            if (u.startsWith("CRYPTO:")) u.removePrefix("CRYPTO:").lowercase(Locale.ROOT)
            else CRYPTO_ID_MAP[u] ?: u.lowercase(Locale.ROOT)
        }
        val url = "https://api.coingecko.com/api/v3/simple/price".toHttpUrl().newBuilder()
            .addQueryParameter("ids", idToSpec.keys.joinToString(","))
            .addQueryParameter("vs_currencies", vs)
            .addQueryParameter("include_24hr_change", "true")
            .build()
        httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val obj = JSONObject(resp.body?.string().orEmpty())
            idToSpec.mapNotNull { (cgId, spec) ->
                val row = obj.optJSONObject(cgId) ?: return@mapNotNull null
                val price = row.optDouble(vs, Double.NaN).takeIf { it.isFinite() } ?: return@mapNotNull null
                val delta = row.optDouble("${vs}_24h_change", 0.0).takeIf { it.isFinite() } ?: 0.0
                val triggered = isAlertTriggered(price, spec)
                FinanceQuote(
                    symbol = spec.symbol.removePrefix("crypto:").removePrefix("CRYPTO:").uppercase(Locale.ROOT),
                    name = spec.label.ifBlank { cgId.replaceFirstChar { it.uppercase() } },
                    price = price,
                    changePercent = delta,
                    currency = currency.uppercase(Locale.ROOT),
                    alertTriggered = triggered,
                )
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d("FinanceWatchlist", "CoinGecko fetch failed: ${err.message}")
        emptyList()
    }

    private fun fetchYahooQuote(spec: FinanceTickerSpec): FinanceQuote? = try {
        val sym = spec.symbol.trim()
        val url = "https://query1.finance.yahoo.com/v8/finance/chart/$sym".toHttpUrl().newBuilder()
            .addQueryParameter("range", "1d")
            .addQueryParameter("interval", "1h")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 SmartHomeLauncher/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            parseYahooChartJson(resp.body?.string().orEmpty(), spec)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d("FinanceWatchlist", "Yahoo quote failed (${spec.symbol}): ${err.message}")
        null
    }

    internal fun parseYahooChartJson(raw: String, spec: FinanceTickerSpec): FinanceQuote? = runCatching {
        val result = JSONObject(raw).optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0) ?: return null
        val meta = result.optJSONObject("meta") ?: return null
        val price = meta.optDouble("regularMarketPrice", Double.NaN).takeIf { it.isFinite() } ?: return null
        val prev = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", price))
        val delta = if (prev > 0.0 && prev.isFinite()) ((price - prev) / prev) * 100.0 else 0.0
        val closes = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)?.optJSONArray("close")
        val spark = buildList {
            if (closes != null) {
                for (i in 0 until closes.length()) {
                    val v = closes.optDouble(i, Double.NaN)
                    if (v.isFinite()) add(v)
                }
            }
        }
        FinanceQuote(
            symbol = spec.symbol.uppercase(Locale.ROOT),
            name = spec.label.ifBlank { meta.optString("shortName", spec.symbol) },
            price = price,
            changePercent = delta,
            currency = meta.optString("currency", "USD").uppercase(Locale.ROOT),
            sparkline = spark,
            alertTriggered = isAlertTriggered(price, spec),
        )
    }.getOrNull()

    private fun isAlertTriggered(price: Double, spec: FinanceTickerSpec): Boolean =
        (spec.alertAbove != null && price >= spec.alertAbove) ||
            (spec.alertBelow != null && price <= spec.alertBelow)

    fun encodeCacheJson(quotes: List<FinanceQuote>, cachedAtMs: Long = System.currentTimeMillis()): String {
        val arr = JSONArray()
        quotes.forEach { q ->
            val sp = JSONArray()
            q.sparkline.forEach { sp.put(it) }
            arr.put(
                JSONObject()
                    .put("symbol", q.symbol)
                    .put("name", q.name)
                    .put("price", q.price)
                    .put("changePercent", q.changePercent)
                    .put("currency", q.currency)
                    .put("sparkline", sp)
                    .put("alertTriggered", q.alertTriggered),
            )
        }
        return JSONObject().put("cachedAtMs", cachedAtMs).put("quotes", arr).toString()
    }

    fun decodeCacheJson(raw: String, maxAgeMs: Long = Long.MAX_VALUE, nowMs: Long = System.currentTimeMillis()): Pair<Long, List<FinanceQuote>> =
        runCatching {
            val obj = JSONObject(raw)
            val ts = obj.optLong("cachedAtMs", 0L)
            if (maxAgeMs < Long.MAX_VALUE && nowMs - ts > maxAgeMs) return@runCatching ts to emptyList()
            val arr = obj.optJSONArray("quotes") ?: JSONArray()
            val quotes = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val spArr = o.optJSONArray("sparkline") ?: JSONArray()
                    val spark = (0 until spArr.length()).mapNotNull { spArr.optDouble(it, Double.NaN).takeIf(Double::isFinite) }
                    add(
                        FinanceQuote(
                            symbol = o.optString("symbol"),
                            name = o.optString("name"),
                            price = o.optDouble("price", 0.0),
                            changePercent = o.optDouble("changePercent", 0.0),
                            currency = o.optString("currency", "EUR"),
                            sparkline = spark,
                            alertTriggered = o.optBoolean("alertTriggered", false),
                        ),
                    )
                }
            }
            ts to quotes
        }.getOrDefault(0L to emptyList())
}
