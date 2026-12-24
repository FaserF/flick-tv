// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingSource
import de.faserf.messaginghub.core.MessengerApp
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * On-device encrypted ring buffer retaining the latest [MAX_MESSAGES] messages across
 * conversation threads. Uses Android `EncryptedSharedPreferences` (`AES256_SIV` / `AES256_GCM`)
 * when available, with an authenticated AES-256-GCM fallback for keystore-less environments.
 */
class EncryptedMessagingRingBuffer internal constructor(
    private val storage: StorageBackend,
) {
    constructor(context: Context, prefsName: String = DEFAULT_PREFS_NAME) : this(
        createAndroidStorage(context.applicationContext, prefsName),
    )

    internal interface StorageBackend {
        fun read(): String?
        fun write(payload: String)
        fun clear()
    }

    private val lock = Any()

    fun recordAll(threads: List<ConversationThread>) {
        if (threads.isEmpty()) return
        synchronized(lock) {
            val merged = LinkedHashMap<String, ConversationThread>()
            loadUnlocked().forEach { merged[it.threadId] = it }
            threads.forEach { incoming ->
                val existing = merged[incoming.threadId]
                val combinedMessages = if (existing == null) {
                    incoming.messages
                } else {
                    (existing.messages + incoming.messages)
                        .distinctBy { "${it.timestampMs}:${it.sender}:${it.text}" }
                        .sortedBy { it.timestampMs }
                }
                merged[incoming.threadId] = incoming.copy(
                    messages = combinedMessages,
                    lastTimestampMs = maxOf(
                        incoming.lastTimestampMs,
                        existing?.lastTimestampMs ?: 0L,
                        combinedMessages.maxOfOrNull { it.timestampMs } ?: 0L,
                    ),
                )
            }
            val capped = enforceMessageCap(merged.values.toList(), MAX_MESSAGES)
            saveUnlocked(capped)
        }
    }

    fun snapshot(): List<ConversationThread> = synchronized(lock) { loadUnlocked() }

    fun clear() = synchronized(lock) { storage.clear() }

    private fun loadUnlocked(): List<ConversationThread> {
        val raw = storage.read()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    decodeThread(arr.optJSONObject(i) ?: continue)?.let(::add)
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed decoding encrypted messaging ring buffer", err)
        }.getOrDefault(emptyList())
    }

    private fun saveUnlocked(threads: List<ConversationThread>) {
        runCatching {
            val arr = JSONArray()
            threads.forEach { arr.put(encodeThread(it)) }
            storage.write(arr.toString())
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed writing encrypted messaging ring buffer", err)
        }
    }

    private fun encodeThread(thread: ConversationThread): JSONObject = JSONObject().apply {
        put("thread_id", thread.threadId)
        put("app", thread.app.wireName)
        put("package_name", thread.packageName)
        put("title", thread.title)
        put("sender", thread.sender)
        thread.shortcutId?.let { put("shortcut_id", it) }
        thread.phoneE164?.let { put("phone_e164", it) }
        put("unread_count", thread.unreadCount)
        put("last_ts", thread.lastTimestampMs)
        put("source", thread.source.name)
        put("messages", JSONArray().apply {
            thread.messages.forEach { msg ->
                put(JSONObject().put("id", msg.id).put("sender", msg.sender).put("text", msg.text).put("ts", msg.timestampMs))
            }
        })
    }

    private fun decodeThread(obj: JSONObject): ConversationThread? {
        val pkg = obj.optString("package_name").trim()
        val app = MessengerApp.fromPackage(pkg) ?: return null
        val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
        val messages = buildList {
            for (i in 0 until msgsArr.length()) {
                val m = msgsArr.optJSONObject(i) ?: continue
                add(
                    ChatMessage(
                        id = m.optString("id"),
                        sender = m.optString("sender"),
                        text = m.optString("text"),
                        timestampMs = m.optLong("ts", 0L),
                    ),
                )
            }
        }
        val source = runCatching { MessagingSource.valueOf(obj.optString("source")) }.getOrDefault(MessagingSource.OS_NOTIFICATION)
        return ConversationThread(
            threadId = obj.getString("thread_id"),
            app = app,
            packageName = pkg,
            title = obj.optString("title"),
            sender = obj.optString("sender"),
            shortcutId = obj.optString("shortcut_id").ifBlank { null },
            phoneE164 = obj.optString("phone_e164").ifBlank { null },
            messages = messages,
            unreadCount = obj.optInt("unread_count", 0),
            lastTimestampMs = obj.optLong("last_ts", 0L),
            source = source,
        )
    }

    internal class AesGcmInMemoryStorage(
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(),
    ) : StorageBackend {
        private val rng = SecureRandom()
        private var ciphertextBlob: String? = null

        override fun read(): String? {
            val raw = ciphertextBlob ?: return null
            val parts = raw.split(':', limit = 2)
            if (parts.size != 2) return null
            return runCatching {
                val iv = Base64.getDecoder().decode(parts[0])
                val ct = Base64.getDecoder().decode(parts[1])
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), Charsets.UTF_8)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "AES-GCM fallback decrypt failed", err)
            }.getOrNull()
        }

        override fun write(payload: String) {
            val iv = ByteArray(12).also(rng::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
            ciphertextBlob = "${Base64.getEncoder().encodeToString(iv)}:${Base64.getEncoder().encodeToString(ct)}"
        }

        override fun clear() {
            ciphertextBlob = null
        }
    }

    private class PrefsStorage(
        private val prefs: SharedPreferences,
    ) : StorageBackend {
        override fun read(): String? = prefs.getString(KEY_PAYLOAD, null)
        override fun write(payload: String) { prefs.edit().putString(KEY_PAYLOAD, payload).apply() }
        override fun clear() { prefs.edit().remove(KEY_PAYLOAD).apply() }
    }

    companion object {
        private const val TAG = "EncryptedMsgRingBuf"
        const val DEFAULT_PREFS_NAME = "faserf_messaging_ring_secure"
        private const val KEY_PAYLOAD = "ring_buffer_v1"
        const val MAX_MESSAGES = 50

        /**
         * Retains at most [maxMessages] newest messages across all threads, dropping oldest entries first.
         */
        internal fun enforceMessageCap(
            threads: List<ConversationThread>,
            maxMessages: Int = MAX_MESSAGES,
        ): List<ConversationThread> {
            val cap = maxMessages.coerceAtLeast(1)
            val totalMsgs = threads.sumOf { it.messages.size }
            if (totalMsgs <= cap && threads.size <= cap) {
                return threads.sortedByDescending { it.lastTimestampMs }
            }
            val keepKeys = threads.flatMap { t ->
                t.messages.map { m -> Triple(t.threadId, m.timestampMs, "${t.threadId}::${m.id}::${m.timestampMs}::${m.text}") }
            }.sortedByDescending { it.second }
                .take(cap)
                .map { it.third }
                .toSet()
            return threads.mapNotNull { t ->
                val filtered = t.messages.filter { m -> "${t.threadId}::${m.id}::${m.timestampMs}::${m.text}" in keepKeys }
                if (filtered.isEmpty() && t.messages.isNotEmpty()) null
                else t.copy(messages = filtered)
            }.sortedByDescending { it.lastTimestampMs }.take(cap)
        }

        private fun createAndroidStorage(context: Context, prefsName: String): StorageBackend = try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val enc = EncryptedSharedPreferences.create(
                context,
                prefsName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            PrefsStorage(enc)
        } catch (err: RuntimeException) {
            FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; using AES-256-GCM memory fallback", err)
            AesGcmInMemoryStorage()
        }
    }
}
