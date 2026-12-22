package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemUnitTest {
    @Test
    fun mqttTopicMatcherHandlesWildcards() {
        assertTrue(MqttClientManager.topicMatches("faserf/discovery/#", "faserf/discovery/media_hub/abc"))
        assertTrue(MqttClientManager.topicMatches("faserf/device/+/notify/command", "faserf/device/tv1/notify/command"))
        assertFalse(MqttClientManager.topicMatches("faserf/device/+/notify/command", "faserf/device/tv1/remote/command"))
    }

    @Test
    fun discoveryAnnouncementParsesCleanly() {
        val raw = """{"service":"media_hub","instance_id":"h1","version":"1.4.0","base_url":"http://host:8198/","capabilities":["media_hub","iptv"],"auth_modes":["oidc_pkce"]}"""
        val parsed = MutualDiscoveryClient.parseAnnouncement(raw)
        assertNotNull(parsed)
        assertEquals("http://host:8198", parsed!!.baseUrl)
        assertEquals(listOf("media_hub", "iptv"), parsed.capabilities)
    }

    @Test
    fun mqttDiscoveryBuilderProducesExpectedTopics() {
        assertEquals("faserf/device/tv1/availability", HaMqttDiscovery.availabilityTopic("faserf", "tv1"))
        assertEquals("homeassistant/update/tv1_launcher/config", HaMqttDiscovery.configTopic("update", "tv1_launcher"))
    }

    @Test
    fun loggerRedactsTokensAndPasswords() {
        val redacted = FaserfLogger.redact("connect mqtt password=supersecret api_key=abc123 Bearer eyJhbGciOiJIUzI1NiJ9")
        assertFalse(redacted.contains("supersecret"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
