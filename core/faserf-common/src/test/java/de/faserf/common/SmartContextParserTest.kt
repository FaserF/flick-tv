package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartContextParserTest {
    @Test
    fun extractsHottestMyDealzDealWithDetailsAndQr() {
        val deals = JSONArray()
            .put(
                JSONObject()
                    .put("id", "d1")
                    .put("title", "Expired mega deal")
                    .put("temperature", 9999.0)
                    .put("is_expired", true)
                    .put("price", 1.0)
                    .put("url", "https://www.mydealz.de/deals/expired"),
            )
            .put(
                JSONObject()
                    .put("id", "d2")
                    .put("title", "Pringles 160g-200g nur 0,88 EUR")
                    .put("temperature", 1517.89)
                    .put("is_expired", false)
                    .put("price", 0.88)
                    .put("next_best_price", 1.29)
                    .put("merchant", "Netto")
                    .put("image_url", "https://static.mydealz.de/example.jpg")
                    .put("url", "https://www.mydealz.de/deals/pringles-2900044"),
            )

        val states = JSONArray()
            .put(
                JSONObject()
                    .put("entity_id", "binary_sensor.mydealz_germany_high_temperature_alert")
                    .put("state", "on")
                    .put("attributes", JSONObject().put("deals", deals)),
            )
            .put(
                JSONObject()
                    .put("entity_id", "light.fernseher_leds")
                    .put("state", "on")
                    .put("attributes", JSONObject().put("friendly_name", "Fernseher LEDs")),
            )
            .put(
                JSONObject()
                    .put("entity_id", "light.led_stehlampe")
                    .put("state", "on")
                    .put("attributes", JSONObject().put("friendly_name", "LED Stehlampe")),
            )
            .put(
                JSONObject()
                    .put("entity_id", "light.wohnzimmer_xiaomi_ax3600_led_blue_network")
                    .put("state", "on")
                    .put("attributes", JSONObject().put("friendly_name", "Router LED")),
            )

        val cards = SmartContextParser.parseHaStatesToCards(states, "https://ha.example.com", "/lovelace/0")

        // MyDealz must NOT produce a generic HOME ALERT card!
        assertFalse(cards.any { it.id == "ha_alert" })

        val dealCard = cards.firstOrNull { it.id.startsWith("mydealz_") }
        assertNotNull(dealCard)
        assertTrue(dealCard!!.badge.contains("1517°"))
        assertEquals("Pringles 160g-200g nur 0,88 EUR", dealCard.title)
        assertTrue(dealCard.subtitle.contains("0,88"))
        assertTrue(dealCard.subtitle.contains("Netto"))
        assertEquals("https://static.mydealz.de/example.jpg", dealCard.imageUrl)
        assertEquals("https://www.mydealz.de/deals/pringles-2900044", dealCard.qrUrl)
        assertEquals("qr_card", dealCard.actionType)

        // Lights card names active real lights and excludes router LED.
        val lightCard = cards.firstOrNull { it.id == "ha_lights" }
        assertNotNull(lightCard)
        assertEquals("2 lights active", lightCard!!.title)
        assertTrue(lightCard.subtitle.contains("Fernseher LEDs"))
        assertTrue(lightCard.subtitle.contains("LED Stehlampe"))
        assertFalse(lightCard.subtitle.contains("Router"))
    }

    @Test
    fun dreamInsightsIncludeDealAndLights() {
        val states = JSONArray().put(
            JSONObject()
                .put("entity_id", "light.led_stehlampe")
                .put("state", "on")
                .put("attributes", JSONObject().put("friendly_name", "LED Stehlampe")),
        )
        val insights = SmartContextParser.buildDreamInsights(states)
        assertEquals(1, insights.size)
        assertEquals("LIGHTS ON", insights[0].badge)
        assertTrue(insights[0].detail.contains("LED Stehlampe"))
    }
}
