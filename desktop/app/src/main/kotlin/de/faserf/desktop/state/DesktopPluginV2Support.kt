// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import java.nio.file.Files
import java.nio.file.Path

/** Mini-OS Store category filters aligned across Android, Web PWA, and Compose Desktop. */
enum class DesktopPluginFilter(val id: String, val labelKey: String) {
    ALL("all", "desk_plugin_filter_all"),
    VIRTUAL_APPS("virtual_apps", "desk_plugin_filter_virtual_apps"),
    INTERFACES("interfaces", "desk_plugin_filter_interfaces"),
    SYSTEM("system", "desk_plugin_filter_system"),
    MEDIA_AUDIO("media_audio", "desk_plugin_filter_media_audio"),
    COMMUNITY_AI("community_ai", "desk_plugin_filter_community_ai"),
}

internal object DesktopPluginV2Support {
    val OFFICIAL_SLUGS = listOf(
        "media-hub",
        "jellyfin",
        "seerr",
        "homeassistant",
        "antigravity",
        "streaming-hub",
        "messaging-hub",
        "app-store",
        "google-home",
        "pwa-apps",
        "omnidesk-peripherals",
        "switchcraft",
        "morphe",
        "nexscore",
    )

    val HA_NOTIFICATION_SOURCE_SLUGS = listOf(
        "ha-mydealz-deals",
        "ha-foodsharing-alerts",
        "ha-mail-hub-notify",
        "ha-kadermanager-events",
    )

    fun platformModeForDesktop(manifest: PluginManifest): PluginPlatformMode =
        manifest.platformModeFor(PluginPlatform.WINDOWS)

    fun platformModeLabelKey(mode: PluginPlatformMode): String = when (mode) {
        PluginPlatformMode.NATIVE -> "desk_plugin_mode_native"
        PluginPlatformMode.REMOTE_RELAY -> "desk_plugin_mode_remote_relay"
        PluginPlatformMode.UNSUPPORTED -> "desk_plugin_mode_unsupported"
    }

    fun availabilityBadgeKey(availability: PluginAvailability): String? =
        if (availability == PluginAvailability.OPT_IN) "desk_plugin_availability_opt_in" else null

    fun isEnabledForPreset(manifest: PluginManifest, presetId: String): Boolean =
        if (manifest.slug in HA_NOTIFICATION_SOURCE_SLUGS) {
            presetId.equals("faserf_default", ignoreCase = true)
        } else {
            manifest.isEnabledForPreset(presetId)
        }

    fun normalizeManifestForV2(manifest: PluginManifest): PluginManifest {
        val coreProtected = manifest.slug == "app-store" || manifest.coreProtected
        val removable = if (coreProtected) false else manifest.removable
        return manifest.copy(
            coreProtected = coreProtected,
            removable = removable,
        )
    }

    fun matchesFilter(manifest: PluginManifest, filter: DesktopPluginFilter): Boolean = when (filter) {
        DesktopPluginFilter.ALL -> true
        DesktopPluginFilter.VIRTUAL_APPS ->
            manifest.kind == PluginKind.VIRTUAL_APP ||
                !manifest.virtualAppId.isNullOrBlank() ||
                "virtual_app" in manifest.facets
        DesktopPluginFilter.INTERFACES ->
            manifest.kind == PluginKind.INTERFACE ||
                manifest.kind == PluginKind.NOTIFICATION_SOURCE ||
                "connector_interface" in manifest.facets ||
                "notification_source" in manifest.facets
        DesktopPluginFilter.SYSTEM ->
            manifest.kind == PluginKind.SYSTEM_FEATURE ||
                manifest.category.lowercase() in setOf("system", "wellbeing", "peripherals", "apps")
        DesktopPluginFilter.MEDIA_AUDIO ->
            manifest.category.equals("media", ignoreCase = true) ||
                manifest.kind == PluginKind.MEDIA_PROVIDER ||
                manifest.kind == PluginKind.AUDIO_PROVIDER ||
                "media_provider" in manifest.facets ||
                "audio_provider" in manifest.facets
        DesktopPluginFilter.COMMUNITY_AI ->
            !manifest.builtin ||
                manifest.kind == PluginKind.AUTONOMOUS_ASSISTANT ||
                manifest.category.equals("ai", ignoreCase = true)
    }

    fun platformBadgeLabel(platform: PluginPlatform): String = when (platform) {
        PluginPlatform.ANDROID_TV -> "TV"
        PluginPlatform.ANDROID_PHONE -> "Phone"
        PluginPlatform.WINDOWS -> "Win"
        PluginPlatform.WEB -> "Web"
    }

    fun serializeManifestYaml(m: PluginManifest): String = buildString {
        appendLine("name: \"${m.name.replace("\"", "\\\"")}\"")
        appendLine("version: \"${m.version}\"")
        appendLine("slug: \"${m.slug}\"")
        appendLine("description: \"${m.description.replace("\"", "\\\"")}\"")
        appendLine("author: \"${m.author.replace("\"", "\\\"")}\"")
        if (m.allowedDomains.isNotEmpty()) {
            appendLine("allowed_domains:")
            m.allowedDomains.forEach { appendLine("  - \"$it\"") }
        }
        if (m.options.isNotEmpty()) {
            appendLine("options:")
            m.options.forEach { (k, v) -> appendLine("  $k: ${if (v is String) "\"$v\"" else v}") }
        }
    }

    fun defaultNexScoreManifest(): PluginManifest = normalizeManifestForV2(
        PluginManifest(
            slug = "nexscore",
            name = "NexScore",
            version = "11.1.0",
            description = "Scoreboards (incl. Volleyball), Sudoku campaign, party decks, and digital AI card games.",
            schemaVersion = "2.0",
            builtin = true,
            removable = true,
            defaultEnabled = false,
            availability = PluginAvailability.OPT_IN,
            kind = PluginKind.VIRTUAL_APP,
            category = "games",
            virtualAppId = "nexscore",
            platforms = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS, PluginPlatform.WEB),
            platformCapabilities = mapOf(
                PluginPlatform.ANDROID_TV to PluginPlatformMode.NATIVE,
                PluginPlatform.ANDROID_PHONE to PluginPlatformMode.NATIVE,
                PluginPlatform.WINDOWS to PluginPlatformMode.NATIVE,
                PluginPlatform.WEB to PluginPlatformMode.NATIVE,
            ),
            presetDefaults = mapOf("minimal_standalone" to false, "faserf_default" to true),
        ),
    )

    fun resolvePluginsRoot(override: Path?): Path? {
        val candidates = buildList {
            override?.let(::add)
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let {
                add(Path.of(it, "plugins"))
            }
            System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { app ->
                Path.of(app).parent?.let { p ->
                    add(p.resolve("app").resolve("resources").resolve("plugins"))
                    add(p.resolve("resources").resolve("plugins"))
                }
            }
            add(Path.of("plugins"))
            add(Path.of("..", "plugins"))
            add(Path.of("..", "..", "plugins"))
        }
        return candidates.firstOrNull { Files.isDirectory(it) && Files.isRegularFile(it.resolve("repository.json")) }
    }
}
