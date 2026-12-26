// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.minios.MiniOsKernel
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.NormalizedGitHubRepo
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.PluginRepositoryIndex
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiDslCodec
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.StoredPluginConfig
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.SyncActionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Snapshot of desktop Plugin Store state exposed to Compose UI. */
data class DesktopPluginStoreState(
    val officialPlugins: List<PluginManifest> = emptyList(),
    val installedPlugins: List<PluginManifest> = emptyList(),
    val configs: Map<String, StoredPluginConfig> = emptyMap(),
    val audioExtensions: List<AudioExtensionCatalogEntry> = emptyList(),
    val remoteRepos: List<String> = emptyList(),
    val fetchedRepoEntries: List<PluginRepositoryEntry> = emptyList(),
    val fetchedRepo: NormalizedGitHubRepo? = null,
    val activeTab: String = "official",
    val selectedPluginSlug: String? = null,
    val catalogMeta: Map<String, DesktopPluginCatalogMeta> = emptyMap(),
    val generatedBundle: GeneratedPluginBundle? = null,
    val previewDoc: PluginUiDocument? = null,
    val lastHookOutput: String? = null,
    val syncSummary: String? = null,
    val statusMessage: String? = null,
)

/**
 * Loads official built-in plugins from packaged resources or repo dev paths, migrates
 * [DesktopPreferences], persists third-party/AI plugins on disk, executes hooks via
 * [SandboxedPluginRuntime] (Rhino JS), and runs [PluginFleetSyncEngine] account sync.
 */
