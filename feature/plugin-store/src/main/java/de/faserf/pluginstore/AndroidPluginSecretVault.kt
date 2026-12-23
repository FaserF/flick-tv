package de.faserf.pluginstore

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.plugin.PluginSecretVault

/**
 * Android [PluginSecretVault] backed by `EncryptedSharedPreferences` (`AES256_SIV` / `AES256_GCM`).
 * Falls back cleanly to a private SharedPreferences instance or in-memory map on environments
 * without Android Keystore support.
 */
class AndroidPluginSecretVault(
    private val prefs: SharedPreferences,
) : PluginSecretVault {
    constructor(
        context: Context,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(createEncryptedPrefs(context.applicationContext, prefsName))

    override fun getSecret(slug: String, key: String): String? =
        prefs.getString(storageKey(slug, key), null)?.takeIf { it.isNotEmpty() }

    override fun putSecret(slug: String, key: String, value: String) {
        if (value.isEmpty()) {
            removeSecret(slug, key)
            return
        }
        prefs.edit().putString(storageKey(slug, key), value).apply()
    }

    override fun removeSecret(slug: String, key: String) {
        prefs.edit().remove(storageKey(slug, key)).apply()
    }

    override fun listSecretKeys(slug: String): Set<String> {
        val prefix = "${slug.trim()}::"
        return prefs.all.keys
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .toSet()
    }

    private fun storageKey(slug: String, key: String): String = "${slug.trim()}::${key.trim()}"

    companion object {
        private const val TAG = "PluginSecretVault"
        const val DEFAULT_PREFS_NAME = "faserf_plugin_secrets_secure"

        private fun createEncryptedPrefs(context: Context, prefsName: String): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    prefsName,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; falling back to private prefs", e)
                context.getSharedPreferences("${prefsName}_fallback", Context.MODE_PRIVATE)
            }
        }
    }
}
