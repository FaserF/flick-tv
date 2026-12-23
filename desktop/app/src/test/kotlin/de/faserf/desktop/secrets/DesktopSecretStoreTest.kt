package de.faserf.desktop.secrets

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSecretStoreTest {
    @Test
    fun dpapiStoreEncryptsReadsAndDeletesByPrefix() = runBlocking {
        val dir = Files.createTempDirectory("shl-secrets")
        try {
            val store = WindowsDpapiSecretStore(
                directory = dir,
                protect = { bytes -> bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
                unprotect = { bytes -> bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            )
            store.put("srv:1:token", "secret-alpha".toByteArray())
            store.put("srv:2:token", "secret-beta".toByteArray())
            store.put("other:key", "keep-me".toByteArray())

            // On-disk blob must not contain plaintext token bytes.
            val blobs = Files.list(dir.resolve("secrets")).use { s -> s.filter { it.toString().endsWith(".dpapi") }.toList() }
            assertTrue(blobs.size == 3)
            for (blob in blobs) {
                val raw = Files.readAllBytes(blob).toString(Charsets.ISO_8859_1)
                assertTrue("secret-alpha" !in raw && "secret-beta" !in raw)
            }

            assertContentEquals("secret-alpha".toByteArray(), store.get("srv:1:token"))
            store.deleteAll("srv:")
            assertNull(store.get("srv:1:token"))
            assertNull(store.get("srv:2:token"))
            assertContentEquals("keep-me".toByteArray(), store.get("other:key"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