class DesktopPluginHost(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val secretVault: PluginSecretVault = DesktopPluginSecretVault.createDefault(dataDir),
    private val pluginsRootOverride: Path? = null,
    private val http: OkHttpClient = OkHttpClient(),
    private val syncEngine: PluginFleetSyncEngine = PluginFleetSyncEngine(),
) {
    val registry = PluginRegistry()
    val configStore = PluginConfigStore(dataDir.toFile(), secretVault)
    val miniOsKernel = MiniOsKernel(
        platform = PluginPlatform.WINDOWS,
        registry = registry,
        configStore = configStore,
    )
    val repoClient = GitHubPluginRepositoryClient(http)
    val sandbox = SandboxedPluginRuntime()
    private val persistence = DesktopPluginPersistence(dataDir)
    private val syncHelper = DesktopPluginSyncHelper(syncEngine)
    private val sourceUrls = LinkedHashMap<String, String>()
    private val tombstonesFile: Path = dataDir.resolve("plugin-tombstones.json")
    private val tombstones = LinkedHashMap<String, Long>()

    private val _state = MutableStateFlow(DesktopPluginStoreState())
    val state: StateFlow<DesktopPluginStoreState> = _state.asStateFlow()

    var repositoryIndex: PluginRepositoryIndex? = null
        private set

    fun initialize(
        preferences: DesktopPreferences,
        onPreferencesUpdated: ((DesktopPreferences) -> DesktopPreferences) -> Unit = {},
    ) {
        loadTombstones()
        val root = resolvePluginsRoot()
        if (root != null) {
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
                    DesktopPluginV2Support.normalizeManifestForV2(
                        PluginYamlParser.parseManifest(Files.readString(yamlFile), defaultSlug = slug),
                    )
                } catch (e: RuntimeException) {
                    DesktopLog.w(TAG, e) { "Could not parse manifest for '$slug'" }
                    continue
                }
                registerBuiltinPlugin(manifest, preferences)
            }
        } else {
            DesktopLog.w(TAG) { "Bundled plugins/ directory not found" }
        }
        if (registry.get("nexscore") == null) {
            registerBuiltinPlugin(DesktopPluginV2Support.defaultNexScoreManifest(), preferences)
        }
        // Reload persisted third-party & AI-generated plugins from disk.
        for (bundle in persistence.loadAll()) {
            registerDynamicPlugin(bundle.manifest, bundle.sourceRepoUrl)
            if (bundle.uiDocument != null && _state.value.previewDoc == null) {
                _state.value = _state.value.copy(previewDoc = bundle.uiDocument)
            }
        }
        val audioExtensions = root?.resolve("audio-extensions")?.resolve("index.json")?.let { audioFile ->
            if (Files.isRegularFile(audioFile)) {
                runCatching { PluginYamlParser.parseAudioExtensionCatalog(Files.readString(audioFile)) }
                    .getOrElse { e ->
                        DesktopLog.w(TAG, e) { "Could not parse audio-extensions/index.json" }
                        emptyList()
                    }
            } else emptyList()
        }.orEmpty()
        val loadedMeta = root?.resolve("changelog-cache.json")?.let { cacheFile ->
            if (Files.isRegularFile(cacheFile)) {
                runCatching { DesktopPluginCatalogMetaParser.parse(Files.readString(cacheFile)) }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
        }.orEmpty()
        _state.value = _state.value.copy(catalogMeta = loadedMeta)
        refreshState(audioExtensions = audioExtensions, onSync = onPreferencesUpdated, sync = false)
        miniOsKernel.boot()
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

    private fun registerDynamicPlugin(manifest: PluginManifest, repoUrl: String) {
        if (repoUrl.isNotBlank()) sourceUrls[manifest.slug] = repoUrl
        registry.register(
            object : LauncherPlugin {
                override val manifest: PluginManifest = manifest
                override suspend fun checkHealth(): PluginHealthReport {
                    val enabled = configStore.load(manifest).enabled
                    return PluginHealthReport(
                        slug = manifest.slug,
                        status = if (enabled) PluginHealthStatus.HEALTHY else PluginHealthStatus.DISABLED,
                        message = if (enabled) "Installed" else "Disabled",
                    )
                }
            },
        )
    }

    fun selectTab(tab: String) {
        _state.value = _state.value.copy(activeTab = tab)
    }

    fun selectPlugin(slug: String?) {
        _state.value = _state.value.copy(
            activeTab = if (slug != null) "official" else _state.value.activeTab,
            selectedPluginSlug = slug,
        )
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

    fun savePluginSecret(slug: String, key: String, value: String) {
        if (key.isBlank()) return
        if (value.isBlank()) secretVault.removeSecret(slug, key) else secretVault.putSecret(slug, key, value)
        _state.value = _state.value.copy(statusMessage = "Updated secret '$key' for '$slug'")
    }

    fun getPluginSecret(slug: String, key: String): String = secretVault.getSecret(slug, key).orEmpty()

    fun isPluginActive(slug: String): Boolean {
        val manifest = registry.get(slug)?.manifest ?: return false
        return platformModeOnWindows(manifest) != PluginPlatformMode.UNSUPPORTED &&
            configStore.isEffectivelyActive(manifest, PluginPlatform.WINDOWS)
    }

    fun platformModeOnWindows(manifest: PluginManifest): PluginPlatformMode =
        manifest.platformModeFor(PluginPlatform.WINDOWS)

    fun supportsWindows(manifest: PluginManifest): Boolean =
        platformModeOnWindows(manifest) != PluginPlatformMode.UNSUPPORTED

    fun applyPresetDefaults(presetId: String, overwriteExisting: Boolean = false): Int {
        val updated = miniOsKernel.applyPresetDefaults(presetId, overwriteExisting)
        if (updated > 0) refreshState()
        return updated
    }

    fun softUninstallPlugin(slug: String): Result<StoredPluginConfig> {
        val result = miniOsKernel.softUninstall(slug)
        if (result.isSuccess) {
            tombstones.remove(slug)
            saveTombstones()
            _state.value = _state.value.copy(statusMessage = "Uninstalled '$slug' (settings preserved)")
            refreshState()
        } else {
            _state.value = _state.value.copy(statusMessage = result.exceptionOrNull()?.message)
        }
        return result
    }

    fun reinstallPlugin(slug: String): Result<StoredPluginConfig> {
        val result = miniOsKernel.reinstall(slug)
        if (result.isSuccess) {
            tombstones.remove(slug)
            saveTombstones()
            _state.value = _state.value.copy(statusMessage = "Reinstalled '$slug'")
            refreshState()
        } else {
            _state.value = _state.value.copy(statusMessage = result.exceptionOrNull()?.message)
        }
        return result
    }

    fun uninstallPlugin(slug: String): Result<PluginManifest> {
        val result = registry.uninstall(slug)
        if (result.isSuccess) {
            persistence.delete(slug)
            sourceUrls.remove(slug)
            tombstones[slug] = System.currentTimeMillis()
            saveTombstones()
            refreshState()
        } else {
            _state.value = _state.value.copy(statusMessage = result.exceptionOrNull()?.message)
        }
        return result
    }

    suspend fun fetchRemoteRepo(rawRepoUrl: String): Result<PluginRepositoryIndex> = runCatching {
        val (repo, index) = repoClient.fetchRepositoryIndex(rawRepoUrl)
        val repos = (_state.value.remoteRepos + rawRepoUrl.trim()).distinct()
        _state.value = _state.value.copy(
            remoteRepos = repos,
            fetchedRepo = repo,
            fetchedRepoEntries = index.plugins,
            statusMessage = "Loaded ${index.plugins.size} plugins from ${index.name}",
        )
        index
    }

    suspend fun installRemoteEntry(entry: PluginRepositoryEntry): Result<PluginManifest> = runCatching {
        val repo = _state.value.fetchedRepo ?: error("Fetch a repository before installing")
        val pkg = repoClient.fetchPluginPackage(repo, entry)
        installRemotePackage(pkg)
        pkg.manifest
    }

    fun installRemotePackage(pkg: RemotePluginPackage) {
        val manifest = pkg.manifest
        pkg.pluginJs?.let(SandboxedPluginRuntime::validateSource)
        tombstones.remove(manifest.slug)
        saveTombstones()
        registerDynamicPlugin(manifest, pkg.repo.htmlUrl)
        val yaml = serializeManifestYaml(manifest)
        val uiJson = pkg.uiDocument?.let { PluginUiDslCodec.toJson(it) }
        persistence.save(manifest, yaml, pkg.pluginJs, uiJson, pkg.repo.htmlUrl, kind = "github")
        val existing = configStore.load(manifest)
        configStore.save(manifest, existing.enabled, existing.options, existing.personalization, existing.legacyMigrated)
        _state.value = _state.value.copy(
            previewDoc = pkg.uiDocument,
            statusMessage = "Installed '${manifest.name}' (${manifest.version})",
        )
        refreshState()
    }

    /** Installs the currently generated AI Plugin Studio bundle locally and persists it to disk. */
    fun installGeneratedBundle(): Result<PluginManifest> = runCatching {
        val bundle = _state.value.generatedBundle ?: error("No generated plugin bundle to install")
        SandboxedPluginRuntime.validateSource(bundle.pluginJs)
        val manifest = PluginYamlParser.parseManifest(bundle.configYaml, defaultSlug = bundle.slug)
        tombstones.remove(manifest.slug)
        saveTombstones()
        registerDynamicPlugin(manifest, repoUrl = "ai-studio")
        val uiJson = bundle.uiJson.ifBlank { PluginUiDslCodec.toJson(bundle.uiDocument) }
        persistence.save(manifest, bundle.configYaml, bundle.pluginJs, uiJson, "ai-studio", kind = "ai_bundle")
        configStore.save(manifest, true, manifest.options, null, legacyMigrated = true)
        _state.value = _state.value.copy(
            previewDoc = bundle.uiDocument,
            statusMessage = "Installed AI plugin '${manifest.name}' locally",
        )
        refreshState()
        manifest
    }

    /** Executes a real Rhino JS sandboxed hook for an installed plugin slug. */
    suspend fun runPluginHook(slug: String, hook: PluginHook, context: JSONObject = JSONObject()): Result<JSONObject> {
        val manifest = registry.get(slug)?.manifest ?: return Result.failure(IllegalArgumentException("Unknown plugin '$slug'"))
        val source = persistence.loadSourceJs(slug)
            ?: return Result.failure(IllegalStateException("Plugin '$slug' has no plugin.js"))
        val res = sandbox.executeHook(manifest, source, hook, context)
        _state.value = _state.value.copy(
            lastHookOutput = res.fold(
                onSuccess = { it.toString(2) },
                onFailure = { "Error: ${it.message}" },
            ),
        )
        return res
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

    /** Runs bidirectional [PluginFleetSyncEngine] account sync (SemVer upgrade, tombstone uninstall, E2EE secrets). */
    suspend fun syncFleetPlugins(baseUrl: String, bearerToken: String): Result<String> {
        val all = registry.list().map { it.manifest }
        val enabledMap = all.associate { it.slug to configStore.load(it).enabled }
        val local = syncHelper.buildLocalLedger(all, enabledMap, sourceUrls, tombstones, secretVault, bearerToken)
        return syncHelper.sync(baseUrl, bearerToken, local).map { (decisions, _) ->
            var applied = 0
            for (d in decisions) {
                when (d.action) {
                    SyncActionType.UNINSTALL_FROM_REMOTE -> if (registry.get(d.slug)?.manifest?.isProtected == false) {
                        uninstallPlugin(d.slug); applied++
                    }
                    SyncActionType.INSTALL_FROM_REMOTE,
                    SyncActionType.UPGRADE_FROM_REMOTE,
                    -> {
                        val rec = d.targetRecord ?: continue
                        rec.encryptedSecrets?.let { blob ->
                            runCatching { DesktopPluginSecretsCipher.decryptSecrets(blob, bearerToken) }
                                .onSuccess { map -> map.forEach { (k, v) -> secretVault.putSecret(d.slug, k, v) } }
                                .onFailure { err -> DesktopLog.w(TAG, err) { "Failed to decrypt synced secrets for ${d.slug}" } }
                        }
                        if (rec.sourceUrl.startsWith("http")) {
                            runCatching { fetchRemoteRepo(rec.sourceUrl) }
                        }
                        applied++
                    }
                    else -> Unit
                }
            }
            val msg = "Sync complete: ${decisions.size} record(s), $applied applied"
            _state.value = _state.value.copy(syncSummary = msg, statusMessage = msg)
            msg
        }.onFailure { err ->
            _state.value = _state.value.copy(syncSummary = "Sync failed: ${err.message}", statusMessage = err.message)
        }
    }

    fun clearStatus() {
        _state.value = _state.value.copy(statusMessage = null)
    }

    fun sourceCodeFor(slug: String): String? = persistence.loadSourceJs(slug)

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
        miniOsKernel.refreshState()
    }

    private fun loadTombstones() {
        if (!Files.isRegularFile(tombstonesFile)) return
        runCatching {
            val obj = JSONObject(Files.readString(tombstonesFile))
            tombstones.clear()
            obj.keys().forEach { k -> tombstones[k] = obj.optLong(k, 0L) }
        }.onFailure { err -> DesktopLog.w(TAG, err) { "Could not read plugin tombstones" } }
    }

    private fun saveTombstones() {
        try {
            DesktopCache.createPrivateDirectories(dataDir)
            val obj = JSONObject().apply { tombstones.forEach { (k, v) -> put(k, v) } }
            Files.writeString(tombstonesFile, obj.toString())
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Could not persist plugin tombstones" }
        }
    }

    private fun serializeManifestYaml(m: PluginManifest): String =
        DesktopPluginV2Support.serializeManifestYaml(m)

    fun resolvePluginsRoot(): Path? =
        DesktopPluginV2Support.resolvePluginsRoot(pluginsRootOverride)

    companion object {
        private const val TAG = "DesktopPluginHost"
        val OFFICIAL_SLUGS = DesktopPluginV2Support.OFFICIAL_SLUGS
    }
}
