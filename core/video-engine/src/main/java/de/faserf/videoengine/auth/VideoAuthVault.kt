// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

interface VideoKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class InMemoryVideoKeyValueStore : VideoKeyValueStore {
    private val map = HashMap<String, String>()
    override fun getString(key: String): String? = synchronized(map) { map[key] }
    override fun putString(key: String, value: String) { synchronized(map) { map[key] = value } }
    override fun remove(key: String) { synchronized(map) { map.remove(key) } }
}

class SharedPrefsVideoKeyValueStore(private val prefs: SharedPreferences) : VideoKeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun remove(key: String) { prefs.edit().remove(key).apply() }

    companion object {
        fun createEncrypted(context: Context, prefsName: String = "faserf_video_vault"): VideoKeyValueStore {
            val appCtx = context.applicationContext
            val prefs = runCatching {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appCtx,
                    prefsName,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }.onFailure { err ->
                FaserfLogger.w("VideoKeyValueStore", "EncryptedSharedPreferences unavailable; using private prefs: ${err.message}", err)
            }.getOrElse {
                appCtx.getSharedPreferences("${prefsName}_fallback", Context.MODE_PRIVATE)
            }
            return SharedPrefsVideoKeyValueStore(prefs)
        }
    }
}

/** TV OAuth Device-Code auth vault with multi-account switching, encrypted persistence, and sync serialization. */
class VideoAuthVault(
    private val store: VideoKeyValueStore = InMemoryVideoKeyValueStore(),
    private val httpClient: OkHttpClient = defaultClient,
    private val deviceCodeUrl: String = DEFAULT_DEVICE_CODE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL,
    private val scope: String = DEFAULT_SCOPE,
) {
    fun currentSession(): VideoAuthSession? =
        store.getString(KEY_SESSION)?.takeIf { it.isNotBlank() }?.let(::decodeSession)

    fun listAccounts(): List<VideoAuthSession> {
        val raw = store.getString(KEY_ACCOUNTS)
        val parsed = if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        decodeSession(obj.toString())?.let { if (it.isValid) add(it) }
                    }
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed decoding accounts list: ${err.message}", err)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        if (parsed.isNotEmpty()) return parsed
        val legacy = currentSession() ?: return emptyList()
        return if (legacy.isValid) listOf(legacy) else emptyList()
    }

    fun activeAccountId(): String? =
        store.getString(KEY_ACTIVE_ACCOUNT)?.takeIf { it.isNotBlank() }
            ?: currentSession()?.resolvedAccountId

    fun saveSession(session: VideoAuthSession) {
        val id = session.resolvedAccountId
        val normalized = if (session.accountId.isBlank()) session.copy(accountId = id) else session
        val updated = listAccounts().filterNot { it.resolvedAccountId.equals(id, ignoreCase = true) } + normalized
        persistAccounts(updated, activeId = id)
    }

    fun switchAccount(accountId: String): VideoAuthSession? {
        val target = listAccounts().firstOrNull { it.resolvedAccountId.equals(accountId.trim(), ignoreCase = true) }
            ?: return null
        store.putString(KEY_ACTIVE_ACCOUNT, target.resolvedAccountId)
        store.putString(KEY_SESSION, encodeSession(target).toString())
        return target
    }

    fun removeAccount(accountId: String): Boolean {
        val cleanId = accountId.trim()
        val accounts = listAccounts()
        val remaining = accounts.filterNot { it.resolvedAccountId.equals(cleanId, ignoreCase = true) }
        if (remaining.size == accounts.size) return false
        val wasActive = activeAccountId()?.equals(cleanId, ignoreCase = true) == true
        if (remaining.isEmpty()) {
            signOut()
        } else {
            val nextActive = if (wasActive) remaining.first().resolvedAccountId else activeAccountId() ?: remaining.first().resolvedAccountId
            persistAccounts(remaining, activeId = nextActive)
        }
        return true
    }

    fun signOut() {
        store.remove(KEY_SESSION)
        store.remove(KEY_ACCOUNTS)
        store.remove(KEY_ACTIVE_ACCOUNT)
    }

    fun exportSyncJson(): String {
        val session = currentSession() ?: return "{}"
        val encoded = encodeSession(session)
        val accounts = listAccounts()
        if (accounts.size > 1) {
            encoded.put("active_account_id", session.resolvedAccountId)
            encoded.put("accounts", JSONArray().apply { accounts.forEach { put(encodeSession(it)) } })
        }
        return encoded.toString()
    }

    fun importSyncJson(rawJson: String): VideoAuthSession? {
        if (rawJson.isBlank() || rawJson.trim() == "{}") return null
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val accountsArr = root.optJSONArray("accounts")
        if (accountsArr != null && accountsArr.length() > 0) {
            val imported = buildList {
                for (i in 0 until accountsArr.length()) {
                    val obj = accountsArr.optJSONObject(i) ?: continue
                    decodeSession(obj.toString())?.let { if (it.isValid) add(it) }
                }
            }
            if (imported.isEmpty()) return null
            val desiredActive = root.optString("active_account_id").ifBlank { root.optString("activeAccountId") }
            val active = imported.firstOrNull { it.resolvedAccountId.equals(desiredActive, ignoreCase = true) } ?: imported.first()
            persistAccounts(imported, activeId = active.resolvedAccountId)
            return active
        }
        val decoded = decodeSession(rawJson) ?: return null
        if (!decoded.isValid) return null
        saveSession(decoded)
        return decoded
    }

    private fun persistAccounts(accounts: List<VideoAuthSession>, activeId: String) {
        val arr = JSONArray().apply { accounts.forEach { put(encodeSession(it)) } }
        store.putString(KEY_ACCOUNTS, arr.toString())
        val active = accounts.firstOrNull { it.resolvedAccountId.equals(activeId, ignoreCase = true) } ?: accounts.firstOrNull()
        if (active != null) {
            store.putString(KEY_ACTIVE_ACCOUNT, active.resolvedAccountId)
            store.putString(KEY_SESSION, encodeSession(active).toString())
        } else {
            store.remove(KEY_ACTIVE_ACCOUNT)
            store.remove(KEY_SESSION)
        }
    }

    suspend fun startDeviceCodeFlow(clientId: String): DeviceCodeChallenge? = withContext(Dispatchers.IO) {
        if (clientId.isBlank()) return@withContext null
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("scope", scope)
            .build()
        val req = Request.Builder().url(deviceCodeUrl).post(form).build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "Device code flow HTTP ${resp.code}")
                    return@withContext null
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                DeviceCodeChallenge(
                    deviceCode = obj.getString("device_code"),
                    userCode = obj.getString("user_code"),
                    verificationUrl = obj.optString("verification_url", obj.optString("verification_uri", "https://www.google.com/device")),
                    expiresInSec = obj.optInt("expires_in", 1800),
                    intervalSec = obj.optInt("interval", 5),
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Device code start failed: ${err.message}", err)
        }.getOrNull()
    }

    suspend fun pollDeviceToken(
        clientId: String,
        clientSecret: String,
        deviceCode: String,
    ): VideoAuthSession? = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("client_secret", clientSecret.trim())
            .add("code", deviceCode.trim())
            .add("grant_type", "http://oauth.net/grant_type/device/1.0")
            .build()
        val req = Request.Builder().url(tokenUrl).post(form).build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    FaserfLogger.d(TAG, "Device token poll pending/error HTTP ${resp.code}")
                    return@withContext null
                }
                val obj = JSONObject(body)
                if (obj.has("error") || !obj.has("access_token")) return@withContext null
                val now = System.currentTimeMillis() / 1000L
                val session = VideoAuthSession(
                    accessToken = obj.getString("access_token"),
                    refreshToken = obj.optString("refresh_token", ""),
                    expiresAtEpochSec = now + obj.optLong("expires_in", 3600L),
                    tokenType = obj.optString("token_type", "Bearer"),
                    scope = obj.optString("scope", scope),
                    clientId = clientId.trim(),
                    clientSecret = clientSecret.trim(),
                    updatedAtEpochSec = now,
                )
                saveSession(session)
                session
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Device token poll failed: ${err.message}", err)
        }.getOrNull()
    }

    suspend fun refreshAccessToken(session: VideoAuthSession? = currentSession()): VideoAuthSession? =
        withContext(Dispatchers.IO) {
            val active = session ?: return@withContext null
            if (active.refreshToken.isBlank() || active.clientId.isBlank()) return@withContext null
            val formBuilder = FormBody.Builder()
                .add("client_id", active.clientId)
                .add("refresh_token", active.refreshToken)
                .add("grant_type", "refresh_token")
            if (active.clientSecret.isNotBlank()) formBuilder.add("client_secret", active.clientSecret)
            val req = Request.Builder().url(tokenUrl).post(formBuilder.build()).build()
            runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        FaserfLogger.w(TAG, "OAuth refresh HTTP ${resp.code}")
                        return@withContext null
                    }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val access = obj.optString("access_token")
                    if (access.isBlank()) return@withContext null
                    val now = System.currentTimeMillis() / 1000L
                    val updated = active.copy(
                        accessToken = access,
                        expiresAtEpochSec = now + obj.optLong("expires_in", 3600L),
                        tokenType = obj.optString("token_type", active.tokenType),
                        updatedAtEpochSec = now,
                    )
                    saveSession(updated)
                    updated
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "OAuth token refresh failed: ${err.message}", err)
            }.getOrNull()
        }

    companion object {
        private const val TAG = "VideoAuthVault"
        private const val KEY_SESSION = "youtube_oauth_session"
        private const val KEY_ACCOUNTS = "youtube_oauth_accounts"
        private const val KEY_ACTIVE_ACCOUNT = "youtube_oauth_active_account"
        const val DEFAULT_DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code"
        const val DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val DEFAULT_SCOPE = "https://www.googleapis.com/auth/youtube.readonly"

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        }

        fun encodeSession(s: VideoAuthSession): JSONObject = JSONObject().apply {
            put("access_token", s.accessToken)
            put("refresh_token", s.refreshToken)
            put("expires_at", s.expiresAtEpochSec)
            put("token_type", s.tokenType)
            put("scope", s.scope)
            put("account_name", s.accountName)
            put("account_email", s.accountEmail)
            if (s.avatarUrl.isNotBlank()) put("avatar_url", s.avatarUrl)
            put("account_id", s.resolvedAccountId)
            put("client_id", s.clientId)
            if (s.clientSecret.isNotBlank()) put("client_secret", s.clientSecret)
            put("updated_at", s.updatedAtEpochSec)
        }

        fun decodeSession(raw: String): VideoAuthSession? = runCatching {
            val obj = JSONObject(raw)
            VideoAuthSession(
                accessToken = obj.optString("access_token", ""),
                refreshToken = obj.optString("refresh_token", ""),
                expiresAtEpochSec = obj.optLong("expires_at", 0L),
                tokenType = obj.optString("token_type", "Bearer"),
                scope = obj.optString("scope", ""),
                accountName = obj.optString("account_name", obj.optString("accountName", "")),
                accountEmail = obj.optString("account_email", obj.optString("accountEmail", "")),
                avatarUrl = obj.optString("avatar_url", obj.optString("avatarUrl", "")),
                accountId = obj.optString("account_id", obj.optString("accountId", "")),
                clientId = obj.optString("client_id", ""),
                clientSecret = obj.optString("client_secret", ""),
                updatedAtEpochSec = obj.optLong("updated_at", 0L),
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed decoding VideoAuthSession JSON: ${err.message}", err)
        }.getOrNull()
    }
}
