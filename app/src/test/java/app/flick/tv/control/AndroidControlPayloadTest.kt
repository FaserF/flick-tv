// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidControlPayloadTest {
    @Test
    fun decodesRawAndBase64JsonPayloads() {
        val raw = """{"id":"1","cmd":"ping","args":{}}"""
        assertEquals(raw, AndroidControlPayload.decodeRequestJson(raw).getOrThrow())

        val b64 = Base64.getEncoder().encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
        assertEquals(raw, AndroidControlPayload.decodeRequestJson(b64).getOrThrow())

        val b64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
        assertEquals(raw, AndroidControlPayload.decodeRequestJson(b64Url).getOrThrow())
    }

    @Test
    fun rejectsEmptyOrInvalidPayloads() {
        assertTrue(AndroidControlPayload.decodeRequestJson("").isFailure)
        assertTrue(AndroidControlPayload.decodeRequestJson("not-json").isFailure)
    }

    @Test
    fun spillsLargeResponsesToControlDirectory() {
        val tmpDir = Files.createTempDirectory("android-control-test").toFile()
        try {
            val largePayload = JSONObject()
                .put("id", "snap/1")
                .put("ok", true)
                .put("data", JSONObject().put("blob", "x".repeat(2048)))
                .toString()

            val result = JSONObject(AndroidControlPayload.spillIfLarge(tmpDir, largePayload, maxInlineBytes = 512))
            assertTrue(result.getBoolean("ok"))
            val data = result.getJSONObject("data")
            assertTrue(data.getBoolean("spilled"))
            val file = java.io.File(data.getString("path"))
            assertTrue(file.exists())
            assertTrue(file.parentFile?.name == "control")
            assertEquals(largePayload, file.readText(StandardCharsets.UTF_8))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
