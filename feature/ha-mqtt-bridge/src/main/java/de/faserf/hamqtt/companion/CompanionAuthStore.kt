package de.faserf.hamqtt.companion

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

data class PairedDeviceToken(
    val deviceId: String,
    val bearerToken: String,
    val deviceName: String,
)

data class PairedDeviceInfo(
    val id: String,
    val name: String,
    val ip: String,
    val pairedAtMs: Long,
    val lastSeenMs: Long,
)

/**
 * Pairing PIN, one-scan QR secret, and hashed Bearer-token store for the
 * TV Companion Server access control ("Who has access").
 */
class CompanionAuthStore(
    context: Context,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val rng = SecureRandom()

    @Volatile
    var pairingPin: String = ""
        private set

    @Volatile
    var qrSecret: String = ""
        private set

    @Volatile
    var pairingExpiresAtMs: Long = 0L
        private set

    @Volatile
    private var failedAttempts: Int = 0

    @Volatile
    private var lockoutUntilMs: Long = 0L

    @Synchronized
    fun isPairingActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        pairingPin.isNotBlank() && qrSecret.isNotBlank() && nowMs < pairingExpiresAtMs && nowMs >= lockoutUntilMs

    @Synchronized
    fun isLockedOut(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < lockoutUntilMs

    @Synchronized
    fun openPairingWindow(): Pair<String, String> = rotatePairingSession()

    @Synchronized
    fun closePairingWindow() {
        pairingPin = ""
        qrSecret = ""
        pairingExpiresAtMs = 0L
    }

    @Synchronized
    fun ensureActivePairingSession(): Pair<String, String> {
        val now = System.currentTimeMillis()
        if (!isPairingActive(now)) {
            rotatePairingSession()
        }
        return pairingPin to qrSecret
    }

    @Synchronized
    fun rotatePairingSession(): Pair<String, String> {
        val pinNum = rng.nextInt(1_000_000)
        pairingPin = "%06d".format(pinNum)
        val secretBytes = ByteArray(16).also(rng::nextBytes)
        qrSecret = secretBytes.joinToString("") { "%02x".format(it) }
        pairingExpiresAtMs = System.currentTimeMillis() + PAIRING_TTL_MS
        failedAttempts = 0
        return pairingPin to qrSecret
    }

    @Synchronized
    fun pairWithCredential(credential: String, deviceName: String, remoteIp: String): PairedDeviceToken? {
        val now = System.currentTimeMillis()
        if (now < lockoutUntilMs) return null
        if (!isPairingActive(now)) return null
        val clean = credential.trim()
        if (clean.isEmpty()) return null
        val pinMatch = constantTimeEquals(clean, pairingPin)
        val qrMatch = constantTimeEquals(clean.lowercase(), qrSecret.lowercase())
        if (!pinMatch && !qrMatch) {
            failedAttempts++
            if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                failedAttempts = 0
                lockoutUntilMs = now + LOCKOUT_MS
                closePairingWindow()
            }
            return null
        }

        failedAttempts = 0
        closePairingWindow()

        val tokenBytes = ByteArray(32).also(rng::nextBytes)
        val bearer = tokenBytes.joinToString("") { "%02x".format(it) }
        val deviceId = UUID.randomUUID().toString().take(8)
        val safeName = deviceName.trim().take(48).ifBlank { "Companion Device" }
        val arr = readEntries()
        arr.put(
            JSONObject()
                .put("id", deviceId)
                .put("name", safeName)
                .put("ip", remoteIp.take(64))
                .put("hash", sha256Hex(bearer))
                .put("paired_at", now)
                .put("last_seen", now),
        )
        writeEntries(arr)
        return PairedDeviceToken(deviceId, bearer, safeName)
    }

    @Synchronized
    fun authenticate(bearerToken: String?, remoteIp: String): PairedDeviceInfo? {
        val token = bearerToken?.trim().orEmpty()
        if (token.length < 32) return null
        val hash = sha256Hex(token)
        val arr = readEntries()
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (constantTimeEquals(hash, obj.optString("hash"))) {
                val prevSeen = obj.optLong("last_seen", 0L)
                if (now - prevSeen > 15_000L || obj.optString("ip") != remoteIp) {
                    obj.put("last_seen", now)
                    if (remoteIp.isNotBlank()) obj.put("ip", remoteIp.take(64))
                    writeEntries(arr)
                }
                return PairedDeviceInfo(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    ip = obj.optString("ip"),
                    pairedAtMs = obj.optLong("paired_at", now),
                    lastSeenMs = obj.optLong("last_seen", now),
                )
            }
        }
        return null
    }

    @Synchronized
    fun listDevices(): JSONArray {
        val arr = readEntries()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.put(
                JSONObject()
                    .put("id", obj.optString("id"))
                    .put("name", obj.optString("name"))
                    .put("ip", obj.optString("ip"))
                    .put("paired_at", obj.optLong("paired_at", 0L))
                    .put("last_seen", obj.optLong("last_seen", 0L)),
            )
        }
        return out
    }

    @Synchronized
    fun deviceCount(): Int = readEntries().length()

    @Synchronized
    fun revoke(deviceId: String): Boolean {
        val arr = readEntries()
        val kept = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == deviceId) removed = true else kept.put(obj)
        }
        if (removed) writeEntries(kept)
        return removed
    }

    @Synchronized
    fun revokeAll() {
        writeEntries(JSONArray())
    }

    private fun readEntries(): JSONArray =
        runCatching { JSONArray(prefs.getString(KEY_DEVICES, "[]") ?: "[]") }.getOrDefault(JSONArray())

    private fun writeEntries(arr: JSONArray) {
        prefs.edit().putString(KEY_DEVICES, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "faserf_companion_auth"
        private const val KEY_DEVICES = "paired_devices"
        private const val PAIRING_TTL_MS = 10 * 60 * 1000L
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val LOCKOUT_MS = 5 * 60 * 1000L

        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        internal fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
            return diff == 0
        }
    }
}
