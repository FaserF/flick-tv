// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder

internal object TvCompanionHttpHelpers {
    data class HttpHead(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val contentLength: Long,
    )

    fun readHttpHead(input: InputStream): HttpHead? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) break
        }
        val lines = buf.toString("ISO_8859_1").split("\r\n").filter { it.isNotEmpty() }
        val reqParts = lines.firstOrNull()?.split(" ") ?: return null
        if (reqParts.size < 2) return null
        val headers = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        return HttpHead(reqParts[0].uppercase(), reqParts[1], headers, headers["content-length"]?.toLongOrNull() ?: 0L)
    }

    fun readJsonBody(input: InputStream, length: Long): JSONObject {
        if (length <= 0L || length > 1_048_576L) return JSONObject()
        val buf = ByteArray(length.toInt())
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n <= 0) break
            read += n
        }
        return runCatching { JSONObject(String(buf, 0, read, Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    fun parseQuery(q: String): Map<String, String> = q.split('&').mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) null else URLDecoder.decode(part.substring(0, idx), "UTF-8") to URLDecoder.decode(part.substring(idx + 1), "UTF-8")
    }.toMap()

    fun extractBearer(headers: Map<String, String>): String? =
        headers["authorization"]?.takeIf { it.startsWith("Bearer ", true) }?.substring(7)?.trim()

    fun jsonStringList(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }

    const val MAX_UPLOAD_BYTES = 512L * 1024L * 1024L

    fun isAllowedWsOrigin(headers: Map<String, String>, localLanIp: String): Boolean {
        val origin = headers["origin"]?.trim().orEmpty()
        if (origin.isEmpty()) return true
        val originHost = runCatching { java.net.URI(origin).host?.lowercase() }.getOrNull() ?: return false
        val reqHost = headers["host"]?.trim()?.substringBefore(':')?.lowercase().orEmpty()
        if (reqHost.isNotEmpty() && originHost == reqHost) return true
        val localIp = localLanIp.lowercase()
        return originHost == "127.0.0.1" || originHost == "localhost" || (localIp.isNotEmpty() && originHost == localIp)
    }

    class BoundedInputStream(private val src: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val v = src.read()
            if (v >= 0) remaining--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val n = src.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }
    }
}
