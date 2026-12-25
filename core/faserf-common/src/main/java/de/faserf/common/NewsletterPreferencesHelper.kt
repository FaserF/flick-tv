// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.recommendation.NewsletterUserPreferencesDto
import de.faserf.recommendation.StreamHubNewsletterPreferencesClient
import okhttp3.OkHttpClient

/**
 * Convenience wrapper over [StreamHubNewsletterPreferencesClient] for reading and
 * updating per-user StreamHub newsletter preferences (`GET/PUT /StreamHub/Newsletter/Me`).
 */
object NewsletterPreferencesHelper {
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
    private val client: StreamHubNewsletterPreferencesClient = StreamHubNewsletterPreferencesClient(http)

    suspend fun getPreferences(cfg: FaserfRuntimeConfig): Result<NewsletterUserPreferencesDto> {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val token = cfg.jellyfinApiKey.trim()
        if (base.isBlank() || token.isBlank()) {
            return Result.failure(IllegalStateException("Jellyfin URL and API token are required"))
        }
        return client.getMyPreferences(base, token)
    }

    suspend fun updatePreferences(
        cfg: FaserfRuntimeConfig,
        prefs: NewsletterUserPreferencesDto,
    ): Result<NewsletterUserPreferencesDto> {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val token = cfg.jellyfinApiKey.trim()
        if (base.isBlank() || token.isBlank()) {
            return Result.failure(IllegalStateException("Jellyfin URL and API token are required"))
        }
        return client.updateMyPreferences(base, token, prefs)
    }

    suspend fun setIncludeWatchedOrInProgress(
        cfg: FaserfRuntimeConfig,
        includeWatchedOrInProgress: Boolean,
    ): Result<NewsletterUserPreferencesDto> {
        val current = getPreferences(cfg).getOrElse { NewsletterUserPreferencesDto() }
        return updatePreferences(cfg, current.copy(includeWatchedOrInProgress = includeWatchedOrInProgress))
    }

    fun defaultPreferences(includeWatchedOrInProgress: Boolean = false): NewsletterUserPreferencesDto =
        NewsletterUserPreferencesDto(includeWatchedOrInProgress = includeWatchedOrInProgress)
}
