// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common.minios

import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.SmartHomeInterfaceProvider

/**
 * Lightweight cross-module runtime bridge exposing [MiniOsKernel] plugin state and
 * typed provider facets to feature modules (`:feature:cinema`, `:feature:media-hub-ecosystem`,
 * `:feature:integrations`, `:app`) without coupling them to `:feature:plugin-store`.
 */
object MiniOsProviderBridge {
    private val alwaysActiveSlugs = setOf("app-store", "settings")

    @Volatile
    private var activeChecker: (String) -> Boolean = { true }

    @Volatile
    private var mediaCatalogsProvider: () -> List<Pair<String, MediaCatalogProvider>> = { emptyList() }

    @Volatile
    private var audioSourcesProvider: () -> List<Pair<String, AudioSourceProvider>> = { emptyList() }

    @Volatile
    private var smartHomeProvider: () -> List<Pair<String, SmartHomeInterfaceProvider>> = { emptyList() }

    @Volatile
    private var connectorsProvider: () -> List<Pair<String, ConnectorInterfaceProvider>> = { emptyList() }

    @Volatile
    private var automationsProvider: () -> List<Pair<String, AutomationProvider>> = { emptyList() }

    fun bind(
        isPluginActive: (String) -> Boolean,
        mediaCatalogs: () -> List<Pair<String, MediaCatalogProvider>>,
        audioSources: () -> List<Pair<String, AudioSourceProvider>>,
        smartHomeInterfaces: () -> List<Pair<String, SmartHomeInterfaceProvider>>,
        connectorInterfaces: () -> List<Pair<String, ConnectorInterfaceProvider>>,
        automationProviders: () -> List<Pair<String, AutomationProvider>>,
    ) {
        activeChecker = isPluginActive
        mediaCatalogsProvider = mediaCatalogs
        audioSourcesProvider = audioSources
        smartHomeProvider = smartHomeInterfaces
        connectorsProvider = connectorInterfaces
        automationsProvider = automationProviders
    }

    /** Returns `true` if [slug] is currently installed, enabled, and supported on this platform. */
    fun isPluginActive(slug: String): Boolean {
        val clean = slug.trim().lowercase()
        if (clean.isEmpty() || clean in alwaysActiveSlugs) return true
        return activeChecker(clean)
    }

    fun mediaCatalogs(): List<Pair<String, MediaCatalogProvider>> = mediaCatalogsProvider()
    fun audioSources(): List<Pair<String, AudioSourceProvider>> = audioSourcesProvider()
    fun smartHomeInterfaces(): List<Pair<String, SmartHomeInterfaceProvider>> = smartHomeProvider()
    fun connectorInterfaces(): List<Pair<String, ConnectorInterfaceProvider>> = connectorsProvider()
    fun automationProviders(): List<Pair<String, AutomationProvider>> = automationsProvider()

    fun resetForTests() {
        activeChecker = { true }
        mediaCatalogsProvider = { emptyList() }
        audioSourcesProvider = { emptyList() }
        smartHomeProvider = { emptyList() }
        connectorsProvider = { emptyList() }
        automationsProvider = { emptyList() }
    }
}
