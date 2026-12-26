package app.flick.tv

import android.net.Uri
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Handles incoming `orpheon://pass` and `mediahub://pass` QR invite deep links
 * and forwards parsed payloads to Media Hub `/api/v1/pass/receive`.
 */
object PassDeepLinkHandler {
    private val SUPPORTED_SCHEMES = setOf("mediahub", "orpheon")

    fun isPassUri(uri: Uri?): Boolean {
        if (uri == null) return false
        return uri.scheme?.lowercase() in SUPPORTED_SCHEMES && uri.host?.lowercase() == "pass"
    }

    internal fun isValidMediaHubUrl(raw: String): Boolean {
        val clean = raw.trim().trimEnd('/')
        if (clean.isEmpty() || clean.any { it.isWhitespace() || it.code < 0x20 }) return false
        val parsed = runCatching { URI(clean) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        if (parsed.host.isNullOrBlank() || parsed.rawUserInfo != null) return false
        return true
    }

    internal fun allowsBearerToken(raw: String): Boolean {
        val parsed = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        if (scheme == "https") return true
        if (scheme != "http") return false
        val host = parsed.host?.lowercase()?.trim('[', ']').orEmpty()
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) return true
        val parts = host.split('.')
        if (parts.size == 4) {
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            val c = parts[2].toIntOrNull() ?: return false
            val d = parts[3].toIntOrNull() ?: return false
            if (c !in 0..255 || d !in 0..255) return false
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
        }
        return false
    }

    fun parsePassParams(uri: Uri): JSONObject = JSONObject().apply {
        put("scheme", uri.scheme.orEmpty())
        put("version", uri.getQueryParameter("v") ?: "1")
        put("address", uri.getQueryParameter("a").orEmpty())
        put("public_key", uri.getQueryParameter("k").orEmpty())
        put("token", uri.getQueryParameter("t").orEmpty())
        put("name", uri.getQueryParameter("n").orEmpty())
        put("raw_uri", uri.toString())
    }

    fun handle(
        uri: Uri,
        configStore: EcosystemConfigStore,
        scope: CoroutineScope,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        val base = configStore.current.mediaHubUrl.trim().trimEnd('/')
        if (!isValidMediaHubUrl(base)) {
            FaserfLogger.w("PassDeepLink", "Rejected invalid or unconfigured mediaHubUrl")
            onComplete?.invoke(false)
            return
        }
        val payload = parsePassParams(uri)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val conn = (URL("$base/api/v1/pass/receive").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    instanceFollowRedirects = false
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/json")
                    val tok = configStore.current.mediaHubToken.trim()
                    if (tok.isNotBlank()) {
                        if (allowsBearerToken(base)) {
                            setRequestProperty("Authorization", "Bearer $tok")
                        } else {
                            FaserfLogger.w("PassDeepLink", "Withheld Bearer token over insecure mediaHubUrl")
                        }
                    }
                }
                try {
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.onFailure {
                FaserfLogger.w("PassDeepLink", "Pass receive failed: ${it.message}")
            }.getOrDefault(false)
            FaserfLogger.i("PassDeepLink", "Handled pass URI scheme=${uri.scheme} ok=$ok")
            onComplete?.invoke(ok)
        }
    }
}
