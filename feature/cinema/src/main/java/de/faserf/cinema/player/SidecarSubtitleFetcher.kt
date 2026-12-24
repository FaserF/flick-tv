package de.faserf.cinema.player

import android.content.Context
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import de.faserf.cinema.state.CinemaHttpClients
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Fetches remote sidecar subtitle files (`.srt`, `.ass`, `.vtt`, etc.) locally into cacheDir
 * before calling mpv `sub-add`.
 *
 * Credentials in [headers] are attached ONLY when the subtitle URL (and every redirect hop)
 * shares the same origin as [streamUrl].
 */
class SidecarSubtitleFetcher(
    context: Context,
    baseClient: OkHttpClient = CinemaHttpClients.base,
) {
    private val cacheDir = File(context.applicationContext.cacheDir, SUBTITLE_CACHE_DIR)
    private val unredirectedClient: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val prepareMutex = Mutex()
    private var prepared = false

    suspend fun fetch(
        subtitleUrl: String,
        streamUrl: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String? {
        if (!subtitleUrl.startsWith("http://", ignoreCase = true) &&
            !subtitleUrl.startsWith("https://", ignoreCase = true)
        ) {
            return subtitleUrl
        }
        return try {
            val body = withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.IO) {
                    downloadWithSafeRedirects(subtitleUrl, streamUrl, headers)
                }
            }
            if (body == null) {
                FaserfLogger.w(TAG, "Subtitle fetch timed out after ${timeoutMs}ms: $subtitleUrl")
                null
            } else {
                withContext(Dispatchers.IO) { saveLocally(subtitleUrl, body) }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Subtitle fetch failed; playing without sidecar: $subtitleUrl", ex)
            null
        }
    }

    private fun downloadWithSafeRedirects(
        startUrl: String,
        streamUrl: String,
        initialHeaders: Map<String, String>,
    ): ByteArray {
        val originUrl = streamUrl.toHttpUrlOrNull()
        var currentUrl = startUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid subtitle URL: $startUrl")
        var sentHeaders = if (originUrl != null && sameOrigin(currentUrl, originUrl)) {
            initialHeaders
        } else {
            emptyMap()
        }
        repeat(MAX_REDIRECTS + 1) {
            val reqBuilder = Request.Builder().url(currentUrl).get()
            sentHeaders.forEach { (k, v) -> if (k.isNotBlank()) reqBuilder.header(k, v) }
            unredirectedClient.newCall(reqBuilder.build()).execute().use { resp ->
                val location = resp.header("Location")
                if (resp.code in REDIRECT_CODES && !location.isNullOrBlank()) {
                    val target = currentUrl.resolve(location)
                        ?: throw IllegalStateException("Unsupported redirect target: $location")
                    if (originUrl == null || !sameOrigin(target, originUrl)) {
                        sentHeaders = sentHeaders.filterKeys { !isCredentialHeader(it) }
                    }
                    currentUrl = target
                    return@use
                }
                if (!resp.isSuccessful) throw IllegalStateException("Subtitle HTTP ${resp.code}")
                val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty subtitle body")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BYTES) throw IllegalStateException("Subtitle exceeds $MAX_BYTES bytes")
                    out.write(buf, 0, read)
                }
                return out.toByteArray()
            }
        }
        throw IllegalStateException("More than $MAX_REDIRECTS redirects fetching subtitle")
    }

    private suspend fun saveLocally(url: String, body: ByteArray): String {
        prepareMutex.withLock {
            if (!prepared) {
                if (cacheDir.exists()) cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
                cacheDir.mkdirs()
                prepared = true
            }
        }
        val ext = extractExtension(url)
        val outFile = File(cacheDir, "${UUID.randomUUID()}$ext")
        outFile.writeBytes(body)
        return outFile.absolutePath
    }

    private fun sameOrigin(a: okhttp3.HttpUrl, b: okhttp3.HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port

    private fun isCredentialHeader(name: String): Boolean {
        val lower = name.lowercase()
        return lower == "authorization" ||
            lower == "x-emby-token" ||
            lower == "x-mediabrowser-token" ||
            lower == "x-emby-authorization" ||
            lower == "cookie"
    }

    companion object {
        private const val TAG = "SidecarSubtitleFetcher"
        private const val SUBTITLE_CACHE_DIR = "cinema-sidecar-subtitles"
        private const val MAX_REDIRECTS = 5
        private const val MAX_BYTES = 32L * 1024L * 1024L
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val EXTRACTION_TIMEOUT_MS = 180_000L
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val EXT_REGEX = Regex("""\.([A-Za-z0-9]{2,4})$""")

        fun extractExtension(url: String): String {
            val clean = url.substringBefore('?').substringBefore('#')
            return EXT_REGEX.find(clean)?.value.orEmpty()
        }
    }
}
