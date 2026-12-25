package de.faserf.desktop.secrets

import de.faserf.desktop.DesktopCache
import de.faserf.plugin.PluginSecretVault
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * [PluginSecretVault] backed by the desktop [SecretStore] (Windows DPAPI on Windows,
 * in-memory fallback on non-Windows dev hosts).
 *
 * Maintains a key-prefix index in memory so [listSecretKeys] is synchronous and fast.
 */
class DesktopPluginSecretVault(
    private val secretStore: SecretStore,
) : PluginSecretVault {
    private val keysBySlug = ConcurrentHashMap<String, MutableSet<String>>()

    override fun getSecret(slug: String, key: String): String? =
        runBlocking { secretStore.get(storageKey(slug, key))?.toString(Charsets.UTF_8) }

    override fun putSecret(slug: String, key: String, value: String) {
        runBlocking { secretStore.put(storageKey(slug, key), value.toByteArray(Charsets.UTF_8)) }
        keysBySlug.getOrPut(slug) { ConcurrentHashMap.newKeySet() }.add(key)
    }

    override fun removeSecret(slug: String, key: String) {
        runBlocking { secretStore.delete(storageKey(slug, key)) }
        keysBySlug[slug]?.remove(key)
    }

    override fun listSecretKeys(slug: String): Set<String> = keysBySlug[slug]?.toSet().orEmpty()

    private fun storageKey(slug: String, key: String): String = "plugin:$slug:$key"

    companion object {
        fun createDefault(dataDir: Path): DesktopPluginSecretVault =
            DesktopPluginSecretVault(desktopSecretStore(dataDir))
    }
}

fun launcherSecretStore(directory: Path = DesktopCache.dataDirectory()): SecretStore =
    desktopSecretStore(directory)
