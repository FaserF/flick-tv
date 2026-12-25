// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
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

/** Persistent config and paired LAN token vault for Phone Link. */
class PhoneLinkConfigStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val rng = SecureRandom()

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

    fun getPairedLanTokens(): Set<String> = prefs.getStringSet("lan_tokens", emptySet()).orEmpty()

    fun addPairedLanToken(token: String) {
        if (token.isBlank()) return
        val next = getPairedLanTokens().toMutableSet().apply { add(token) }
        prefs.edit().putStringSet("lan_tokens", next).apply()
    }

    fun isLanTokenValid(token: String): Boolean = token.isNotBlank() && token in getPairedLanTokens()

    fun getOrRotatePin(forceRotate: Boolean = false): String {
        val current = prefs.getString("pairing_pin", "").orEmpty()
        if (!forceRotate && current.length == 6) return current
        val pin = (100000 + rng.nextInt(900000)).toString()
        prefs.edit().putString("pairing_pin", pin).apply()
        PhoneLinkEventBus.updateStatus { it.copy(pairingPin = pin) }
        return pin
    }

    fun generateAuthToken(): String {
        val buf = ByteArray(24)
        rng.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "faserf_phone_link_prefs"

        fun normalizeHubUrl(raw: String): String = raw.trim().trimEnd('/')
    }
}
