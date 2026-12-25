// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Unwraps Google News RSS wrapper URLs (`news.google.com/rss/articles/...`, `/articles/...`, `/read/...`)
 * to the real publisher URL via fast Base64 protobuf decoding (legacy tokens) or the
 * `batchexecute` `Fbv4je` endpoint (newer encrypted tokens).
 * Also provides placeholder title/image guards against consent/wrapper pages.
 */
object GoogleNewsUrlResolver {
    private const val TAG = "GoogleNewsResolver"
    private const val BATCH_EXECUTE_URL = "https://news.google.com/_/DotsSplashUi/data/batchexecute"
    private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 15; Pixel) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"

    private val TOKEN_REGEX = Regex("""^https?://news\.google\.com/(?:rss/)?(?:articles|read)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val EMBEDDED_URL_REGEX = Regex("""https?://[^\s"'<>\\]+""")
    private val SG_REGEX = Regex("""data-n-a-sg=["']([^"']+)["']""")
    private val TS_REGEX = Regex("""data-n-a-ts=["'](\d+)["']""")
    private val ID_REGEX = Regex("""data-n-a-id=["']([^"']+)["']""")
    private val GART_RES_REGEX = Regex("""garturlres\\?"\s*,\s*\\?"(https?://[^"\\]+)""")

    private val PLACEHOLDER_TITLES = listOf(
        "google news",
        "consent",
        "before you continue",
        "bevor sie zu google weitergehen",
        "just a moment",
        "access denied",
        "attention required",
    )

    private val PLACEHOLDER_IMAGE_HINTS = listOf(
        "news.google.com",
        "J6_coFbogxhRI9iM864NL_liGXvsQp2AupsKei7z0cNNfDvGUmWUy20nuUhkREQyrpY4bEeIBuc",
    )

    fun isGoogleNewsWrapperUrl(url: String): Boolean {
        val trimmed = url.trim()
        return TOKEN_REGEX.containsMatchIn(trimmed)
    }

    fun isPlaceholderTitle(title: String): Boolean {
        val norm = title.trim().lowercase()
        if (norm.isBlank()) return true
        return PLACEHOLDER_TITLES.any { norm == it || norm.startsWith("$it -") || norm.startsWith("$it |") || norm.contains(it) && norm.length <= it.length + 12 }
    }

    fun isPlaceholderImage(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return true
        return PLACEHOLDER_IMAGE_HINTS.any { trimmed.contains(it, ignoreCase = true) }
    }

    /**
     * Pure Base64-URL decode for legacy Google News protobuf tokens (`CBMi...` / `CAIi...`).
     * Returns the embedded publisher URL when found and not pointing back to `news.google.com`.
     */
    fun decodeLegacyArticleToken(url: String): String? {
        val token = extractToken(url) ?: return null
        val padded = padBase64(token)
        val bytes = runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull() ?: return null
        val cleanAscii = buildString(bytes.size) {
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                if (c in 0x20..0x7E) append(c.toChar()) else append('\n')
            }
        }
        val candidate = EMBEDDED_URL_REGEX.findAll(cleanAscii)
            .map { it.value.trimEnd('.', ',', ';', ')', ']') }
            .firstOrNull { candidate ->
                val lower = candidate.lowercase()
                (lower.startsWith("https://") || lower.startsWith("http://")) &&
                    !lower.contains("news.google.com") &&
                    !lower.contains("google.com/rss") &&
                    candidate.length >= 16
            }
        return candidate
    }

    /**
     * Resolves a Google News wrapper URL to the real publisher URL when possible.
     * Always returns the original [url] safely on failure.
     */
    fun resolvePublisherUrl(url: String, httpClient: OkHttpClient): String {
        val trimmed = url.trim()
        if (!isGoogleNewsWrapperUrl(trimmed)) return trimmed

        decodeLegacyArticleToken(trimmed)?.let { return it }

        val fallbackId = extractToken(trimmed) ?: return trimmed
        return try {
            val pageReq = Request.Builder()
                .url(trimmed)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                .build()
            val html = httpClient.newCall(pageReq).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                if (!isGoogleNewsWrapperUrl(finalUrl) && finalUrl.startsWith("http")) {
                    return finalUrl
                }
                if (!resp.isSuccessful) return trimmed
                resp.body?.bytes()?.let { String(it.copyOf(minOf(it.size, 400_000)), StandardCharsets.UTF_8) }.orEmpty()
            }
            if (html.isBlank()) return trimmed

            val sg = SG_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return trimmed
            val ts = TS_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return trimmed
            val articleId = ID_REGEX.find(html)?.groupValues?.getOrNull(1)?.ifBlank { fallbackId } ?: fallbackId

            val innerJson = """["garturlreq",[["X","X",["X","X"],null,null,1,1,"US:en",null,1,null,null,null,null,null,0,1],"X","X",1,[1,1,1],1,1,null,0,0,null,0],"$articleId",$ts,"$sg"]"""
            val escapedInner = innerJson.replace("\\", "\\\\").replace("\"", "\\\"")
            val reqPayload = """[[["Fbv4je","$escapedInner",null,"generic"]]]"""

            val form = FormBody.Builder()
                .add("f.req", reqPayload)
                .build()
            val batchReq = Request.Builder()
                .url(BATCH_EXECUTE_URL)
                .post(form)
                .header("User-Agent", MOBILE_UA)
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .header("Referer", "https://news.google.com/")
                .build()
            val respText = httpClient.newCall(batchReq).execute().use { resp ->
                if (!resp.isSuccessful) return trimmed
                resp.body?.string().orEmpty()
            }
            val rawResolved = extractBatchExecuteUrl(respText) ?: return trimmed
            if (rawResolved.startsWith("http") && !isGoogleNewsWrapperUrl(rawResolved)) rawResolved else trimmed
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            FaserfLogger.d(TAG, "Unwrap failed for ${URLEncoder.encode(trimmed.take(80), "UTF-8")}: ${err.message}")
            trimmed
        }
    }

    internal fun extractBatchExecuteUrl(responseBody: String): String? {
        val raw = GART_RES_REGEX.find(responseBody)?.groupValues?.getOrNull(1) ?: return null
        return raw
            .replace("\\/", "/")
            .replace("\\\\u003d", "=")
            .replace("\\u003d", "=")
            .replace("\\\\u0026", "&")
            .replace("\\u0026", "&")
            .replace("\\\\u003f", "?")
            .replace("\\u003f", "?")
            .trim()
            .takeIf { it.startsWith("http") && !it.contains("news.google.com", ignoreCase = true) }
    }

    private fun extractToken(url: String): String? =
        TOKEN_REGEX.find(url.trim())?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    private fun padBase64(token: String): String {
        val rem = token.length % 4
        return if (rem == 0) token else token + "=".repeat(4 - rem)
    }
}
