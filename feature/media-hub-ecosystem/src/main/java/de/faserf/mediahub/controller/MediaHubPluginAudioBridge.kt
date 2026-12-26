// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.common.FaserfLogger
import de.faserf.common.minios.MiniOsProviderBridge
import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.PluginAudioLyrics
import de.faserf.plugin.PluginAudioStream
import de.faserf.plugin.PluginAudioTrack
import de.faserf.plugin.PluginSponsorSegment
import kotlinx.coroutines.CancellationException

/**
 * Lightweight bridge exposing active Mini-OS [AudioSourceProvider] plugins to
 * `:feature:media-hub-ecosystem` so third-party audio sources plug in natively.
 */
object MediaHubPluginAudioBridge {
    private const val TAG = "MediaHubPluginAudio"

    fun activeProviders(): List<Pair<String, AudioSourceProvider>> =
        MiniOsProviderBridge.audioSources()

    suspend fun searchTracks(query: String): List<Pair<String, PluginAudioTrack>> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return buildList {
            for ((slug, provider) in activeProviders()) {
                try {
                    provider.searchTracks(term).forEach { track -> add(slug to track) }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: RuntimeException) {
                    FaserfLogger.w(TAG, "Plugin '$slug' audio search failed", ex)
                }
            }
        }
    }

    suspend fun resolveAudioStream(pluginSlug: String, trackId: String): PluginAudioStream? =
        callProvider(pluginSlug, "resolveAudioStream") { it.resolveAudioStream(trackId) }

    suspend fun lyrics(pluginSlug: String, trackId: String): PluginAudioLyrics? =
        callProvider(pluginSlug, "lyrics") { it.lyrics(trackId) }

    suspend fun sponsorSegments(pluginSlug: String, trackId: String): List<PluginSponsorSegment> =
        callProvider(pluginSlug, "sponsorSegments") { it.sponsorSegments(trackId) }.orEmpty()

    private suspend fun <T> callProvider(
        pluginSlug: String,
        op: String,
        call: suspend (AudioSourceProvider) -> T?,
    ): T? {
        val provider = activeProviders().firstOrNull { it.first == pluginSlug }?.second ?: return null
        return try {
            call(provider)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: RuntimeException) {
            FaserfLogger.w(TAG, "Plugin '$pluginSlug' $op failed", ex)
            null
        }
    }
}
