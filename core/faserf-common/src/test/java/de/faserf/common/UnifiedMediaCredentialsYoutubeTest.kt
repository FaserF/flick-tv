// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedMediaCredentialsYoutubeTest {
    @Test
    fun hydratesYoutubeOAuthFromBootstrapWhenLocalBlank() {
        val current = FaserfRuntimeConfig(youtubeOAuthJson = "")
        val bootstrap = JSONObject().put(
            "youtube",
            JSONObject()
                .put("access_token", "ya29.remote")
                .put("refresh_token", "1//remote-refresh")
                .put("expires_at", 1900000000L)
                .put("account_name", "Fabian")
                .put("account_email", "fabian@example.com")
                .put("client_id", "cid-1")
                .put("updated_at", 1800000000L),
        )
        val merged = UnifiedMediaCredentials.applyBootstrapJson(current, bootstrap, overwriteExisting = false)
        assertTrue(merged.youtubeOAuthJson.isNotBlank())
        val parsed = JSONObject(merged.youtubeOAuthJson)
        assertEquals("ya29.remote", parsed.getString("access_token"))
        assertEquals("1//remote-refresh", parsed.getString("refresh_token"))
        assertEquals("Fabian", parsed.getString("account_name"))
        assertEquals("cid-1", parsed.getString("client_id"))
    }

    @Test
    fun doesNotOverwriteExistingYoutubeOAuthUnlessExplicit() {
        val existingJson = JSONObject()
            .put("access_token", "ya29.local")
            .put("refresh_token", "1//local")
            .toString()
        val current = FaserfRuntimeConfig(youtubeOAuthJson = existingJson)
        val bootstrap = JSONObject().put(
            "youtube",
            JSONObject()
                .put("access_token", "ya29.remote")
                .put("refresh_token", "1//remote"),
        )
        val kept = UnifiedMediaCredentials.applyBootstrapJson(current, bootstrap, overwriteExisting = false)
        assertEquals(existingJson, kept.youtubeOAuthJson)

        val overwritten = UnifiedMediaCredentials.applyBootstrapJson(current, bootstrap, overwriteExisting = true)
        assertEquals("ya29.remote", JSONObject(overwritten.youtubeOAuthJson).getString("access_token"))
    }

    @Test
    fun redactedSummaryNeverLeaksRawYoutubeOAuthSecret() {
        val secretJson = JSONObject().put("access_token", "ya29.super-secret").put("refresh_token", "1//super-secret").toString()
        val cfg = FaserfRuntimeConfig(youtubeOAuthJson = secretJson)
        val summary = cfg.toRedactedSummaryJson()
        assertTrue(summary.getBoolean("youtube_oauth_configured"))
        assertFalse(summary.toString().contains("ya29.super-secret"))
        assertFalse(summary.toString().contains("1//super-secret"))
        assertEquals("[REDACTED]", EcosystemConfigKeys.getRedacted(cfg, "youtube_oauth_json"))
    }

    @Test
    fun pushAndDeleteRequestsMatchMediaHubContract() {
        val pushReq = UnifiedMediaCredentials.buildYouTubeAuthPushRequest(
            hubBase = "https://hub.example/",
            bearerToken = "hub-tok",
            authJson = """{"access_token":"ya29.test"}""",
        )
        assertEquals("POST", pushReq.method)
        assertEquals("https://hub.example/api/v1/video/auth/sync", pushReq.url.toString())
        assertEquals("Bearer hub-tok", pushReq.header("Authorization"))

        val deleteReq = UnifiedMediaCredentials.buildYouTubeAuthDeleteRequest(
            hubBase = "https://hub.example/",
            bearerToken = "hub-tok",
        )
        assertEquals("DELETE", deleteReq.method)
        assertEquals("https://hub.example/api/v1/video/auth/sync", deleteReq.url.toString())
        assertEquals("Bearer hub-tok", deleteReq.header("Authorization"))
    }
}
