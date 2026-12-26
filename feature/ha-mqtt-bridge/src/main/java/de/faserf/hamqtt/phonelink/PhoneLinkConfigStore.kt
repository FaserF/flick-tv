// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PhoneLinkEvent(
    val type: String,
    val data: JSONObject,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class PhoneLinkStatus(
    val hubConnected: Boolean = false,
    val lanServerPort: Int = 0,
    val lanClientCount: Int = 0,
    val streamingActive: Boolean = false,
    val streamMode: String = "idle",
    val pairingPin: String = "",
    val lastMode: String = "standby",
)

/** In-process event bus connecting NotificationListener, Telephony receiver, and ScreenStreamer to transports. */
object PhoneLinkEventBus {
    private val _events = MutableSharedFlow<PhoneLinkEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<PhoneLinkEvent> = _events.asSharedFlow()

    private val _status = MutableStateFlow(PhoneLinkStatus())
    val status: StateFlow<PhoneLinkStatus> = _status.asStateFlow()

    private val ringLock = Any()
    private val debugRing = ArrayDeque<JSONObject>(100)
    private val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun emit(eventType: String, data: JSONObject) {
        _events.tryEmit(PhoneLinkEvent(type = eventType, data = data))
        log(eventType, data.optString("title").ifBlank { data.optString("summary") }.take(140))
    }

    fun updateStatus(transform: (PhoneLinkStatus) -> PhoneLinkStatus) {
        _status.value = transform(_status.value)
    }

    fun log(type: String, summary: String) {
        synchronized(ringLock) {
            if (debugRing.size >= 100) debugRing.removeFirst()
            debugRing.addLast(
                JSONObject()
                    .put("ts", isoFmt.format(Date()))
                    .put("type", type)
                    .put("summary", summary.take(240)),
            )
        }
    }

    fun getLogs(limit: Int = 100): JSONArray {
        val out = JSONArray()
        synchronized(ringLock) {
            debugRing.toList().asReversed().take(limit.coerceIn(1, 100)).forEach { out.put(it) }
        }
        return out
    }
}

