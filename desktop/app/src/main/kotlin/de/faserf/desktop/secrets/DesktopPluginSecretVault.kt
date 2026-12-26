package de.faserf.desktop.secrets

import de.faserf.desktop.DesktopCache
import de.faserf.plugin.PluginSecretVault
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * [PluginSecretVault] backed by the desktop [SecretStore] (Windows DPAPI on Windows,
 * in-memory fallback on non-Windows dev hosts).
 *
 * Persists the key-prefix index inside [SecretStore] so [listSecretKeys] survives restarts.
 */
class DesktopPluginSecretVault(
    private val secretStore: SecretStore,
) : PluginSecretVault {
    private val indexLock = Any()
    private val keysBySlug = ConcurrentHashMap<String, MutableSet<String>>()

    init {
        loadIndex()
    }

    override fun getSecret(slug: String, key: String): String? =
        runBlocking { secretStore.get(storageKey(slug, key))?.toString(Charsets.UTF_8) }

    override fun putSecret(slug: String, key: String, value: String) {
        runBlocking { secretStore.put(storageKey(slug, key), value.toByteArray(Charsets.UTF_8)) }
        synchronized(indexLock) {
            keysBySlug.getOrPut(slug) { ConcurrentHashMap.newKeySet() }.add(key)
            persistIndexLocked()
        }
    }

    override fun removeSecret(slug: String, key: String) {
        runBlocking { secretStore.delete(storageKey(slug, key)) }
        synchronized(indexLock) {
            keysBySlug[slug]?.let { set ->
                set.remove(key)
                if (set.isEmpty()) keysBySlug.remove(slug)
            }
            persistIndexLocked()
        }
    }

    override fun listSecretKeys(slug: String): Set<String> = keysBySlug[slug]?.toSet().orEmpty()

    private fun loadIndex() {
        val raw = runCatching {
            runBlocking { secretStore.get(INDEX_STORAGE_KEY)?.toString(Charsets.UTF_8) }
        }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        runCatching {
            val obj = JSONObject(raw)
            synchronized(indexLock) {
                obj.keys().forEach { slug ->
                    val arr = obj.optJSONArray(slug) ?: return@forEach
                    val set = ConcurrentHashMap.newKeySet<String>()
                    for (i in 0 until arr.length()) {
                        val k = arr.optString(i).trim()
                        if (k.isNotEmpty()) set.add(k)
                    }
                    if (set.isNotEmpty()) keysBySlug[slug] = set
                }
            }
        }
    }

    private fun persistIndexLocked() {
        val obj = JSONObject()
        keysBySlug.forEach { (slug, keys) ->
            if (keys.isNotEmpty()) obj.put(slug, JSONArray(keys.sorted()))
        }
        runBlocking {
            secretStore.put(INDEX_STORAGE_KEY, obj.toString().toByteArray(Charsets.UTF_8))
        }
    }

    private fun storageKey(slug: String, key: String): String = "plugin:$slug:$key"

    companion object {
        private const val INDEX_STORAGE_KEY = "plugin:__index__"

        fun createDefault(dataDir: Path): DesktopPluginSecretVault =
            DesktopPluginSecretVault(desktopSecretStore(dataDir))
    }
}

fun launcherSecretStore(directory: Path = DesktopCache.dataDirectory()): SecretStore =
    desktopSecretStore(directory)
