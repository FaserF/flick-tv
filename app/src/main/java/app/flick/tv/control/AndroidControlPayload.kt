// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.json.JSONObject

/**
 * Pure-JVM helpers for decoding `cmd=control` payloads (raw JSON or Base64)
 * and spilling oversized responses to `filesDir/control/<id>.json|png`.
 */
internal object AndroidControlPayload {
    const val MAX_INLINE_BYTES = 16 * 1024

    fun decodeRequestJson(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Missing control json payload"))
        if (trimmed.startsWith("{")) return Result.success(trimmed)
        return runCatching {
            val cleaned = trimmed.replace("\\s".toRegex(), "")
            val decoded = runCatching { Base64.getDecoder().decode(cleaned) }
                .getOrElse { Base64.getUrlDecoder().decode(cleaned) }
            val text = String(decoded, StandardCharsets.UTF_8).trim()
            require(text.startsWith("{")) { "Decoded control payload is not a JSON object" }
            text
        }
    }

    fun safeArtifactId(rawId: String): String {
        val cleaned = rawId.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        return cleaned.ifEmpty { "resp_${System.currentTimeMillis()}" }.take(64)
    }

    fun writeArtifact(baseDir: File, id: String, extension: String, content: String): File {
        val dir = File(baseDir, "control").apply { mkdirs() }
        val ext = extension.trim().trimStart('.').lowercase().ifEmpty { "json" }
        val file = File(dir, "${safeArtifactId(id)}.$ext")
        file.writeText(content, StandardCharsets.UTF_8)
        return file
    }

    fun spillIfLarge(baseDir: File, responseJson: String, maxInlineBytes: Int = MAX_INLINE_BYTES): String {
        val bytes = responseJson.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= maxInlineBytes) return responseJson
        val parsed = runCatching { JSONObject(responseJson) }.getOrNull() ?: return responseJson
        val id = parsed.optString("id", "resp_${System.currentTimeMillis()}")
        val ok = parsed.optBoolean("ok", true)
        val file = writeArtifact(baseDir, id, "json", responseJson)
        val wrapper = JSONObject()
            .put("id", id)
            .put("ok", ok)
            .put(
                "data",
                JSONObject()
                    .put("spilled", true)
                    .put("path", file.absolutePath)
                    .put("bytes", bytes.size),
            )
        if (parsed.has("error") && !parsed.isNull("error")) {
            wrapper.put("error", parsed.get("error"))
        }
        return wrapper.toString()
    }
}
