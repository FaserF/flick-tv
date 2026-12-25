// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.videoengine.innertube.InnerTubeParsers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEngineShortsTest {
    @Test
    fun `redirectShortsToShortsApp defaults false and round-trips through JSON`() {
        val def = VideoSettingsConfig.DEFAULT
        assertFalse(def.redirectShortsToShortsApp)
        val enabled = def.copy(redirectShortsToShortsApp = true)
        val restored = VideoSettingsConfig.fromJson(enabled.toJson())
        assertTrue(restored.redirectShortsToShortsApp)
    }

    @Test
    fun `resolvePreferredProfileId forces anonymous WEB when anonymousOverride is true`() {
        val client = InnerTubeClient(accessTokenProvider = { "oauth-secret-token" })
        assertEquals("WEB", client.resolvePreferredProfileId("", anonymousOverride = true))
        assertTrue(client.resolvePreferredProfileId("", anonymousOverride = false).isNotBlank())
    }

    @Test
    fun `parseReelWatchSequence extracts ordered short cards`() {
        val payload = JSONObject().apply {
            put(
                "entries",
                JSONArray().put(
                    JSONObject().put(
                        "command",
                        JSONObject().put(
                            "reelWatchEndpoint",
                            JSONObject().put("videoId", "dQw4w9WgXcQ"),
                        ),
                    ),
                ),
            )
            put("continuationEndpoint", "next_seq_token")
        }
        val (cards, cont) = InnerTubeParsers.parseReelWatchSequence(payload)
        assertEquals(1, cards.size)
        assertEquals("dQw4w9WgXcQ", cards[0].id)
        assertTrue(cards[0].isShort)
        assertEquals("next_seq_token", cont)
    }
}
