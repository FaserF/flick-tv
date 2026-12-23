package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginRepositoryIndex
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.StoredPluginConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Snapshot of desktop Plugin Store state exposed to Compose UI. */
data class DesktopPluginStoreState(
    val officialPlugins: List<PluginManifest> = emptyList(),
    val installedPlugins: List<PluginManifest> = emptyList(),
    val configs: Map<String, StoredPluginConfig> = emptyMap(),
    val audioExtensions: List<AudioExtensionCatalogEntry> = emptyList(),
    val remoteRepos: List<String> = emptyList(),
    val activeTab: String = "official",
    val generatedBundle: GeneratedPluginBundle? = null,
    val previewDoc: PluginUiDocument? = null,
    val statusMessage: String? = null,
)

/**
 * Loads official built-in plugins (`media-hub`, `jellyfin`, `seerr`, `homeassistant`) from
 * packaged resources or repo dev paths, migrates [DesktopPreferences], syncs edits back,
 * and manages GitHub third-party plugins, Audio Extensions, and AI Plugin Studio.
 */
class DesktopPluginHost(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val secretVault: PluginSecretVault = DesktopPluginSecretVault.createDefault(dataDir),
    private val pluginsRootOverride: Path? = null,
    private val http: OkHttpClient = OkHttpClient(),
) {
    val registry = PluginRegistry()
    val configStore = PluginConfigStore(dataDir.toFile(), secretVault)
    val repoClient = GitHubPluginRepositoryClient(http)
    val sandbox = SandboxedPluginRuntime()

    private val _state = MutableStateFlow(DesktopPluginStoreState())
    val state: StateFlow<DesktopPluginStoreState> = _state.asStateFlow()

    var repositoryIndex: PluginRepositoryIndex? = null
        private set

    fun initialize(
        preferences: DesktopPreferences,
        onPreferencesUpdated: ((DesktopPreferences) -> DesktopPreferences) -> Unit = {},
    ) {
        val root = resolvePluginsRoot()
        if (root == null) {
            DesktopLog.w(TAG) { "Bundled plugins/ directory not found" }
            return
        }
        val repoFile = root.resolve("repository.json")
        if (Files.isRegularFile(repoFile)) {
            repositoryIndex = runCatching {
                PluginYamlParser.parseRepositoryIndex(Files.readString(repoFile))
            }.getOrElse { e ->
                DesktopLog.w(TAG, e) { "Could not parse plugins/repository.json" }
                null
            }
        }
        val slugs = repositoryIndex?.plugins?.map { it.slug } ?: OFFICIAL_SLUGS
        for (slug in slugs) {
            val yamlFile = root.resolve(slug).resolve("config.yaml")
            if (!Files.isRegularFile(yamlFile)) continue
            val manifest = try {
                PluginYamlParser.parseManifest(Files.readString(yamlFile), defaultSlug = slug)
            } catch (e: RuntimeException) {
                DesktopLog.w(TAG, e) { "Could not parse manifest for '$slug'" }
                continue
            }
            registerBuiltinPlugin(manifest, preferences)
        }
        val audioFile = root.resolve("audio-extensions").resolve("index.json")
        val extensions = if (Files.isRegularFile(audioFile)) {
            runCatching {
                PluginYamlParser.parseAudioExtensionCatalog(Files.readString(audioFile))
            }.getOrElse { e ->
                DesktopLog.w(TAG, e) { "Could not parse audio-extensions/index.json" }
                emptyList()
            }
        } else {
            emptyList()
        }
        refreshState(audioExtensions = extensions, onSync = onPreferencesUpdated, sync = false)
    }

    private fun registerBuiltinPlugin(manifest: PluginManifest, preferences: DesktopPreferences) {
        registry.register(
            object : LauncherPlugin {
                override val manifest: PluginManifest = manifest
                override suspend fun checkHealth(): PluginHealthReport {
                    val enabled = configStore.load(manifest).enabled
                    return PluginHealthReport(
                        slug = manifest.slug,
                        status = if (enabled) PluginHealthStatus.HEALTHY else PluginHealthStatus.DISABLED,
                        message = if (enabled) "Active" else "Disabled",
                    )
                }
            },
        )
        // Idempotent migration from DesktopPreferences into plugin config store.
        val legacyOptions = when (manifest.slug) {
            "media-hub" -> mapOf("server_url" to preferences.mediaHubBaseUrl)
            "jellyfin" -> mapOf(
                "auto_skip_intros" to (preferences.cinema.skipIntroMode.wireName == "auto_skip"),
                "auto_skip_credits" to (preferences.cinema.skipCreditsMode.wireName == "auto_skip"),
            )
            else -> emptyMap()
        }.filterValues { it != "" }
        configStore.migrateLegacyCredentials(manifest, legacyOptions, emptyMap())
    }

    fun selectTab(tab: String) {
        _state.value = _state.value.copy(activeTab = tab)
    }

    fun setPluginEnabled(
        slug: String,
        enabled: Boolean,
        onPreferencesUpdated: ((DesktopPreferences) -> DesktopPreferences) -> Unit = {},
    ) {
        val manifest = registry.get(slug)?.manifest ?: return
        configStore.setEnabled(manifest, enabled)
        refreshState(onSync = onPreferencesUpdated, sync = true)
    }

    fun updatePluginOptions(
        slug: String,
        options: Map<String, Any?>,
        onPreferencesUpdated: ((DesktopPreferences) -> DesktopPreferences) -> Unit = {},
    ): List<String> {
        val manifest = registry.get(slug)?.manifest ?: return listOf("Unknown plugin '$slug'")
        val existing = configStore.load(manifest)
        val merged = LinkedHashMap<String, Any?>(manifest.options).apply {
            putAll(existing.options)
            putAll(options)
        }
        val errors = PluginYamlParser.validateOptions(manifest, merged)
        if (errors.isNotEmpty()) return errors.map { "${it.field}: ${it.message}" }
        configStore.updateOptions(manifest, merged)
        refreshState(onSync = onPreferencesUpdated, sync = true)
        return emptyList()
    }

    fun uninstallPlugin(slug: String): Result<PluginManifest> {
        val result = registry.uninstall(slug)
        if (result.isSuccess) {
            refreshState()
        } else {
            _state.value = _state.value.copy(statusMessage = result.exceptionOrNull()?.message)
        }
        return result
    }

    suspend fun fetchRemoteRepo(rawRepoUrl: String): Result<PluginRepositoryIndex> = runCatching {
        val (_, index) = repoClient.fetchRepositoryIndex(rawRepoUrl)
        val repos = (_state.value.remoteRepos + rawRepoUrl.trim()).distinct()
        _state.value = _state.value.copy(remoteRepos = repos, statusMessage = "Loaded ${index.plugins.size} plugins from ${index.name}")
        index
    }

    fun installRemotePackage(pkg: RemotePluginPackage) {
        val manifest = pkg.manifest
        pkg.pluginJs?.let(SandboxedPluginRuntime::validateSource)
        registry.register(
            object : LauncherPlugin {
                override val manifest: PluginManifest = manifest
                override suspend fun checkHealth(): PluginHealthReport =
                    PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "Installed")
            },
        )
        val existing = configStore.load(manifest)
        configStore.save(
            manifest = manifest,
            enabled = existing.enabled,
            options = existing.options,
            personalization = existing.personalization,
            legacyMigrated = existing.legacyMigrated,
        )
        _state.value = _state.value.copy(
            previewDoc = pkg.uiDocument,
            statusMessage = "Installed '${manifest.name}' (${manifest.version})",
        )
        refreshState()
    }

    suspend fun generateWithAi(endpointUrl: String, apiKey: String, model: String, prompt: String): Result<GeneratedPluginBundle> =
        runCatching {
            val client = AiPluginStudioClient(AiStudioConfig(endpointUrl, apiKey, model), http)
            val bundle = client.generatePlugin(prompt)
            _state.value = _state.value.copy(
                generatedBundle = bundle,
                previewDoc = bundle.uiDocument,
                statusMessage = "Generated plugin '${bundle.slug}'",
            )
            bundle
        }

    fun exportGeneratedBundle(targetZip: File): Result<File> {
        val bundle = _state.value.generatedBundle
            ?: return Result.failure(IllegalStateException("No generated plugin bundle to export"))
        return runCatching {
            AiPluginStudioClient(AiStudioConfig("", "", ""), http).exportBundleAsZip(bundle, targetZip)
            targetZip
        }
    }

    fun clearStatus() {
        _state.value = _state.value.copy(statusMessage = null)
    }

    private fun refreshState(
        audioExtensions: List<AudioExtensionCatalogEntry> = _state.value.audioExtensions,
        onSync: ((DesktopPreferences) -> DesktopPreferences) -> Unit = {},
        sync: Boolean = false,
    ) {
        val all = registry.list().map { it.manifest }
        val configs = all.associate { it.slug to configStore.load(it) }
        if (sync) {
            configs["media-hub"]?.options?.get("server_url")?.toString()?.takeIf { it.isNotBlank() }?.let { url ->
                onSync { it.copy(mediaHubBaseUrl = url) }
            }
        }
        _state.value = _state.value.copy(
            officialPlugins = all.filter { it.builtin },
            installedPlugins = all.filterNot { it.builtin },
            configs = configs,
            audioExtensions = audioExtensions,
        )
    }

    fun resolvePluginsRoot(): Path? {
        val candidates = buildList {
            pluginsRootOverride?.let(::add)
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let {
                add(Path.of(it, "plugins"))
            }
            System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { app ->
                val parent = Path.of(app).parent
                if (parent != null) {
                    add(parent.resolve("app").resolve("resources").resolve("plugins"))
                    add(parent.resolve("resources").resolve("plugins"))
                }
            }
            add(Path.of("plugins"))
            add(Path.of("..", "plugins"))
            add(Path.of("..", "..", "plugins"))
        }
        return candidates.firstOrNull { Files.isDirectory(it) && Files.isRegularFile(it.resolve("repository.json")) }
    }

    companion object {
        private const val TAG = "DesktopPluginHost"
        val OFFICIAL_SLUGS = listOf("media-hub", "jellyfin", "seerr", "homeassistant")
    }
}
