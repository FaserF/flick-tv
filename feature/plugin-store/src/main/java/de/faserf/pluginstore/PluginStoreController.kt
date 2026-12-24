package de.faserf.pluginstore

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.plugin.AiPluginStudioClient
import de.faserf.plugin.AiStudioConfig
import de.faserf.plugin.GeneratedPluginBundle
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginTranslations
import de.faserf.plugin.PluginYamlParser
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSyncKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates the SmartHome Launcher Unified Store Hub tabs:
 * Apps & Updates (slot), Official/Launcher Plugins, Audio Extensions, GitHub Plugins, and AI Plugin Studio.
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
) {
    constructor(
        ecosystemConfigStore: EcosystemConfigStore,
        storageDir: File,
        secretVault: AndroidPluginSecretVault,
        mediaHubApiProvider: () -> MediaHubApi? = {
            val cur = ecosystemConfigStore.current
            if (cur.mediaHubUrl.isBlank()) null
            else MediaHubApi(
                baseUrlProvider = { ecosystemConfigStore.current.mediaHubUrl },
                tokenProvider = { ecosystemConfigStore.current.mediaHubToken },
            )
        },
        autoSyncScope: CoroutineScope? = null,
        onPluginsSyncChanged: (deviceId: String, reason: String) -> Unit = { _, _ -> },
    ) : this(
        registry = PluginRegistry(),
        configStore = PluginConfigStore(storageDir, secretVault),
        runtimeConfigProvider = { ecosystemConfigStore.current },
        runtimeConfigUpdater = { transform -> ecosystemConfigStore.update(transform) },
        mediaHubApiProvider = mediaHubApiProvider,
        thirdPartyStorageDir = File(storageDir, "installed"),
        autoSyncScope = autoSyncScope,
        onPluginsSyncChanged = onPluginsSyncChanged,
    )

    private val _uiState = MutableStateFlow(PluginStoreUiState())
    val uiState: StateFlow<PluginStoreUiState> = _uiState.asStateFlow()

    private val docsBySlug = mutableMapOf<String, String>()
    private val translationsBySlug = mutableMapOf<String, PluginTranslations>()
    private val healthBySlug = mutableMapOf<String, PluginHealthReport>()

    fun bootstrapCatalog(catalog: BundledPluginCatalog) {
        val runtime = runtimeConfigProvider()
        catalog.officialPlugins.forEach { asset ->
            val manifest = asset.manifest.copy(builtin = true, removable = false)
            docsBySlug[manifest.slug] = asset.docsMarkdown
            val preferred = asset.translationsEn ?: asset.translationsDe
            if (preferred != null) translationsBySlug[manifest.slug] = preferred
            BuiltinPluginConfigBridge.migrateFromRuntimeConfig(manifest, configStore, runtime)
            registry.register(
                BuiltinPluginConfigBridge.createBuiltinPlugin(manifest, configStore, runtimeConfigProvider),
            )
        }
        loadInstalledThirdPartyPlugins()
        _uiState.update { it.copy(audioCatalog = catalog.audioExtensions) }
        refreshPluginCards()
    }

    /**
     * Reloads persisted GitHub & AI-generated plugin bundles from [thirdPartyStorageDir].
     */
    fun loadInstalledThirdPartyPlugins(): Int {
        val loaded = PluginStoreRemoteAndAi.loadPersistedPackages(thirdPartyStorageDir)
        var count = 0
        loaded.forEach { bundle ->
            try {
                PluginStoreRemoteAndAi.validateSandboxSource(bundle.pluginJs)
                docsBySlug[bundle.manifest.slug] = bundle.docsMarkdown
                registry.register(
                    PluginStoreRemoteAndAi.createSandboxedPlugin(
                        manifest = bundle.manifest,
                        configStore = configStore,
                        source = bundle.pluginJs,
                        sandboxRuntime = sandboxRuntime,
                    ),
                )
                count++
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Skipping invalid persisted plugin '${bundle.manifest.slug}'", e)
            }
        }
        if (count > 0) refreshPluginCards()
        return count
    }

    fun selectTab(tab: PluginStoreTab) {
        _uiState.update { it.copy(activeTab = tab, errorMessage = null, statusMessage = null) }
    }

    fun selectPlugin(slug: String?) {
        _uiState.update { it.copy(selectedPluginSlug = slug, validationErrors = emptyList(), errorMessage = null) }
    }

    fun setEnabled(slug: String, enabled: Boolean): Boolean {
        val plugin = registry.get(slug) ?: return false
        configStore.setEnabled(plugin.manifest, enabled)
        syncIfBuiltin(plugin.manifest)
        refreshPluginCards()
        triggerBackgroundSync()
        return true
    }

    fun savePluginConfig(
        slug: String,
        options: Map<String, Any?>,
        secrets: Map<String, String?> = emptyMap(),
    ): Boolean {
        val plugin = registry.get(slug) ?: return false
        val errors = PluginYamlParser.validateOptions(plugin.manifest, options)
        if (errors.isNotEmpty()) {
            _uiState.update { it.copy(validationErrors = errors, errorMessage = errors.first().message) }
            return false
        }
        configStore.updateOptions(plugin.manifest, options)
        secrets.forEach { (key, value) ->
            if (!value.isNullOrEmpty()) configStore.putSecret(slug, key, value)
        }
        syncIfBuiltin(plugin.manifest)
        _uiState.update {
            it.copy(
                validationErrors = emptyList(),
                errorMessage = null,
                statusMessage = "Saved ${plugin.manifest.name} configuration.",
            )
        }
        refreshPluginCards()
        triggerBackgroundSync()
        return true
    }

    fun exportPluginConfigJson(slug: String, includeSecrets: Boolean = false): String? {
        val plugin = registry.get(slug) ?: return null
        return configStore.exportConfigJson(slug, plugin.manifest, includeSecrets)
    }

    fun importPluginConfigJson(slug: String, rawJson: String): Boolean {
        val plugin = registry.get(slug) ?: return false
        return try {
            configStore.importConfigJson(plugin.manifest, rawJson)
            refreshPluginCards()
            _uiState.update { it.copy(statusMessage = "Imported config for ${plugin.manifest.name}.", errorMessage = null) }
            triggerBackgroundSync()
            true
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed importing config JSON for '$slug'", e)
            _uiState.update { it.copy(errorMessage = "Invalid config JSON: ${e.message}") }
            false
        }
    }

    fun resetPluginToDefaults(slug: String, clearSecrets: Boolean = false): Boolean {
        val plugin = registry.get(slug) ?: return false
        configStore.resetToDefaults(plugin.manifest, clearSecrets)
        refreshPluginCards()
        _uiState.update { it.copy(statusMessage = "Reset ${plugin.manifest.name} to defaults.", errorMessage = null) }
        triggerBackgroundSync()
        return true
    }

    fun uninstallPlugin(slug: String): Result<PluginManifest> {
        val meta = PluginStoreRemoteAndAi.loadMetaMap(thirdPartyStorageDir)[slug]
        val result = registry.uninstall(slug)
        result.onSuccess { removed ->
            PluginStoreRemoteAndAi.deletePersistedPackage(thirdPartyStorageDir, removed.slug)
            PluginStoreSyncHelper.recordTombstone(
                storageDir = thirdPartyStorageDir,
                slug = removed.slug,
                kind = meta?.kind ?: PluginSyncKind.GITHUB,
                version = removed.version,
                deviceId = deviceIdProvider(),
            )
            docsBySlug.remove(removed.slug)
            translationsBySlug.remove(removed.slug)
            healthBySlug.remove(removed.slug)
            _uiState.update { state ->
                state.copy(
                    selectedPluginSlug = state.selectedPluginSlug.takeUnless { it == removed.slug },
                    statusMessage = "Uninstalled ${removed.name}.",
                    errorMessage = null,
                )
            }
            refreshPluginCards()
            triggerBackgroundSync()
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Built-in plugins cannot be uninstalled.") }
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
        if (ok) {
            refreshLiveAudioExtensions()
            triggerBackgroundSync()
        }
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
            _uiState.update { state ->
                state.copy(
                    githubRepoUrls = (state.githubRepoUrls + clean).distinct(),
                    availableRemotePackages = (state.availableRemotePackages + packages).distinctBy { it.manifest.slug },
                    isLoading = false,
                    statusMessage = "Loaded ${packages.size} plugin(s) from $repoName.",
                )
            }
            packages
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed fetching GitHub plugin repository '$clean'", e)
            _uiState.update { it.copy(isLoading = false, errorMessage = "Failed loading repository: ${e.message}") }
            emptyList()
        }
    }

    fun requestInstallRemotePackage(repoUrl: String, pkg: RemotePluginPackage) {
        val baseline = registry.get(pkg.manifest.slug)?.manifest ?: PluginManifest(
            slug = pkg.manifest.slug,
            name = pkg.manifest.name,
            version = "0.0.0",
        )
        val diff = GitHubPluginRepositoryClient.computePermissionDiff(baseline, pkg.manifest)
        if (diff.hasEscalation) {
            _uiState.update { it.copy(pendingApproval = PendingInstallApproval(repoUrl, pkg, diff)) }
        } else {
            installRemotePackage(pkg, sourceUrl = repoUrl)
        }
    }

    fun confirmPendingInstall() {
        val pending = _uiState.value.pendingApproval ?: return
        _uiState.update { it.copy(pendingApproval = null) }
        installRemotePackage(
            pkg = pending.pkg,
            sourceUrl = pending.repoUrl,
            approvalToken = "approved_${System.currentTimeMillis()}",
        )
    }

    fun dismissPendingInstall() {
        _uiState.update { it.copy(pendingApproval = null) }
    }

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
        _uiState.update { it.copy(activeDslDocument = pkg.uiDocument ?: it.activeDslDocument, statusMessage = "Installed ${manifest.name} v${manifest.version}.", errorMessage = null) }
        refreshPluginCards()
        triggerBackgroundSync()
        return true
    }

    /**
     * Executes bidirectional fleet sync against `/api/v1/launcher/plugins/sync` via Media Hub.
     * Applies highest SemVer upgrades, tombstone uninstalls, options, audio extensions, and E2EE secrets.
     */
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
            refreshPluginCards()
            if (count > 0) {
                runCatching { onPluginsSyncChanged(deviceIdProvider(), "sync") }
            }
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
                it.copy(
                    aiStudio = it.aiStudio.copy(isGenerating = false, generatedBundle = bundle, previewDocument = bundle.uiDocument),
                    activeDslDocument = bundle.uiDocument,
                    statusMessage = "Generated plugin '${bundle.manifest.name}'. Preview ready.",
                )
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
        val client = buildAiClient() ?: run {
            missingAiEndpoint()
            return false
        }
        val current = configStore.load(plugin.manifest).personalization
        _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = true), errorMessage = null) }
        return try {
            val override = PluginStoreRemoteAndAi.personalize(client, plugin.manifest, current, prompt)
            configStore.savePersonalization(plugin.manifest, override)
            _uiState.update {
                it.copy(
                    aiStudio = it.aiStudio.copy(isGenerating = false, personalizationPreview = override),
                    statusMessage = "Applied AI customization to ${plugin.manifest.name}.",
                )
            }
            refreshPluginCards()
            true
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "AI personalization failed for '$slug'", e)
            _uiState.update { it.copy(aiStudio = it.aiStudio.copy(isGenerating = false), errorMessage = "AI customization failed: ${e.message}") }
            false
        }
    }

    fun installGeneratedBundle(
        bundle: GeneratedPluginBundle? = _uiState.value.aiStudio.generatedBundle,
    ): Boolean {
        val target = bundle ?: return false
        return installRemotePackage(
            pkg = PluginStoreRemoteAndAi.toRemotePackage(target),
            sourceUrl = "local://ai-studio/${target.slug}",
            kind = PluginSyncKind.AI_BUNDLE,
        )
    }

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
            } else {
                null
            }
        }
    }

    private fun triggerBackgroundSync() {
        val scope = autoSyncScope ?: return
        if (runtimeConfigProvider().mediaHubUrl.isBlank() || loginTokenProvider().isBlank()) return
        scope.launch {
            syncWithMediaHub().onSuccess {
                runCatching { onPluginsSyncChanged(deviceIdProvider(), "update") }
            }
        }
    }

    private fun syncIfBuiltin(manifest: PluginManifest) {
        if (!manifest.isProtected) return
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

    private fun refreshPluginCards() {
        val cards = registry.list().map { plugin ->
            val deps = unmetDependencies(plugin.manifest.slug)
            val health = if (deps.isNotEmpty()) PluginHealthReport(plugin.manifest.slug, PluginHealthStatus.DEGRADED, deps.first()) else healthBySlug[plugin.manifest.slug]
            PluginCardItem(plugin.manifest, configStore.load(plugin.manifest), health, docsBySlug[plugin.manifest.slug].orEmpty(), translationsBySlug[plugin.manifest.slug])
        }
        _uiState.update { it.copy(plugins = cards) }
    }

    private companion object {
        const val TAG = "PluginStoreController"
    }
}
