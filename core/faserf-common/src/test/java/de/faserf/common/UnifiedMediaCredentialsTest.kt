// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class UnifiedMediaCredentialsTest {
    @Test
    fun hydratesMissingJellyfinAndSeerrFromBootstrapWithoutOverwritingExisting() {
        val current = FaserfRuntimeConfig(
            jellyfinUrl = "https://existing.jf.example",
            jellyfinApiKey = "",
            seerrUrl = "",
            seerrApiKey = "",
        )
        val bootstrap = JSONObject()
            .put("jellyfin", JSONObject().put("base_url", "https://hub-jf.example/").put("api_key", "jf-secret"))
            .put("seerr", JSONObject().put("base_url", "https://hub-seerr.example/").put("api_key", "seerr-secret"))

        val merged = UnifiedMediaCredentials.applyBootstrapJson(current, bootstrap, overwriteExisting = false)
        assertEquals("https://existing.jf.example", merged.jellyfinUrl)
        assertEquals("jf-secret", merged.jellyfinApiKey)
        assertEquals("https://hub-seerr.example", merged.seerrUrl)
        assertEquals("seerr-secret", merged.seerrApiKey)
    }

    @Test
    fun overwritesExistingWhenRequested() {
        val current = FaserfRuntimeConfig(
            jellyfinUrl = "https://old.example",
            jellyfinApiKey = "old-key",
        )
        val bootstrap = JSONObject()
            .put("jellyfin", JSONObject().put("base_url", "https://new.example/").put("api_key", "new-key"))

        val merged = UnifiedMediaCredentials.applyBootstrapJson(current, bootstrap, overwriteExisting = true)
        assertEquals("https://new.example", merged.jellyfinUrl)
        assertEquals("new-key", merged.jellyfinApiKey)
    }
}
