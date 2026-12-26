package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Exchanges single-use Media Hub OIDC handoff codes via `/api/v1/auth/native-claim?format=json`
 * and launches external browser OIDC sign-in for Phone mode.
 */
object NativeAuthClaimClient {
    internal const val STATE_TTL_MS = 5 * 60 * 1_000L
    private val secureRandom = SecureRandom()
    private val stateLock = Any()

    @Volatile
    private var pendingAuthState: String? = null

    @Volatile
    private var pendingAuthExpiresAtMs: Long = 0L

    internal fun issuePendingAuthState(nowMs: Long = System.currentTimeMillis()): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        synchronized(stateLock) {
            pendingAuthState = nonce
            pendingAuthExpiresAtMs = nowMs + STATE_TTL_MS
        }
        return nonce
    }

    internal fun consumeValidAuthState(receivedState: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        val candidate = receivedState?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        val expected: String
        val expiresAt: Long
        synchronized(stateLock) {
            expected = pendingAuthState ?: return false
            expiresAt = pendingAuthExpiresAtMs
            if (nowMs > expiresAt) {
                pendingAuthState = null
                pendingAuthExpiresAtMs = 0L
                return false
            }
            val matches = MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                candidate.toByteArray(Charsets.UTF_8),
            )
            if (matches) {
                pendingAuthState = null
                pendingAuthExpiresAtMs = 0L
            }
            return matches
        }
    }

    internal fun clearPendingAuthState() {
        synchronized(stateLock) {
            pendingAuthState = null
            pendingAuthExpiresAtMs = 0L
        }
    }

    fun handleCallback(
        uri: Uri?,
        configStore: EcosystemConfigStore,
        scope: CoroutineScope,
        onPluginSync: () -> Unit,
    ) {
        if (uri == null) return
        val directToken = uri.getQueryParameter("token")?.takeIf { it.isNotBlank() }
        val code = uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }
        val state = uri.getQueryParameter("state")
        val scheme = uri.scheme.orEmpty()

        if (directToken == null && code == null) return
        if (!consumeValidAuthState(state)) {
            FaserfLogger.w("AuthCallback", "Rejected unsolicited or expired auth callback for scheme=$scheme")
            return
        }

        if (directToken != null) {
            if (scheme == "mediahub") {
                configStore.update { it.copy(mediaHubToken = directToken) }
                onPluginSync()
            } else {
                configStore.update { it.copy(haToken = directToken) }
            }
            FaserfLogger.i("AuthCallback", "Stored direct auth token for scheme=$scheme")
            return
        }

        if (code == null) return
        if (scheme == "mediahub") {
            val base = configStore.current.mediaHubUrl.trimEnd('/')
            if (base.isBlank()) return
            scope.launch(Dispatchers.IO) {
                val exchanged = exchangeNativeCode(base, code)
                if (exchanged != null) {
                    configStore.update { it.copy(mediaHubToken = exchanged) }
                    onPluginSync()
                    FaserfLogger.i("AuthCallback", "Exchanged native handoff code for device token")
                } else {
                    FaserfLogger.w("AuthCallback", "Failed to exchange native handoff code")
                }
            }
        } else {
            configStore.update { it.copy(haToken = code) }
            FaserfLogger.i("AuthCallback", "Stored auth callback token for scheme=$scheme")
        }
    }

    internal fun exchangeNativeCode(baseUrl: String, code: String): String? = runCatching {
        val encoded = URLEncoder.encode(code, "UTF-8")
        val conn = (URL("$baseUrl/api/v1/auth/native-claim?code=$encoded&format=json").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            if (!json.optBoolean("ok", false)) return@runCatching null
            json.optString("access_token").ifBlank { json.optString("token") }.takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun launchExternalOidcLogin(context: Context, baseUrl: String) {
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isBlank()) return
        val state = issuePendingAuthState()
        val next = URLEncoder.encode("/api/v1/auth/native-handoff?next=/", "UTF-8")
        val encodedState = URLEncoder.encode(state, "UTF-8")
        val authUri = Uri.parse("$clean/oidc/authorize?next=$next&state=$encodedState")
        val intent = Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                clearPendingAuthState()
                FaserfLogger.w("AuthCallback", "External OIDC browser launch failed: ${it.message}")
            }
    }
}
