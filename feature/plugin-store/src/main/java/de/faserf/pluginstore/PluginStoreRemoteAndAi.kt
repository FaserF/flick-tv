package de.faserf.pluginstore

import de.faserf.common.FaserfLogger
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.NormalizedGitHubRepo
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPersonalizationOverride
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import java.io.File

/**
 * Helper delegate keeping remote GitHub plugin fetching, sandboxed wrapping, and
 * AI Plugin Studio operations modular and cleanly separated from core store state.
 */
internal object PluginStoreRemoteAndAi {
    private const val TAG = "PluginStoreRemoteAi"

    suspend fun fetchRemotePackages(
        repoClient: GitHubPluginRepositoryClient,
        rawRepoUrl: String,
    ): Pair<String, List<RemotePluginPackage>> {
        val (repo, index) = repoClient.fetchRepositoryIndex(rawRepoUrl)
        val packages = index.plugins.mapNotNull { entry ->
            try {
                repoClient.fetchPluginPackage(repo, entry)
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Skipping unreachable plugin '${entry.slug}' in $rawRepoUrl", e)
                null
            }
        }
        return index.name to packages
    }

    fun toRemotePackage(bundle: GeneratedPluginBundle): RemotePluginPackage {
        val localRepo = NormalizedGitHubRepo(
            owner = "local",
            repo = "ai-studio",
            branch = "local",
            subPath = bundle.slug,
            rawBaseUrl = "local://ai-studio",
            repositoryJsonUrl = "local://ai-studio/repository.json",
            htmlUrl = "local://ai-studio/${bundle.slug}",
        )
        val entry = PluginRepositoryEntry(
            slug = bundle.slug,
            name = bundle.manifest.name,
            version = bundle.manifest.version,
            description = bundle.manifest.description,
            path = bundle.slug,
            engine = bundle.manifest.engine,
            builtin = false,
            removable = true,
            capabilities = bundle.manifest.capabilities,
        )
        return RemotePluginPackage(
            repo = localRepo,
            entry = entry,
            manifest = bundle.manifest.copy(builtin = false, removable = true),
            uiDocument = bundle.uiDocument,
            pluginJs = bundle.pluginJs,
            docsMd = bundle.docsMd,
            translations = emptyMap(),
        )
    }

    fun createSandboxedPlugin(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        source: String,
    ): LauncherPlugin = object : LauncherPlugin {
        override val manifest: PluginManifest = manifest
        override suspend fun checkHealth(): PluginHealthReport = PluginHealthReport(
            slug = manifest.slug,
            status = if (configStore.load(manifest).enabled) PluginHealthStatus.HEALTHY else PluginHealthStatus.DISABLED,
            message = "Sandboxed plugin ready",
        )
        override suspend fun homeShelves(): List<PluginShelf> = emptyList()
        override suspend fun search(query: String): List<PluginSearchHit> = emptyList()
        override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
            PluginActionResult(success = source.isNotBlank(), message = "Executed '$actionId' in sandbox")
    }

    fun validateSandboxSource(source: String?) {
        if (!source.isNullOrBlank()) {
            SandboxedPluginRuntime.validateSource(source)
        }
    }

    suspend fun generateBundle(
        client: AiPluginStudioClient,
        prompt: String,
        preferredSlug: String?,
    ): GeneratedPluginBundle = client.generatePlugin(prompt, preferredSlug)

    suspend fun personalize(
        client: AiPluginStudioClient,
        manifest: PluginManifest,
        current: PluginPersonalizationOverride?,
        prompt: String,
    ): PluginPersonalizationOverride = client.personalizePlugin(manifest, current, prompt)

    fun exportZip(
        clientFactory: (AiStudioConfig) -> AiPluginStudioClient,
        bundle: GeneratedPluginBundle,
        dest: File,
    ): File {
        dest.parentFile?.mkdirs()
        val client = clientFactory(AiStudioConfig("https://localhost", "", "auto/coding"))
        return client.exportBundleAsZip(bundle, dest)
    }
}
