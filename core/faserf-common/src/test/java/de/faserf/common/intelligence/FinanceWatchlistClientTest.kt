// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceWatchlistClientTest {
    @Test
    fun parsesYahooChartJsonAndTriggersThresholdAlert() {
        val raw = """
            {
              "chart": {
                "result": [{
                  "meta": {
                    "regularMarketPrice": 152.5,
                    "chartPreviousClose": 150.0,
                    "currency": "USD",
                    "shortName": "Example Corp"
                  },
                  "indicators": {
                    "quote": [{"close": [150.0, 151.0, null, 152.5]}]
                  }
                }]
              }
            }
        """.trimIndent()
        val q = FinanceWatchlistClient.parseYahooChartJson(raw, FinanceTickerSpec("EXM", alertAbove = 152.0))!!
        assertEquals("EXM", q.symbol)
        assertEquals(152.5, q.price, 0.001)
        assertEquals(3, q.sparkline.size)
        assertTrue(q.alertTriggered)
        assertTrue(q.changePercent > 1.6)
    }

    @Test
    fun cacheRoundTripWorks() {
        val quotes = listOf(FinanceQuote("BTC", "Bitcoin", 90000.0, 2.4, "EUR", listOf(88000.0, 90000.0), false))
        val encoded = FinanceWatchlistClient.encodeCacheJson(quotes, cachedAtMs = 1000L)
        val (_, decoded) = FinanceWatchlistClient.decodeCacheJson(encoded, maxAgeMs = 5000L, nowMs = 2000L)
        assertEquals(1, decoded.size)
        assertEquals("BTC", decoded[0].symbol)
    }
}
