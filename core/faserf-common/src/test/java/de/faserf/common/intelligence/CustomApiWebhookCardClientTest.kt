// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomApiWebhookCardClientTest {
    @Test
    fun evaluatesNestedJsonObjectAndArrayPaths() {
        val json = """
            {"stats":{"online":42,"label":"Healthy"},"items":[{"name":"Node-A"}]}
        """.trimIndent()
        assertEquals("42", CustomApiWebhookCardClient.evaluateJsonPath(json, "stats.online"))
        assertEquals("Node-A", CustomApiWebhookCardClient.evaluateJsonPath(json, "items.0.name"))
        assertEquals("", CustomApiWebhookCardClient.evaluateJsonPath(json, "stats.missing"))
    }
}
