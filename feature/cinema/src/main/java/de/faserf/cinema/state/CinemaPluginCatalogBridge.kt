// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import de.faserf.common.FaserfLogger
import de.faserf.common.minios.MiniOsProviderBridge
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.PluginLiveChannel
import de.faserf.plugin.PluginMediaItem
import de.faserf.plugin.PluginMediaLibrary
import de.faserf.plugin.PluginMediaStream
import kotlinx.coroutines.CancellationException

/**
 * Lightweight bridge exposing active Mini-OS [MediaCatalogProvider] plugins to `:feature:cinema`
 * so third-party media catalog providers plug in natively alongside Jellyfin/Emby.
 */
object CinemaPluginCatalogBridge {
    private const val TAG = "CinemaPluginCatalog"

    fun activeProviders(): List<Pair<String, MediaCatalogProvider>> =
        MiniOsProviderBridge.mediaCatalogs()

    suspend fun libraries(): List<Pair<String, PluginMediaLibrary>> =
        fanOut("libraries") { provider -> provider.libraries() }

    suspend fun watchNext(): List<Pair<String, PluginMediaItem>> =
        fanOut("watchNext") { provider -> provider.watchNext() }

    suspend fun search(query: String): List<Pair<String, PluginMediaItem>> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return fanOut("search") { provider -> provider.search(term) }
    }

    suspend fun liveTvChannels(): List<Pair<String, PluginLiveChannel>> =
        fanOut("liveTvChannels") { provider -> provider.liveTvChannels() }

    suspend fun resolveStream(pluginSlug: String, itemId: String): PluginMediaStream? {
        val provider = activeProviders().firstOrNull { it.first == pluginSlug }?.second ?: return null
        return try {
            provider.resolveStream(itemId)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: RuntimeException) {
            FaserfLogger.w(TAG, "Stream resolve failed for '$pluginSlug/$itemId'", ex)
            null
        }
    }

    private suspend fun <T> fanOut(
        op: String,
        call: suspend (MediaCatalogProvider) -> List<T>,
    ): List<Pair<String, T>> = buildList {
        for ((slug, provider) in activeProviders()) {
            try {
                call(provider).forEach { item -> add(slug to item) }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: RuntimeException) {
                FaserfLogger.w(TAG, "Plugin '$slug' $op failed", ex)
            }
        }
    }
}
