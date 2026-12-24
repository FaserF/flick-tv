package app.flick.tv

import android.net.Uri
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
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
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) {
            onComplete?.invoke(false)
            return
        }
        val payload = parsePassParams(uri)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val conn = (URL("$base/api/v1/pass/receive").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/json")
                    val tok = configStore.current.mediaHubToken.trim()
                    if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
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
