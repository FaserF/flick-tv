package de.faserf.pluginstore

import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.PermissionEscalationDiff
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPersonalizationOverride
import de.faserf.plugin.PluginTranslations
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginValidationError
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.StoredPluginConfig

/**
 * Top-level tabs inside the SmartHome Launcher Unified Store Hub (`faserf-app://store`).
 * When embedded with `appsTabContent`, the hub surfaces 4 unified tabs:
 * [APPS], [OFFICIAL] ("Launcher Plugins"), [AUDIO_EXTENSIONS], and [AI_STUDIO].
 */
enum class PluginStoreTab(
    val id: String,
    val label: String,
) {
    APPS("apps", "Apps & Updates"),
    OFFICIAL("official", "Official Plugins"),
    AUDIO_EXTENSIONS("audio_extensions", "Audio Extensions"),
    GITHUB_PLUGINS("github_plugins", "GitHub Plugins"),
    AI_STUDIO("ai_studio", "AI Plugin Studio"),
    ;

    companion object {
        val UNIFIED_TABS: List<PluginStoreTab> = listOf(APPS, OFFICIAL, AUDIO_EXTENSIONS, AI_STUDIO)
        val PLUGIN_ONLY_TABS: List<PluginStoreTab> = listOf(OFFICIAL, AUDIO_EXTENSIONS, GITHUB_PLUGINS, AI_STUDIO)

        fun fromId(raw: String?): PluginStoreTab {
            val normalized = raw?.trim()?.lowercase()?.replace('-', '_').orEmpty()
            return entries.firstOrNull {
                it.id == normalized || it.name.equals(normalized, ignoreCase = true)
            } ?: when (normalized) {
                "app", "store", "updates", "apps_updates" -> APPS
                "audio", "extensions" -> AUDIO_EXTENSIONS
                "github", "community", "repos" -> GITHUB_PLUGINS
                "ai", "studio" -> AI_STUDIO
                else -> OFFICIAL
            }
        }
    }
}

/**
 * Aggregated view model for an installed or built-in plugin card.
 */
data class PluginCardItem(
    val manifest: PluginManifest,
    val config: StoredPluginConfig,
    val health: PluginHealthReport? = null,
    val docsMarkdown: String = "",
    val translations: PluginTranslations? = null,
) {
    val slug: String get() = manifest.slug
    val isProtected: Boolean get() = manifest.isProtected
    val isEnabled: Boolean get() = config.enabled
    val displayTitle: String
        get() = config.personalization?.titleOverride?.takeIf { it.isNotBlank() } ?: manifest.name
}

/**
 * Live audio extension reported by `MediaHubApi` (`/api/v1/extensions`).
 */
data class LiveAudioExtension(
    val id: String,
    val name: String,
    val version: String = "",
    val description: String = "",
    val enabled: Boolean = true,
)

/**
 * Confirmation dialog payload shown when installing or updating a GitHub plugin
 * introduces new permissions or allowed domains.
 */
data class PendingInstallApproval(
    val repoUrl: String,
    val pkg: RemotePluginPackage,
    val diff: PermissionEscalationDiff,
)

/**
 * State for the AI Plugin Studio tab.
 */
data class AiStudioUiState(
    val endpointUrl: String = "",
    val model: String = "auto/coding",
    val prompt: String = "",
    val targetSlug: String = "",
    val isGenerating: Boolean = false,
    val generatedBundle: GeneratedPluginBundle? = null,
    val personalizationPreview: PluginPersonalizationOverride? = null,
    val previewDocument: PluginUiDocument? = null,
    val lastExportPath: String? = null,
)

/**
 * Immutable UI state for the SmartHome Launcher Store.
 */
data class PluginStoreUiState(
    val activeTab: PluginStoreTab = PluginStoreTab.OFFICIAL,
    val plugins: List<PluginCardItem> = emptyList(),
    val selectedPluginSlug: String? = null,
    val validationErrors: List<PluginValidationError> = emptyList(),
    val audioCatalog: List<AudioExtensionCatalogEntry> = emptyList(),
    val liveAudioExtensions: List<LiveAudioExtension> = emptyList(),
    val customExtensionRepoUrls: List<String> = emptyList(),
    val githubRepoUrls: List<String> = emptyList(),
    val availableRemotePackages: List<RemotePluginPackage> = emptyList(),
    val pendingApproval: PendingInstallApproval? = null,
    val aiStudio: AiStudioUiState = AiStudioUiState(),
    val activeDslDocument: PluginUiDocument? = null,
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncEpochMs: Long = 0L,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val officialPlugins: List<PluginCardItem>
        get() = plugins.filter { it.manifest.isProtected }

    val installedThirdPartyPlugins: List<PluginCardItem>
        get() = plugins.filterNot { it.manifest.isProtected }

    val selectedPlugin: PluginCardItem?
        get() = selectedPluginSlug?.let { slug -> plugins.firstOrNull { it.slug == slug } }
}
