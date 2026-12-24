// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Process-singleton Media3 `SimpleCache` (`256 MB` LRU) wrapping `OkHttpDataSource.Factory`
 * for instant track replays, zero-stutter gapless transitions, and offline disk caching.
 */
@UnstableApi
object MusicOfflineCacheProvider {
    private const val MAX_CACHE_BYTES = 256L * 1024L * 1024L
    private const val CACHE_DIR_NAME = "faserf_music_media_cache"

    @Volatile
    private var cache: SimpleCache? = null

    fun getOrCreateCache(context: Context): SimpleCache =
        cache ?: synchronized(this) {
            cache ?: run {
                val appCtx = context.applicationContext
                val dir = File(appCtx.cacheDir, CACHE_DIR_NAME)
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                val db = StandaloneDatabaseProvider(appCtx)
                SimpleCache(dir, evictor, db).also { cache = it }
            }
        }

    fun wrapDataSourceFactory(
        context: Context,
        upstream: DataSource.Factory,
    ): DataSource.Factory {
        val simpleCache = getOrCreateCache(context)
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun release() {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
        }
    }
}