/** Persistent config and encrypted, SHA-256-hashed paired LAN token vault for Phone Link. */
class PhoneLinkConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createEncryptedPrefs(appContext)
    private val rng = SecureRandom()

    @Volatile private var pairingPin: String = ""
    @Volatile private var pairingExpiresAtMs: Long = 0L
    @Volatile private var failedPairingAttempts: Int = 0
    @Volatile private var pairingLockoutUntilMs: Long = 0L

    init {
        migrateLegacyPrefsIfNeeded()
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    var autoClipboard: Boolean
        get() = prefs.getBoolean("auto_clipboard", false)
        set(value) = prefs.edit().putBoolean("auto_clipboard", value).apply()

    var hubUrl: String
        get() = prefs.getString("hub_url", "").orEmpty()
        set(value) = prefs.edit().putString("hub_url", value.trim().trimEnd('/')).apply()

    var hubToken: String
        get() = prefs.getString("hub_token", "").orEmpty()
        set(value) = prefs.edit().putString("hub_token", value.trim()).apply()

    var deviceId: String
        get() = prefs.getString("device_id", "").orEmpty().ifBlank {
            val generated = "android-${android.os.Build.MODEL.orEmpty().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')}"
            val safe = generated.ifBlank { "android-device" }
            prefs.edit().putString("device_id", safe).apply()
            safe
        }
        set(value) = prefs.edit().putString("device_id", value.trim()).apply()

    var mutedPackages: Set<String>
        get() = prefs.getStringSet("muted_packages", emptySet()).orEmpty()
        set(value) = prefs.edit().putStringSet("muted_packages", value).apply()

    fun syncFromEcosystem(hermesBaseUrl: String, hermesToken: String) {
        val normalizedUrl = normalizeHubUrl(hermesBaseUrl)
        if (hubUrl.isBlank() && normalizedUrl.isNotBlank()) {
            hubUrl = normalizedUrl
        }
        val cleanToken = hermesToken.trim()
        if (hubToken.isBlank() && cleanToken.isNotBlank()) {
            hubToken = cleanToken
        }
    }

    fun getPairedLanTokens(): Set<String> = prefs.getStringSet(KEY_LAN_TOKEN_HASHES, emptySet()).orEmpty()

    fun addPairedLanToken(token: String) {
        if (token.isBlank()) return
        val hashed = sha256Hex(token)
        val next = getPairedLanTokens().toMutableSet().apply { add(hashed) }
        prefs.edit().putStringSet(KEY_LAN_TOKEN_HASHES, next).apply()
    }

    fun isLanTokenValid(token: String): Boolean {
        if (token.isBlank()) return false
        val targetHash = sha256Hex(token)
        return getPairedLanTokens().any { stored ->
            MessageDigest.isEqual(stored.toByteArray(Charsets.UTF_8), targetHash.toByteArray(Charsets.UTF_8))
        }
    }

    @Synchronized
    fun isPairingWindowActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        pairingPin.length == 6 && nowMs < pairingExpiresAtMs && nowMs >= pairingLockoutUntilMs

    @Synchronized
    fun isPairingLockedOut(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < pairingLockoutUntilMs

    @Synchronized
    fun activePairingPin(): String = if (isPairingWindowActive()) pairingPin else ""

    @Synchronized
    fun recordPairingFailure(nowMs: Long = System.currentTimeMillis()) {
        failedPairingAttempts++
        if (failedPairingAttempts >= MAX_FAILED_PAIRING_ATTEMPTS) {
            failedPairingAttempts = 0
            pairingLockoutUntilMs = nowMs + PAIRING_LOCKOUT_MS
            closePairingWindow()
        }
    }

    @Synchronized
    fun resetPairingFailures() {
        failedPairingAttempts = 0
    }

    @Synchronized
    fun closePairingWindow() {
        pairingPin = ""
        pairingExpiresAtMs = 0L
        PhoneLinkEventBus.updateStatus { it.copy(pairingPin = "") }
    }

    @Synchronized
    fun getOrRotatePin(forceRotate: Boolean = false): String {
        val now = System.currentTimeMillis()
        if (!forceRotate && isPairingWindowActive(now)) return pairingPin
        val pin = (100000 + rng.nextInt(900000)).toString()
        pairingPin = pin
        pairingExpiresAtMs = now + PAIRING_WINDOW_TTL_MS
        failedPairingAttempts = 0
        PhoneLinkEventBus.updateStatus { it.copy(pairingPin = pin) }
        return pin
    }

    fun generateAuthToken(): String {
        val buf = ByteArray(24)
        rng.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    private fun migrateLegacyPrefsIfNeeded() {
        val legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val hasLegacy = legacy.all.isNotEmpty()
        val legacyPlainTokens = prefs.getStringSet(KEY_LEGACY_LAN_TOKENS, emptySet()).orEmpty()
        if (legacyPlainTokens.isNotEmpty()) {
            val hashed = getPairedLanTokens().toMutableSet().apply { legacyPlainTokens.forEach { add(sha256Hex(it)) } }
            prefs.edit().putStringSet(KEY_LAN_TOKEN_HASHES, hashed).remove(KEY_LEGACY_LAN_TOKENS).apply()
        }
        if (!hasLegacy || prefs.getBoolean(KEY_MIGRATED, false)) return
        val editor = prefs.edit()
        legacy.getString("hub_url", null)?.takeIf { it.isNotBlank() }?.let { editor.putString("hub_url", it) }
        legacy.getString("hub_token", null)?.takeIf { it.isNotBlank() }?.let { editor.putString("hub_token", it) }
        legacy.getString("device_id", null)?.takeIf { it.isNotBlank() }?.let { editor.putString("device_id", it) }
        legacy.getStringSet(KEY_LEGACY_LAN_TOKENS, null)?.takeIf { it.isNotEmpty() }?.let { toks ->
            val merged = getPairedLanTokens().toMutableSet().apply { toks.forEach { add(sha256Hex(it)) } }
            editor.putStringSet(KEY_LAN_TOKEN_HASHES, merged)
        }
        editor.putBoolean("enabled", legacy.getBoolean("enabled", true))
        editor.putBoolean("auto_clipboard", legacy.getBoolean("auto_clipboard", false))
        legacy.getStringSet("muted_packages", null)?.let { editor.putStringSet("muted_packages", it) }
        editor.putBoolean(KEY_MIGRATED, true).apply()
        legacy.edit().clear().apply()
    }

    companion object {
        private const val TAG = "PhoneLinkConfigStore"
        private const val PREFS_NAME = "faserf_phone_link_prefs_enc"
        private const val LEGACY_PREFS_NAME = "faserf_phone_link_prefs"
        private const val KEY_LAN_TOKEN_HASHES = "lan_tokens_sha256"
        private const val KEY_LEGACY_LAN_TOKENS = "lan_tokens"
        private const val KEY_MIGRATED = "migrated_from_legacy"
        private const val PAIRING_WINDOW_TTL_MS = 10 * 60 * 1000L
        private const val MAX_FAILED_PAIRING_ATTEMPTS = 5
        private const val PAIRING_LOCKOUT_MS = 5 * 60 * 1000L

        fun normalizeHubUrl(raw: String): String = raw.trim().trimEnd('/')

        internal fun sha256Hex(input: String): String =
            MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        private fun createEncryptedPrefs(context: Context): SharedPreferences =
            runCatching {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; falling back to private prefs", err)
            }.getOrElse {
                context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            }
    }
}
