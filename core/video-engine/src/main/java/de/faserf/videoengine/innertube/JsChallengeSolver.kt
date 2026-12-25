// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Clean-room interface for solving YouTube player `signatureCipher` (`s` + `sp` + `url`)
 * and throttling `n` query parameters without `libj2v8.so` (16 KB page-size safe).
 */
interface JsChallengeSolver : Closeable {
    suspend fun decipherSignature(signature: String, playerJsUrl: String = ""): String?
    suspend fun transformNParam(n: String, playerJsUrl: String = ""): String?

    suspend fun solveFormatUrl(
        url: String,
        signatureCipher: String? = null,
        playerJsUrl: String = "",
    ): String? {
        var resolvedUrl = url.trim()
        if (resolvedUrl.isEmpty() && !signatureCipher.isNullOrBlank()) {
            val cipherParams = parseQueryParams(signatureCipher)
            val baseUrl = cipherParams["url"].orEmpty().trim()
            val sig = cipherParams["s"].orEmpty()
            val sigParam = cipherParams["sp"].orEmpty().ifBlank { "signature" }
            if (baseUrl.isEmpty()) return null
            if (sig.isNotEmpty()) {
                val solvedSig = decipherSignature(sig, playerJsUrl) ?: return null
                resolvedUrl = appendOrReplaceQueryParam(baseUrl, sigParam, solvedSig)
            } else {
                resolvedUrl = baseUrl
            }
        }
        if (resolvedUrl.isEmpty()) return null
        val nValue = extractQueryParam(resolvedUrl, "n")
        if (!nValue.isNullOrEmpty()) {
            val transformed = transformNParam(nValue, playerJsUrl)
            if (!transformed.isNullOrEmpty() && transformed != nValue) {
                resolvedUrl = appendOrReplaceQueryParam(resolvedUrl, "n", transformed)
            }
        }
        return resolvedUrl
    }

    override fun close() = Unit

    companion object {
        private val PLAYER_JS_URL_REGEX = Regex("""(?:"jsUrl"\s*:\s*"|src=")(/s/player/[A-Za-z0-9_-]+/[^"]*base\.js)""")
        private val STS_REGEX = Regex("""signatureTimestamp\s*[:=]\s*(\d{4,6})""")
        private val SIG_NAME_REGEX = Regex("""\b([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*function\(\s*a\s*\)\s*\{\s*a\s*=\s*a\.split\(\s*""\s*\)""")
        private val N_NAME_REGEX = Regex("""\.get\("n"\)\)&&\(b=([A-Za-z_$][A-Za-z0-9_$]*)(?:\[(\d+)\])?\(b\)""")

        fun extractPlayerJsUrl(rawHtmlOrJson: String): String? {
            val rel = PLAYER_JS_URL_REGEX.find(rawHtmlOrJson)?.groupValues?.getOrNull(1) ?: return null
            return if (rel.startsWith("http")) rel else "https://www.youtube.com$rel"
        }

        fun extractSignatureTimestamp(playerJs: String): Int? =
            STS_REGEX.find(playerJs)?.groupValues?.getOrNull(1)?.toIntOrNull()

        fun extractSigFunctionName(playerJs: String): String? =
            SIG_NAME_REGEX.find(playerJs)?.groupValues?.getOrNull(1)

        fun extractNFunctionName(playerJs: String): String? {
            val m = N_NAME_REGEX.find(playerJs) ?: return null
            val name = m.groupValues[1]
            val idx = m.groupValues.getOrNull(2).orEmpty()
            return if (idx.isNotBlank()) "$name[$idx]" else name
        }

        fun parseQueryParams(raw: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val query = raw.substringAfter('?', raw)
            if (query.isBlank()) return out
            for (pair in query.split('&')) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val key = decodeUrl(pair.substring(0, idx))
                val value = decodeUrl(pair.substring(idx + 1))
                out[key] = value
            }
            return out
        }

        fun extractQueryParam(url: String, key: String): String? {
            val qIdx = url.indexOf('?')
            if (qIdx < 0) return null
            return parseQueryParams(url.substring(qIdx + 1))[key]
        }

        fun appendOrReplaceQueryParam(url: String, key: String, value: String): String {
            val base = url.substringBefore('?')
            val fragment = if ('#' in url) "#" + url.substringAfter('#') else ""
            val queryRaw = url.substringAfter('?', "").substringBefore('#')
            val params = parseQueryParams(queryRaw).toMutableMap()
            params[key] = value
            val encodedQuery = params.entries.joinToString("&") { (k, v) ->
                "${encodeUrl(k)}=${encodeUrl(v)}"
            }
            return "$base?$encodedQuery$fragment"
        }

        fun decodeUrl(value: String): String =
            runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)

        fun encodeUrl(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    }
}

/**
 * Pure-Kotlin JVM regex/transform fallback solver for `signatureCipher` actions and `n`-parameter
 * hooks with TTL-cached `base.js` retrieval. Safe for JVM unit tests and headless devices.
 */
