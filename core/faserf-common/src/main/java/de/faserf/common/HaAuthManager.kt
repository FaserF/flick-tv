package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

data class HaUserSession(
    val subject: String,
    val displayName: String,
    val accessToken: String,
    val role: String = "member",
)

data class TvQrPairSession(
    val token: String,
    val userCode: String,
    val approveUrl: String,
    val qrPngBase64: String,
)

/**
 * Unified Home Assistant Auth client (OIDC/PKCE, LLAT, TV QR pairing) matching
 * `repo-template` v8 `shared/ecosystem/ha-auth-spec.json`.
 */
class HaAuthManager(
    private val configStore: EcosystemConfigStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    data class PkcePair(val verifier: String, val challenge: String)

    fun generatePkce(): PkcePair {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return PkcePair(verifier, challenge)
    }

    fun callbackUri(applicationId: String): String = "$applicationId://auth-callback"

    fun buildAuthorizeUrl(
        haBaseUrl: String,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String? = null,
    ): String {
        val base = haBaseUrl.trimEnd('/')
        val params = linkedMapOf(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "state" to state,
        )
        if (!codeChallenge.isNullOrBlank()) {
            params["code_challenge"] = codeChallenge
            params["code_challenge_method"] = "S256"
        }
        val query = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$base/auth/authorize?$query"
    }

    fun buildHassTokensScript(haBaseUrl: String, token: String): String {
        if (haBaseUrl.isBlank() || token.isBlank()) return ""
        val cleanBase = haBaseUrl.trimEnd('/')
        val payload = JSONObject().apply {
            put("hassUrl", cleanBase)
            put("clientId", cleanBase)
            put("access_token", token)
            put("token_type", "Bearer")
            put("expires_in", 315360000)
            put("expires", System.currentTimeMillis() + 315360000_000L)
        }
        return "try{localStorage.setItem('hassTokens', ${JSONObject.quote(payload.toString())});}catch(e){}"
    }

    suspend fun startTvQrPairing(baseUrl: String): Result<TvQrPairSession> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/auth/tv/pair/start")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("QR pair start HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                TvQrPairSession(
                    token = obj.getString("token"),
                    userCode = obj.optString("user_code"),
                    approveUrl = obj.optString("approve_url"),
                    qrPngBase64 = obj.optString("qr_png_base64"),
                )
            }
        }
    }

    suspend fun pollTvQrPairing(baseUrl: String, pairToken: String): Result<HaUserSession?> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("token", pairToken).toString()
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/auth/tv/pair/poll")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optString("status") != "approved") return@use null
                val access = obj.optString("access_token").ifBlank { obj.optString("token") }
                if (access.isBlank()) return@use null
                val session = HaUserSession(
                    subject = obj.optString("user_id", "ha-user"),
                    displayName = obj.optString("display_name", "Home Assistant"),
                    accessToken = access,
                    role = obj.optString("role", "member"),
                )
                configStore.update { it.copy(mediaHubUrl = baseUrl.trimEnd('/'), mediaHubToken = access) }
                session
            }
        }
    }
}
