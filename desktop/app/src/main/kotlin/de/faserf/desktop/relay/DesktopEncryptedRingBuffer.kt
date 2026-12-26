// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.relay

import com.sun.jna.platform.win32.Crypt32Util
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Envelope entry stored in [DesktopEncryptedRingBuffer].
 */
data class RelayBufferEntry(
    val id: String,
    val topic: String,
    val payloadJson: String,
    val timestampMs: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("topic", topic)
        .put("payload", payloadJson)
        .put("ts", timestampMs)

    companion object {
        fun fromJson(obj: JSONObject): RelayBufferEntry? {
            val id = obj.optString("id").trim()
            val topic = obj.optString("topic").trim()
            if (id.isEmpty() || topic.isEmpty()) return null
            return RelayBufferEntry(
                id = id,
                topic = topic,
                payloadJson = obj.optString("payload", "{}"),
                timestampMs = obj.optLong("ts", 0L),
            )
        }
    }
}

/**
 * Encrypted FIFO ring buffer retaining at most [capacity] (default 50) relay messages on disk.
 *
 * Uses a random 256-bit AES-GCM key wrapped by Windows DPAPI (`Crypt32Util`) on Windows,
 * and falls back cleanly to a local JVM AES-256-GCM key file (or injected key) on Linux/tests.
 */
class DesktopEncryptedRingBuffer(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val capacity: Int = DEFAULT_CAPACITY,
    private val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows"),
    private val keyOverride: ByteArray? = null,
    private val dpapiProtect: (ByteArray) -> ByteArray = { Crypt32Util.cryptProtectData(it) },
    private val dpapiUnprotect: (ByteArray) -> ByteArray = { Crypt32Util.cryptUnprotectData(it) },
) {
    private val lock = Any()
    private val bufferFile: Path = dataDir.resolve("relay-ring-buffer.enc")
    private val keyFile: Path = dataDir.resolve(if (isWindows) "relay-ring.key.dpapi" else "relay-ring.key")
    private val entries = ArrayDeque<RelayBufferEntry>(capacity.coerceAtLeast(1))
    private val random = SecureRandom()

    init {
        require(capacity >= 1) { "Ring buffer capacity must be >= 1" }
        load()
    }

    /** Appends [entry], replacing an existing entry with the same id and evicting oldest beyond [capacity]. */
    fun append(entry: RelayBufferEntry) {
        synchronized(lock) {
            entries.removeAll { it.id == entry.id }
            entries.addLast(entry)
            while (entries.size > capacity) {
                entries.removeFirst()
            }
            persistLocked()
        }
    }

    /** Returns entries ordered newest-first. */
    fun list(): List<RelayBufferEntry> = synchronized(lock) {
        entries.toList().asReversed()
    }

    /** Returns the current number of buffered entries. */
    fun size(): Int = synchronized(lock) { entries.size }

    /** Clears memory and deletes the encrypted ring buffer file. */
    fun clear() {
        synchronized(lock) {
            entries.clear()
            try {
                Files.deleteIfExists(bufferFile)
            } catch (ex: IOException) {
                DesktopLog.w(TAG, ex) { "Could not delete relay ring buffer file" }
            }
        }
    }

    /** Encrypts raw UTF-8 text into `iv(12) || ciphertext+tag` using AES-256-GCM. */
    fun encrypt(plaintext: ByteArray): ByteArray {
        val key = resolveKey()
        val iv = ByteArray(GCM_IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    /** Decrypts an `iv(12) || ciphertext+tag` blob produced by [encrypt]. */
    fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > GCM_IV_BYTES) { "Encrypted ring buffer blob is truncated" }
        val key = resolveKey()
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun load() {
        synchronized(lock) {
            if (!Files.isRegularFile(bufferFile)) return
            try {
                val blob = Files.readAllBytes(bufferFile)
                val raw = decrypt(blob).toString(Charsets.UTF_8)
                val arr = JSONArray(raw)
                entries.clear()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i)?.let(RelayBufferEntry::fromJson) ?: continue
                    entries.addLast(item)
                }
                while (entries.size > capacity) {
                    entries.removeFirst()
                }
            } catch (ex: Exception) {
                DesktopLog.w(TAG, ex) { "Failed to decrypt relay ring buffer; starting empty" }
                entries.clear()
            }
        }
    }

    private fun persistLocked() {
        try {
            DesktopCache.createPrivateDirectories(dataDir, if (isWindows) "Windows" else "Linux")
            val arr = JSONArray()
            entries.forEach { arr.put(it.toJson()) }
            val blob = encrypt(arr.toString().toByteArray(Charsets.UTF_8))
            writePrivateAtomic(bufferFile, blob)
        } catch (ex: Exception) {
            DesktopLog.w(TAG, ex) { "Failed to persist encrypted relay ring buffer" }
        }
    }

    private fun resolveKey(): SecretKey {
        if (keyOverride != null) {
            require(keyOverride.size == AES_KEY_BYTES) { "AES key override must be $AES_KEY_BYTES bytes" }
            return SecretKeySpec(keyOverride, "AES")
        }
        if (Files.isRegularFile(keyFile)) {
            val stored = Files.readAllBytes(keyFile)
            val rawKey = if (isWindows) dpapiUnprotect(stored) else Base64.getDecoder().decode(stored)
            if (rawKey.size == AES_KEY_BYTES) return SecretKeySpec(rawKey, "AES")
            DesktopLog.w(TAG) { "Stored ring buffer key had invalid size; regenerating" }
        }
        val keyGen = KeyGenerator.getInstance("AES").apply { init(AES_KEY_BYTES * 8, random) }
        val keyBytes = keyGen.generateKey().encoded
        DesktopCache.createPrivateDirectories(dataDir, if (isWindows) "Windows" else "Linux")
        val persisted = if (isWindows) dpapiProtect(keyBytes) else Base64.getEncoder().encode(keyBytes)
        writePrivateAtomic(keyFile, persisted)
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun writePrivateAtomic(target: Path, bytes: ByteArray) {
        val tmp = Files.createTempFile(target.parent ?: dataDir, ".${target.fileName}.", ".tmp")
        try {
            if (!isWindows) {
                runCatching {
                    Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"))
                }
            }
            Files.write(tmp, bytes)
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: UnsupportedOperationException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
            if (!isWindows) {
                runCatching {
                    Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-------"))
                }
            }
        } catch (ex: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw ex
        }
    }

    companion object {
        private const val TAG = "DesktopEncryptedRingBuffer"
        const val DEFAULT_CAPACITY = 50
        private const val AES_KEY_BYTES = 32
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