open class RegexNTransformSolver(
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val scriptFetcher: (suspend (String) -> String?)? = null,
    private val nTransformHook: ((n: String, playerJs: String) -> String?)? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : JsChallengeSolver {
    private data class CachedScript(val url: String, val content: String, val fetchedAtMs: Long)

    internal data class CipherOp(val type: String, val arg: Int)

    @Volatile
    private var cachedScript: CachedScript? = null

    override suspend fun decipherSignature(signature: String, playerJsUrl: String): String? {
        if (signature.isBlank()) return null
        val script = fetchScriptIfAvailable(playerJsUrl) ?: return null
        val ops = extractCipherOperations(script)
        if (ops.isEmpty()) return null
        return applyCipherOperations(signature, ops)
    }

    override suspend fun transformNParam(n: String, playerJsUrl: String): String? {
        if (n.isBlank()) return null
        val script = fetchScriptIfAvailable(playerJsUrl).orEmpty()
        nTransformHook?.invoke(n, script)?.takeIf { it.isNotBlank() }?.let { return it }
        if (script.isBlank()) return n
        val ops = extractSimpleNStringOps(script)
        return if (ops.isNotEmpty()) applyCipherOperations(n, ops) else n
    }

    suspend fun extractSignatureTimestamp(playerJsUrl: String): Int? =
        fetchScriptIfAvailable(playerJsUrl)?.let(JsChallengeSolver::extractSignatureTimestamp)

    internal suspend fun fetchScriptIfAvailable(playerJsUrl: String): String? {
        val url = playerJsUrl.trim()
        if (url.isEmpty()) return null
        val now = clockMs()
        val current = cachedScript
        if (current != null && current.url == url && now - current.fetchedAtMs < cacheTtlMs) {
            return current.content
        }
        val fetched = scriptFetcher?.invoke(url) ?: withContext(Dispatchers.IO) {
            runCatching {
                httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    resp.body?.string()?.takeIf { it.isNotBlank() }
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed fetching player base.js: ${err.message}", err)
            }.getOrNull()
        }
        if (!fetched.isNullOrBlank()) {
            cachedScript = CachedScript(url, fetched, now)
        }
        return fetched
    }

    fun clearCache() {
        cachedScript = null
    }

    internal fun extractCipherOperations(playerJs: String): List<CipherOp> {
        val funcBodyMatch = SIG_FUNCTION_REGEX.find(playerJs) ?: return emptyList()
        val helperName = Regex("""([A-Za-z0-9_$]+)\.[A-Za-z0-9_$]+\(a,\d+\)""")
            .find(funcBodyMatch.groupValues[1])?.groupValues?.getOrNull(1) ?: return emptyList()
        val escapedHelper = Regex.escape(helperName)
        val helperBody = Regex("""var\s+$escapedHelper\s*=\s*\{(.*?)\};""", RegexOption.DOT_MATCHES_ALL)
            .find(playerJs)?.groupValues?.getOrNull(1) ?: return emptyList()

        val methodTypes = LinkedHashMap<String, String>()
        METHOD_ENTRY_REGEX.findAll(helperBody).forEach { m ->
            val methodName = m.groupValues[1]
            val body = m.groupValues[2]
            when {
                body.contains("splice(") -> methodTypes[methodName] = "splice"
                body.contains("reverse(") -> methodTypes[methodName] = "reverse"
                body.contains("length") && body.contains("%") -> methodTypes[methodName] = "swap"
            }
        }

        val callRegex = Regex("""$escapedHelper\.([A-Za-z0-9_$]+)\(a,(\d+)\)""")
        return callRegex.findAll(funcBodyMatch.groupValues[1]).mapNotNull { call ->
            val type = methodTypes[call.groupValues[1]] ?: return@mapNotNull null
            val arg = call.groupValues[2].toIntOrNull() ?: 0
            CipherOp(type, arg)
        }.toList()
    }

    private fun extractSimpleNStringOps(playerJs: String): List<CipherOp> {
        val block = Regex("""function\s*\([a-zA-Z0-9_$]+\)\s*\{[^}]*return\s+[a-zA-Z0-9_$]+\.join\(""\)\}""")
            .find(playerJs)?.value ?: return emptyList()
        return buildList {
            if (block.contains(".reverse()")) add(CipherOp("reverse", 0))
            Regex("""\.splice\(0,(\d+)\)""").find(block)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                add(CipherOp("splice", it))
            }
        }
    }

    private fun applyCipherOperations(input: String, ops: List<CipherOp>): String {
        val chars = input.toMutableList()
        for (op in ops) {
            if (chars.isEmpty()) break
            when (op.type) {
                "reverse" -> chars.reverse()
                "splice" -> {
                    val count = op.arg.coerceIn(0, chars.size)
                    repeat(count) { chars.removeAt(0) }
                }
                "swap" -> {
                    val idx = op.arg % chars.size
                    val tmp = chars[0]
                    chars[0] = chars[idx]
                    chars[idx] = tmp
                }
            }
        }
        return chars.joinToString("")
    }

    companion object {
        private const val TAG = "RegexNTransformSolver"
        const val DEFAULT_CACHE_TTL_MS: Long = 6L * 60L * 60L * 1000L
        private val SIG_FUNCTION_REGEX = Regex(
            """function\(\s*a\s*\)\s*\{\s*a\s*=\s*a\.split\(\s*""\s*\)\s*;(.*?)return\s+a\.join\(\s*""\s*\)\s*\}""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val METHOD_ENTRY_REGEX = Regex("""([A-Za-z0-9_$]+)\s*:\s*function\([^)]*\)\s*\{([^}]*)\}""")
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        }
    }
}
