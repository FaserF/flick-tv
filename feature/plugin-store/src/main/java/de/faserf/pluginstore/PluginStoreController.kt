package de.faserf.pluginstore

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.minios.MiniOsKernel
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginTranslations
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.StoredPluginConfig
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSyncKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates the SmartHome Launcher Unified Store Hub and its underlying [MiniOsKernel].
 */
class PluginStoreController(
    val registry: PluginRegistry,
    val configStore: PluginConfigStore,
    private val runtimeConfigProvider: () -> FaserfRuntimeConfig = { FaserfRuntimeConfig() },
    private val runtimeConfigUpdater: ((FaserfRuntimeConfig) -> FaserfRuntimeConfig) -> Unit = {},
    private val mediaHubApiProvider: () -> MediaHubApi? = { null },
    private val repoClient: GitHubPluginRepositoryClient = GitHubPluginRepositoryClient(),
    private val sandboxRuntime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
    private val aiStudioClientFactory: (AiStudioConfig) -> AiPluginStudioClient = { AiPluginStudioClient(it) },
    private val thirdPartyStorageDir: File = File(System.getProperty("java.io.tmpdir"), "faserf_plugins_third_party"),
    private val syncEngine: PluginFleetSyncEngine = PluginFleetSyncEngine(),
    private val loginTokenProvider: () -> String = { runtimeConfigProvider().mediaHubToken },
    private val deviceIdProvider: () -> String = { runtimeConfigProvider().deviceId },
    private val autoSyncScope: CoroutineScope? = null,
    private val onPluginsSyncChanged: (deviceId: String, reason: String) -> Unit = { _, _ -> },
    val currentPlatform: PluginPlatform = PluginPlatform.ANDROID_PHONE,
) {
    constructor(
        ecosystemConfigStore: EcosystemConfigStore,
        storageDir: File,
        secretVault: AndroidPluginSecretVault,
        mediaHubApiProvider: () -> MediaHubApi? = {
            val cur = ecosystemConfigStore.current
            if (cur.mediaHubUrl.isBlank()) null
            else MediaHubApi({ ecosystemConfigStore.current.mediaHubUrl }, { ecosystemConfigStore.current.mediaHubToken })
        },
        autoSyncScope: CoroutineScope? = null,
        onPluginsSyncChanged: (deviceId: String, reason: String) -> Unit = { _, _ -> },
        currentPlatform: PluginPlatform = PluginPlatform.ANDROID_PHONE,
    ) : this(
        registry = PluginRegistry(),
        configStore = PluginConfigStore(storageDir, secretVault),
        runtimeConfigProvider = { ecosystemConfigStore.current },
        runtimeConfigUpdater = { transform -> ecosystemConfigStore.update(transform) },
        mediaHubApiProvider = mediaHubApiProvider,
        thirdPartyStorageDir = File(storageDir, "installed"),
        autoSyncScope = autoSyncScope,
        onPluginsSyncChanged = onPluginsSyncChanged,
        currentPlatform = currentPlatform,
    )

    val kernel: MiniOsKernel = PluginStoreLifecycleHelper.createKernel(currentPlatform, registry, configStore)

    private val _uiState = MutableStateFlow(PluginStoreUiState(currentPlatform = currentPlatform))
    val uiState: StateFlow<PluginStoreUiState> = _uiState.asStateFlow()

    private val docsBySlug = ConcurrentHashMap<String, String>()
    private val catalogMetaBySlug = ConcurrentHashMap<String, PluginCatalogMeta>()
    private val translationsEnBySlug = ConcurrentHashMap<String, PluginTranslations>()
    private val translationsDeBySlug = ConcurrentHashMap<String, PluginTranslations>()
    private val translationsBySlug = ConcurrentHashMap<String, PluginTranslations>()
    private val healthBySlug = ConcurrentHashMap<String, PluginHealthReport>()

    fun translationsFor(slug: String, languageTag: String): PluginTranslations? =
        if (languageTag.startsWith("de", ignoreCase = true)) translationsDeBySlug[slug] ?: translationsEnBySlug[slug]
        else translationsEnBySlug[slug] ?: translationsDeBySlug[slug]

    fun bootstrapCatalog(catalog: BundledPluginCatalog) {
        val runtime = runtimeConfigProvider()
        catalog.officialPlugins.forEach { asset ->
            val manifest = BuiltinPluginConfigBridge.normalizeOfficialManifest(asset.manifest)
            docsBySlug[manifest.slug] = asset.docsMarkdown
            asset.catalogMeta?.let { catalogMetaBySlug[manifest.slug] = it }
            asset.translationsEn?.let { translationsEnBySlug[manifest.slug] = it }
            asset.translationsDe?.let { translationsDeBySlug[manifest.slug] = it }
            (asset.translationsEn ?: asset.translationsDe)?.let { translationsBySlug[manifest.slug] = it }
            BuiltinPluginConfigBridge.migrateFromRuntimeConfig(manifest, configStore, runtime)
            val plugin = when {
                manifest.slug == BuiltinPluginConfigBridge.SLUG_PWA_APPS -> BuiltinPluginConfigBridge.createPwaLauncherPlugin(manifest)
                manifest.engine.startsWith("js:") && asset.pluginJs != null -> PluginStoreRemoteAndAi.createSandboxedPlugin(manifest, configStore, asset.pluginJs, sandboxRuntime)
                else -> BuiltinPluginConfigBridge.createBuiltinPlugin(manifest, configStore, runtimeConfigProvider)
            }
            registry.register(plugin)
        }
        loadInstalledThirdPartyPlugins()
        kernel.boot()
        _uiState.update { it.copy(audioCatalog = catalog.audioExtensions, currentPlatform = currentPlatform) }
        refreshPluginCards()
    }

    fun loadInstalledThirdPartyPlugins(): Int {
        val loaded = PluginStoreRemoteAndAi.loadPersistedPackages(thirdPartyStorageDir)
        var count = 0
        loaded.forEach { bundle ->
            try {
                PluginStoreRemoteAndAi.validateSandboxSource(bundle.pluginJs)
                docsBySlug[bundle.manifest.slug] = bundle.docsMarkdown
                registry.register(
                    PluginStoreRemoteAndAi.createSandboxedPlugin(bundle.manifest, configStore, bundle.pluginJs, sandboxRuntime),
                )
                count++
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Skipping invalid persisted plugin '${bundle.manifest.slug}'", e)
            }
        }
        if (count > 0) {
            kernel.refreshState()
            refreshPluginCards()
        }
        return count
    }

    fun selectTab(tab: PluginStoreTab) { _uiState.update { it.copy(activeTab = tab, errorMessage = null, statusMessage = null) } }
    fun selectCategory(category: PluginStoreCategoryFilter) { _uiState.update { it.copy(selectedCategory = category) } }
    fun selectPlugin(slug: String?) {
        _uiState.update { cur ->
            val targetTab = if (slug != null && cur.plugins.any { it.slug == slug && it.manifest.builtin }) {
                PluginStoreTab.OFFICIAL
            } else {
                cur.activeTab
            }
            cur.copy(activeTab = targetTab, selectedPluginSlug = slug, validationErrors = emptyList(), errorMessage = null)
        }
    }

    fun isPluginActive(slug: String): Boolean {
        val plugin = registry.get(slug) ?: return slug == BuiltinPluginConfigBridge.SLUG_APP_STORE
        return configStore.isEffectivelyActive(plugin.manifest, currentPlatform)
    }

    fun setEnabled(slug: String, enabled: Boolean): Boolean = applyLifecycle(slug) {
        PluginStoreLifecycleHelper.setEnabled(kernel, slug, enabled)
    }

    fun setPlatformEnabled(slug: String, platform: PluginPlatform, enabled: Boolean): Boolean =
        applyLifecycle(slug, syncRuntime = platform == currentPlatform) {
            PluginStoreLifecycleHelper.setPlatformEnabled(kernel, slug, platform, enabled)
        }

    private fun applyLifecycle(
        slug: String,
        syncRuntime: Boolean = true,
        op: () -> Result<StoredPluginConfig>,
    ): Boolean {
        val plugin = registry.get(slug) ?: return false
        return op().fold(
            onSuccess = {
                if (syncRuntime) syncIfBuiltin(plugin.manifest)
                refreshPluginCards(); triggerBackgroundSync(); true
            },
            onFailure = { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Core OS plugin cannot be modified.") }
                false
            },
        )
    }

    /** Soft-uninstalls a removable official plugin while retaining manifest & secrets for 1-tap reinstall. */
    fun softUninstallPlugin(slug: String): Result<StoredPluginConfig> {
        val plugin = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        val result = PluginStoreLifecycleHelper.softUninstall(kernel, slug)
        return result.onSuccess {
            val kind = if (plugin.manifest.builtin) PluginSyncKind.BUILTIN else PluginSyncKind.GITHUB
            PluginStoreSyncHelper.recordTombstone(thirdPartyStorageDir, slug, kind, plugin.manifest.version, deviceIdProvider())
            syncIfBuiltin(plugin.manifest)
            _uiState.update { st ->
                st.copy(
                    selectedPluginSlug = st.selectedPluginSlug.takeUnless { it == slug },
                    statusMessage = "Uninstalled ${plugin.manifest.name}. Tap Reinstall to restore.",
                    errorMessage = null,
                )
            }
            refreshPluginCards()
            triggerBackgroundSync()
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Core OS plugin cannot be uninstalled.") }
        }
    }

    /** Restores a previously soft-uninstalled plugin (`installed = true, enabled = true`) and clears its tombstone. */
    fun reinstallPlugin(slug: String): Result<StoredPluginConfig> {
        val plugin = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        val result = PluginStoreLifecycleHelper.reinstall(kernel, slug)
        return result.onSuccess {
            PluginStoreSyncHelper.clearTombstone(thirdPartyStorageDir, slug)
            syncIfBuiltin(plugin.manifest)
            _uiState.update { it.copy(statusMessage = "Reinstalled ${plugin.manifest.name}.", errorMessage = null) }
            refreshPluginCards()
            triggerBackgroundSync()
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Failed to reinstall ${plugin.manifest.name}.") }
        }
    }

    fun savePluginConfig(slug: String, options: Map<String, Any?>, secrets: Map<String, String?> = emptyMap()): Boolean {
        val plugin = registry.get(slug) ?: return false
        val errors = PluginYamlParser.validateOptions(plugin.manifest, options)
        if (errors.isNotEmpty()) {
            _uiState.update { it.copy(validationErrors = errors, errorMessage = errors.first().message) }
            return false
        }
        configStore.updateOptions(plugin.manifest, options)
        secrets.forEach { (key, value) -> if (!value.isNullOrEmpty()) configStore.putSecret(slug, key, value) }
        syncIfBuiltin(plugin.manifest); kernel.refreshState()
        _uiState.update { it.copy(validationErrors = emptyList(), errorMessage = null, statusMessage = "Saved ${plugin.manifest.name} configuration.") }
        refreshPluginCards(); triggerBackgroundSync(); return true
    }

    fun exportPluginConfigJson(slug: String, includeSecrets: Boolean = false): String? =
        registry.get(slug)?.let { configStore.exportConfigJson(slug, it.manifest, includeSecrets) }

    fun importPluginConfigJson(slug: String, rawJson: String): Boolean {
        val plugin = registry.get(slug) ?: return false
        return try {
            configStore.importConfigJson(plugin.manifest, rawJson); kernel.refreshState(); refreshPluginCards()
            _uiState.update { it.copy(statusMessage = "Imported config for ${plugin.manifest.name}.", errorMessage = null) }
            triggerBackgroundSync(); true
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed importing config JSON for '$slug'", e)
            _uiState.update { it.copy(errorMessage = "Invalid config JSON: ${e.message}") }; false
        }
    }

    fun resetPluginToDefaults(slug: String, clearSecrets: Boolean = false): Boolean {
        val plugin = registry.get(slug) ?: return false
        configStore.resetToDefaults(plugin.manifest, clearSecrets); kernel.refreshState(); refreshPluginCards()
        _uiState.update { it.copy(statusMessage = "Reset ${plugin.manifest.name} to defaults.", errorMessage = null) }
        triggerBackgroundSync(); return true
    }

    fun uninstallPlugin(slug: String): Result<PluginManifest> {
        val existing = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not installed"))
        if (existing.manifest.builtin) {
            return softUninstallPlugin(slug).map { existing.manifest }
        }
        val meta = PluginStoreRemoteAndAi.loadMetaMap(thirdPartyStorageDir)[slug]
        val result = registry.uninstall(slug)
        result.onSuccess { removed ->
            PluginStoreRemoteAndAi.deletePersistedPackage(thirdPartyStorageDir, removed.slug)
            PluginStoreSyncHelper.recordTombstone(thirdPartyStorageDir, removed.slug, meta?.kind ?: PluginSyncKind.GITHUB, removed.version, deviceIdProvider())
            docsBySlug.remove(removed.slug)
            translationsEnBySlug.remove(removed.slug)
            translationsDeBySlug.remove(removed.slug)
            translationsBySlug.remove(removed.slug)
            healthBySlug.remove(removed.slug)
            kernel.refreshState()
            _uiState.update { st ->
                st.copy(selectedPluginSlug = st.selectedPluginSlug.takeUnless { it == removed.slug }, statusMessage = "Uninstalled ${removed.name}.", errorMessage = null)
            }
            refreshPluginCards()
            triggerBackgroundSync()
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Core OS plugin cannot be uninstalled.") }
        }
        return result
    }

    suspend fun refreshHealthChecks() {
        registry.healthCheckAll().forEach { (slug, report) -> healthBySlug[slug] = report }
        refreshPluginCards()
    }

    suspend fun refreshLiveAudioExtensions(): List<LiveAudioExtension> {
        val api = mediaHubApiProvider() ?: return emptyList()
        val result = api.extensions()
        if (!result.ok || result.body.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Could not load live audio extensions from Media Hub.") }
            return emptyList()
        }
        val parsed = runCatching { PluginBundlePersistence.parseLiveExtensions(result.body) }
            .onFailure { e -> FaserfLogger.w(TAG, "Failed parsing live audio extensions payload", e) }
            .getOrDefault(emptyList())
        _uiState.update { it.copy(liveAudioExtensions = parsed, errorMessage = null) }
        return parsed
    }

    suspend fun toggleLiveAudioExtension(extId: String, enabled: Boolean): Boolean {
        val api = mediaHubApiProvider() ?: return false
        val ok = api.toggleExtension(extId, enabled).ok
        if (ok) { refreshLiveAudioExtensions(); triggerBackgroundSync() }
        return ok
    }

    fun addCustomExtensionRepoUrl(url: String) {
        val clean = url.trim().ifEmpty { return }
        _uiState.update { it.copy(customExtensionRepoUrls = (it.customExtensionRepoUrls + clean).distinct()) }
    }

    suspend fun addGitHubRepository(rawRepoUrl: String): List<RemotePluginPackage> {
        val clean = rawRepoUrl.trim().ifEmpty { return emptyList() }
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        return try {
            val (repoName, packages) = PluginStoreRemoteAndAi.fetchRemotePackages(repoClient, clean)
            _uiState.update { st ->
                st.copy(githubRepoUrls = (st.githubRepoUrls + clean).distinct(), availableRemotePackages = (st.availableRemotePackages + packages).distinctBy { it.manifest.slug }, isLoading = false, statusMessage = "Loaded ${packages.size} plugin(s) from $repoName.")
            }
            packages
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed fetching GitHub plugin repository '$clean'", e)
            _uiState.update { it.copy(isLoading = false, errorMessage = "Failed loading repository: ${e.message}") }
            emptyList()
        }
    }

    fun requestInstallRemotePackage(repoUrl: String, pkg: RemotePluginPackage) {
        val baseline = registry.get(pkg.manifest.slug)?.manifest ?: PluginManifest(slug = pkg.manifest.slug, name = pkg.manifest.name, version = "0.0.0")
        val diff = GitHubPluginRepositoryClient.computePermissionDiff(baseline, pkg.manifest)
        if (diff.hasEscalation) _uiState.update { it.copy(pendingApproval = PendingInstallApproval(repoUrl, pkg, diff)) }
        else installRemotePackage(pkg, sourceUrl = repoUrl)
    }

    fun confirmPendingInstall() {
        val pending = _uiState.value.pendingApproval ?: return
        _uiState.update { it.copy(pendingApproval = null) }
        installRemotePackage(pending.pkg, pending.repoUrl, approvalToken = "approved_${System.currentTimeMillis()}")
    }

    fun dismissPendingInstall() { _uiState.update { it.copy(pendingApproval = null) } }

    fun installRemotePackage(
        pkg: RemotePluginPackage,
        sourceUrl: String = pkg.repo.htmlUrl,
        kind: PluginSyncKind = PluginSyncKind.GITHUB,
        approvalToken: String? = null,
    ): Boolean {
        val manifest = pkg.manifest.copy(builtin = false, removable = true)
        try {
            PluginStoreRemoteAndAi.validateSandboxSource(pkg.pluginJs)
        } catch (e: RuntimeException) {
            _uiState.update { it.copy(errorMessage = "Rejected unsafe plugin code: ${e.message}") }
            return false
        }
        PluginStoreRemoteAndAi.persistPackage(
            thirdPartyStorageDir, pkg.copy(manifest = manifest), sourceUrl, kind,
            manifest.allowedDomains.map { it.lowercase() }.toSet(), approvalToken,
        )
        PluginStoreSyncHelper.clearTombstone(thirdPartyStorageDir, manifest.slug)
        docsBySlug[manifest.slug] = pkg.docsMd.orEmpty()
        registry.register(PluginStoreRemoteAndAi.createSandboxedPlugin(manifest, configStore, pkg.pluginJs.orEmpty(), sandboxRuntime))
        kernel.refreshState()
        _uiState.update { it.copy(activeDslDocument = pkg.uiDocument ?: it.activeDslDocument, statusMessage = "Installed ${manifest.name} v${manifest.version}.", errorMessage = null) }
        refreshPluginCards()
        triggerBackgroundSync()
        return true
    }

    suspend fun syncWithMediaHub(loginTokenOverride: (() -> String)? = null): Result<Int> {
        val url = runtimeConfigProvider().mediaHubUrl.trim()
        val token = (loginTokenOverride?.invoke() ?: loginTokenProvider()).trim()
        _uiState.update { it.copy(isSyncing = true, errorMessage = null) }
        val result = PluginStoreSyncHelper.syncWithMediaHub(
            url, token, deviceIdProvider(), syncEngine, repoClient, registry, configStore,
            thirdPartyStorageDir, _uiState.value.liveAudioExtensions,
            onInstallRemote = { src, manifest, kind, rec, ask ->
                _uiState.value.availableRemotePackages.firstOrNull { it.manifest.slug == manifest.slug }?.let { pkg ->
                    if (ask) requestInstallRemotePackage(src, pkg) else installRemotePackage(pkg, src, kind, rec.permissionApprovalToken)
                }
            },
            onUninstallRemote = { slug -> uninstallPlugin(slug) },
            onToggleAudio = { extId, en -> toggleLiveAudioExtension(extId, en) },
            onFetchRemotePackage = { src, slug ->
                runCatching {
                    PluginStoreRemoteAndAi.fetchRemotePackages(repoClient, src).second.firstOrNull { it.manifest.slug == slug }?.also { fetched ->
                        _uiState.update { st -> st.copy(availableRemotePackages = (st.availableRemotePackages + fetched).distinctBy { it.manifest.slug }) }
                    }
                }.onFailure { err -> FaserfLogger.w(TAG, "Failed fetching synced plugin '$slug' from $src", err) }.getOrNull()
            },
        )
        return result.onSuccess { count ->
            kernel.refreshState()
            refreshPluginCards()
            if (count > 0) runCatching { onPluginsSyncChanged(deviceIdProvider(), "sync") }
            _uiState.update { it.copy(isSyncing = false, lastSyncEpochMs = System.currentTimeMillis(), statusMessage = "Plugin sync complete ($count updated).", errorMessage = null) }
        }.onFailure { err ->
            _uiState.update { it.copy(isSyncing = false, errorMessage = "Sync failed: ${err.message}") }
        }
    }

    suspend fun generatePluginWithAi(prompt: String, preferredSlug: String? = null): GeneratedPluginBundle? {
        val client = buildAiClient() ?: return missingAiEndpoint()
        _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = true, prompt = prompt), errorMessage = null) }
        return try {
            val bundle = PluginStoreRemoteAndAi.generateBundle(client, prompt, preferredSlug)
            _uiState.update {
                it.copy(aiStudio = it.aiStudio.copy(isGenerating = false, generatedBundle = bundle, previewDocument = bundle.uiDocument), activeDslDocument = bundle.uiDocument, statusMessage = "Generated plugin '${bundle.manifest.name}'. Preview ready.")
            }
            bundle
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "AI plugin generation failed", e)
            _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = false), errorMessage = "AI generation failed: ${e.message}") }
            null
        }
    }

    suspend fun personalizePluginWithAi(slug: String, prompt: String): Boolean {
        val plugin = registry.get(slug) ?: return false
        val client = buildAiClient() ?: run { missingAiEndpoint(); return false }
        val current = configStore.load(plugin.manifest).personalization
        _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = true), errorMessage = null) }
        return try {
            val override = PluginStoreRemoteAndAi.personalize(client, plugin.manifest, current, prompt)
            configStore.savePersonalization(plugin.manifest, override)
            _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = false, personalizationPreview = override), statusMessage = "Applied AI customization to ${plugin.manifest.name}.") }
            refreshPluginCards()
            true
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "AI personalization failed for '$slug'", e)
            _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = false), errorMessage = "AI customization failed: ${e.message}") }
            false
        }
    }

    fun installGeneratedBundle(bundle: GeneratedPluginBundle? = _uiState.value.aiStudio.generatedBundle): Boolean =
        bundle?.let { installRemotePackage(PluginStoreRemoteAndAi.toRemotePackage(it), "local://ai-studio/${it.slug}", PluginSyncKind.AI_BUNDLE) } ?: false

    fun exportGeneratedBundleZip(targetZip: File? = null): File? {
        val bundle = _uiState.value.aiStudio.generatedBundle ?: return null
        val dest = targetZip ?: File(thirdPartyStorageDir, "${bundle.slug}.zip")
        return try {
            val file = PluginStoreRemoteAndAi.exportZip(aiStudioClientFactory, bundle, dest)
            _uiState.update { it.copy(aiStudio = it.aiStudio.copy(lastExportPath = file.absolutePath), statusMessage = "Exported ${file.name}.") }
            file
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed exporting AI plugin ZIP", e)
            _uiState.update { it.copy(errorMessage = "ZIP export failed: ${e.message}") }
            null
        }
    }

    fun unmetDependencies(slug: String): List<String> {
        val runtime = runtimeConfigProvider()
        return registry.evaluateDependencies(slug, configStore) { dep ->
            if (dep == BuiltinPluginConfigBridge.SLUG_HOME_ASSISTANT && (runtime.haUrl.isBlank() || runtime.haToken.isBlank())) {
                "Configure Home Assistant URL and access token first."
            } else null
        }
    }

    private fun triggerBackgroundSync() {
        val scope = autoSyncScope ?: return
        if (runtimeConfigProvider().mediaHubUrl.isBlank() || loginTokenProvider().isBlank()) return
        scope.launch { syncWithMediaHub().onSuccess { runCatching { onPluginsSyncChanged(deviceIdProvider(), "update") } } }
    }

    private fun syncIfBuiltin(manifest: PluginManifest) {
        if (!manifest.builtin) return
        val resolved = configStore.getResolvedOptions(manifest)
        val secrets = manifest.allSecretKeys().associateWith { configStore.getSecret(manifest.slug, it) }
        runtimeConfigUpdater { cur -> BuiltinPluginConfigBridge.applyPluginToRuntimeConfig(manifest.slug, resolved, secrets, cur) }
    }

    private fun buildAiClient(): AiPluginStudioClient? {
        val cfg = runtimeConfigProvider()
        val endpoint = cfg.omniRouteUrl.trim().ifBlank { return null }
        return aiStudioClientFactory(AiStudioConfig(endpoint, cfg.omniRouteApiKey, cfg.omniRouteModel.trim().ifBlank { "auto/coding" }))
    }

    private fun missingAiEndpoint(): GeneratedPluginBundle? {
        _uiState.update { it.copy(errorMessage = "Configure OmniRoute or AI endpoint first.") }
        return null
    }

    fun refreshPluginCards() {
        val cards = PluginStoreLifecycleHelper.buildCards(registry, configStore, currentPlatform, docsBySlug, translationsBySlug, healthBySlug, ::unmetDependencies, catalogMetaBySlug)
        _uiState.update { it.copy(plugins = cards, currentPlatform = currentPlatform) }
    }

    private companion object {
        const val TAG = "PluginStoreController"
    }
}
