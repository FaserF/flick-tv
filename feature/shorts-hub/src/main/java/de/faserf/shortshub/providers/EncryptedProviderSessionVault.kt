// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.shorts.ShortProvider

/**
 * Hardware-backed encrypted session cookie vault for optional Instagram Reels and TikTok logins.
 * YouTube continues to reuse the existing `VideoAuthVault` with an opt-in anonymous override.
 */
class EncryptedProviderSessionVault(
    context: Context?,
    prefsOverride: SharedPreferences? = null,
) {
    private val prefs: SharedPreferences = prefsOverride ?: requireNotNull(context).let { ctx ->
        runCatching {
            val masterKey = MasterKey.Builder(ctx.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                ctx.applicationContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Falling back to private prefs for session vault: ${err.message}", err)
        }.getOrElse {
            ctx.applicationContext.getSharedPreferences(PREFS_FALLBACK, Context.MODE_PRIVATE)
        }
    }

    fun saveCookies(provider: ShortProvider, cookieHeader: String) {
        if (provider == ShortProvider.YOUTUBE) return
        prefs.edit().putString(keyFor(provider), cookieHeader.trim()).apply()
    }

    fun getCookieHeader(provider: ShortProvider): String =
        if (provider == ShortProvider.YOUTUBE) "" else prefs.getString(keyFor(provider), "").orEmpty().trim()

    fun isAuthenticated(provider: ShortProvider): Boolean =
        getCookieHeader(provider).isNotBlank()

    fun clearProvider(provider: ShortProvider) {
        prefs.edit().remove(keyFor(provider)).apply()
    }

    private fun keyFor(provider: ShortProvider): String = "cookies_${provider.id}"

    companion object {
        private const val TAG = "ShortsSessionVault"
        private const val PREFS_NAME = "faserf_shorts_session_vault_enc"
        private const val PREFS_FALLBACK = "faserf_shorts_session_vault"
    }
}
