// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.util.LruCache
import app.flick.tv.platform.TvBackgroundDispatcher
import app.flick.tv.platform.TvIdlePowerController
import app.flick.tv.platform.TvLowRamInteractionGuard
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.MediaRatings
import de.faserf.common.MediaRatingsEngine
import de.faserf.common.SeerrWallpaperEngine
import kotlinx.coroutines.withContext

internal data class ContinueEnrichmentData(
    val artworkUrl: String? = null,
    val ratings: MediaRatings? = null,
    val attemptedArtwork: Boolean = false,
    val attemptedRatings: Boolean = false,
)

/**
 * In-memory LRU cache for Continue Watching artwork/ratings so rapid horizontal D-Pad
 * scrolling performs ZERO network calls per card. Network fetches run strictly after
 * focus settles (350 ms) for the focused card only.
 */
internal object ContinueEnrichmentCache {
    private val cache = object : LruCache<String, ContinueEnrichmentData>(96) {}

    fun peek(title: String): ContinueEnrichmentData? {
        if (title.isBlank()) return null
        return synchronized(cache) { cache.get(title) }
    }

    fun put(title: String, data: ContinueEnrichmentData) {
        if (title.isBlank()) return
        synchronized(cache) { cache.put(title, data) }
    }

    suspend fun resolveAfterFocusSettle(
        cfg: FaserfRuntimeConfig,
        title: String,
        needsArtwork: Boolean,
        needsRatings: Boolean,
    ): ContinueEnrichmentData = withContext(TvBackgroundDispatcher.dispatcher) {
        TvIdlePowerController.awaitActive()
        TvLowRamInteractionGuard.awaitIdleWindow(null, 1_000L)
        val existing = peek(title) ?: ContinueEnrichmentData()
        val artwork = if (needsArtwork && !existing.attemptedArtwork) {
            runCatching { SeerrWallpaperEngine.resolveArtworkUrl(cfg, title) }.getOrNull()
        } else {
            existing.artworkUrl
        }
        val hasRatingsSource = (cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()) ||
            (cfg.seerrUrl.isNotBlank() && cfg.seerrApiKey.isNotBlank()) ||
            cfg.omdbApiKey.isNotBlank() ||
            cfg.mdblistApiKey.isNotBlank()
        val ratings = if (needsRatings && hasRatingsSource && !existing.attemptedRatings) {
            runCatching { MediaRatingsEngine.resolveRatings(cfg, title) }.getOrNull()
        } else {
            existing.ratings
        }
        val updated = existing.copy(
            artworkUrl = artwork ?: existing.artworkUrl,
            ratings = ratings ?: existing.ratings,
            attemptedArtwork = existing.attemptedArtwork || needsArtwork,
            attemptedRatings = existing.attemptedRatings || (needsRatings && hasRatingsSource),
        )
        put(title, updated)
        updated
    }
}
