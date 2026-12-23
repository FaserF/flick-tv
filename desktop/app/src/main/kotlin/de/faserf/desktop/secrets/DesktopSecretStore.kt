package de.faserf.desktop.secrets

import com.sun.jna.platform.win32.Crypt32Util
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Encrypted key-value credential store abstraction. Never logs raw secret values. */
interface SecretStore {
    suspend fun get(key: String): ByteArray?
    suspend fun put(key: String, value: ByteArray)
    suspend fun delete(key: String)
    suspend fun deleteAll(prefix: String)
    val unprotectedFile: String? get() = null
}

/**
 * Windows DPAPI-backed credential store using JNA `Crypt32Util.cryptProtectData` / `cryptUnprotectData`.
 *
 * Each secret is encrypted under the current Windows user's DPAPI master key and stored as a binary blob
 * under `<dataDir>/secrets/<sha256(key)>.dpapi` with a parallel key-index file for `deleteAll(prefix)`.
 */
class WindowsDpapiSecretStore(
    private val directory: Path,
    private val protect: (ByteArray) -> ByteArray = { Crypt32Util.cryptProtectData(it) },
    private val unprotect: (ByteArray) -> ByteArray = { Crypt32Util.cryptUnprotectData(it) },
) : SecretStore {
    private val secretsDir: Path = directory.resolve("secrets")
    private val indexFile: Path = secretsDir.resolve("index.txt")

    override suspend fun get(key: String): ByteArray? = withContext(Dispatchers.IO) {
        val blob = fileFor(key)
        if (!Files.isRegularFile(blob)) return@withContext null
        try {
            unprotect(Files.readAllBytes(blob))
        } catch (e: RuntimeException) {
            DesktopLog.w(TAG, e) { "Could not decrypt DPAPI secret entry" }
            null
        } catch (e: IOException) {
            DesktopLog.w(TAG, e) { "Could not read DPAPI secret entry" }
            null
        }
    }

    override suspend fun put(key: String, value: ByteArray) = withContext(Dispatchers.IO) {
        DesktopCache.createPrivateDirectories(secretsDir)
        Files.write(fileFor(key), protect(value))
        updateIndex { it + key }
    }

    override suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        Files.deleteIfExists(fileFor(key))
        updateIndex { it - key }
    }

    override suspend fun deleteAll(prefix: String) = withContext(Dispatchers.IO) {
        val keys = readIndex()
        val matching = keys.filter { it.startsWith(prefix) }
        for (key in matching) {
            Files.deleteIfExists(fileFor(key))
        }
        if (matching.isNotEmpty()) {
            writeIndex(keys - matching.toSet())
        }
    }

    private fun fileFor(key: String): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return secretsDir.resolve("$name.dpapi")
    }

    private fun readIndex(): Set<String> =
        if (Files.isRegularFile(indexFile)) {
            Files.readAllLines(indexFile, Charsets.UTF_8).filter { it.isNotBlank() }.toSet()
        } else {
            emptySet()
        }

    private fun writeIndex(keys: Set<String>) {
        DesktopCache.createPrivateDirectories(secretsDir)
        Files.write(indexFile, keys.sorted().joinToString("\n").toByteArray(Charsets.UTF_8))
    }

    private fun updateIndex(transform: (Set<String>) -> Set<String>) {
        writeIndex(transform(readIndex()))
    }

    private companion object {
        const val TAG = "SecretStore"
    }
}

/** In-memory secret store for tests and non-Windows headless sessions. */
class InMemorySecretStore : SecretStore {
    private val map = ConcurrentHashMap<String, ByteArray>()

    override suspend fun get(key: String): ByteArray? = map[key]?.copyOf()

    override suspend fun put(key: String, value: ByteArray) {
        map[key] = value.copyOf()
    }

    override suspend fun delete(key: String) {
        map.remove(key)
    }

    override suspend fun deleteAll(prefix: String) {
        map.keys.removeIf { it.startsWith(prefix) }
    }
}

/** Selects the default platform [SecretStore] (DPAPI on Windows, in-memory fallback elsewhere). */
fun desktopSecretStore(directory: Path = DesktopCache.dataDirectory()): SecretStore =
    if (System.getProperty("os.name").startsWith("Windows")) {
        WindowsDpapiSecretStore(directory)
    } else {
        InMemorySecretStore()
    }
