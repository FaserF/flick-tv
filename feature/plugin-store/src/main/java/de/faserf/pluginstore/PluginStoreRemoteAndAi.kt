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
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPersonalizationOverride
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.SandboxedPluginRuntime
import de.faserf.plugin.sync.PluginSyncKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk-persisted metadata for an installed third-party GitHub or AI-generated plugin bundle.
 */
internal data class PersistedPluginMeta(
    val slug: String,
    val sourceUrl: String = "",
    val kind: PluginSyncKind = PluginSyncKind.GITHUB,
    val installedAtEpochMs: Long = 0L,
    val approvedDomains: Set<String> = emptySet(),
    val permissionApprovalToken: String? = null,
)

internal data class PersistedPluginBundle(
    val manifest: PluginManifest,
    val pluginJs: String,
    val uiDocument: PluginUiDocument?,
    val docsMarkdown: String,
    val meta: PersistedPluginMeta,
)

/**
 * Handles remote GitHub plugin fetching, disk bundle persistence under
 * `<thirdPartyStorageDir>/<slug>/{manifest.json,plugin.js,ui.json,DOCS.md,meta.json}`,
 * real Rhino [SandboxedPluginRuntime] execution, and AI Plugin Studio calls.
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

    fun persistPackage(
        storageDir: File,
        pkg: RemotePluginPackage,
        sourceUrl: String,
        kind: PluginSyncKind,
        approvedDomains: Set<String> = pkg.manifest.allowedDomains.toSet(),
        permissionApprovalToken: String? = null,
    ): File? = PluginBundlePersistence.persist(storageDir, pkg, sourceUrl, kind, approvedDomains, permissionApprovalToken)

    fun deletePersistedPackage(storageDir: File, slug: String): Boolean = PluginBundlePersistence.delete(storageDir, slug)

    fun loadPersistedPackages(storageDir: File): List<PersistedPluginBundle> = PluginBundlePersistence.loadAll(storageDir)

    fun loadMetaMap(storageDir: File): Map<String, PersistedPluginMeta> =
        PluginBundlePersistence.loadAll(storageDir).associate { it.manifest.slug to it.meta }

    /**
     * Wraps a third-party/AI JS plugin bundle so lifecycle hooks execute inside [sandboxRuntime]
     * (Mozilla Rhino ES6 interpreted mode with allowlisted `http.fetch` and scoped storage).
     */
    fun createSandboxedPlugin(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        source: String,
        sandboxRuntime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
    ): LauncherPlugin = object : LauncherPlugin {
        override val manifest: PluginManifest = manifest

        private fun buildHookContext(): JSONObject = JSONObject().apply {
            val cfg = configStore.load(manifest)
            put("slug", manifest.slug)
            put("version", manifest.version)
            put("enabled", cfg.enabled)
            put("options", JSONObject().apply {
                configStore.getResolvedOptions(manifest).forEach { (k, v) -> put(k, v ?: JSONObject.NULL) }
            })
        }

        override suspend fun checkHealth(): PluginHealthReport {
            if (!configStore.load(manifest).enabled) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled by user")
            }
            if (source.isBlank()) {
                return PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "Declarative plugin ready")
            }
            val result = sandboxRuntime.executeHook(manifest, source, PluginHook.ON_SETTINGS_CHANGED, buildHookContext())
            return result.fold(
                onSuccess = { json ->
                    val statusWire = json.optString("status").lowercase()
                    val status = when (statusWire) {
                        "degraded" -> PluginHealthStatus.DEGRADED
                        "unavailable", "error" -> PluginHealthStatus.UNAVAILABLE
                        "disabled" -> PluginHealthStatus.DISABLED
                        else -> PluginHealthStatus.HEALTHY
                    }
                    PluginHealthReport(
                        slug = manifest.slug,
                        status = status,
                        message = json.optString("message").ifBlank { "Sandboxed plugin healthy" },
                    )
                },
                onFailure = { err ->
                    FaserfLogger.w(TAG, "healthCheck hook failed for '${manifest.slug}'", err)
                    PluginHealthReport(manifest.slug, PluginHealthStatus.DEGRADED, err.message ?: "Hook error")
                },
            )
        }

        override suspend fun homeShelves(): List<PluginShelf> {
            if (!configStore.load(manifest).enabled || source.isBlank()) return emptyList()
            return sandboxRuntime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, buildHookContext())
                .onFailure { err -> FaserfLogger.w(TAG, "homeShelves hook failed for '${manifest.slug}'", err) }
                .map { parseShelves(manifest.slug, it) }
                .getOrDefault(emptyList())
        }

        override suspend fun search(query: String): List<PluginSearchHit> {
            if (!configStore.load(manifest).enabled || source.isBlank() || query.isBlank()) return emptyList()
            val ctx = buildHookContext().put("query", query)
            return sandboxRuntime.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx)
                .onFailure { err -> FaserfLogger.w(TAG, "search hook failed for '${manifest.slug}'", err) }
                .map { parseSearchHits(manifest.slug, it) }
                .getOrDefault(emptyList())
        }

        override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
            if (!configStore.load(manifest).enabled) {
                return PluginActionResult(success = false, message = "Plugin '${manifest.name}' is disabled.")
            }
            if (source.isBlank()) {
                return PluginActionResult(success = false, message = "Plugin '${manifest.name}' defines no script.")
            }
            val paramsJson = JSONObject().apply { params.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
            val ctx = buildHookContext().put("actionId", actionId).put("params", paramsJson)
            return sandboxRuntime.executeHook(manifest, source, PluginHook.ON_ACTION, ctx).fold(
                onSuccess = { json ->
                    val data = buildMap<String, Any?> {
                        json.optJSONObject("data")?.let { d ->
                            for (k in d.keys()) put(k, d.opt(k))
                        }
                    }
                    PluginActionResult(
                        success = json.optBoolean("success", true),
                        message = json.optString("message").ifBlank { "Executed '$actionId'" },
                        data = data,
                        deepLink = json.optString("deepLink").ifBlank { json.optString("deep_link") }.ifBlank { null },
                    )
                },
                onFailure = { err ->
                    FaserfLogger.w(TAG, "executeAction '$actionId' failed for '${manifest.slug}'", err)
                    PluginActionResult(success = false, message = err.message ?: "Sandbox action failed")
                },
            )
        }
    }

    internal fun parseShelves(slug: String, payload: JSONObject): List<PluginShelf> {
        val arr = payload.optJSONArray("shelves") ?: payload.optJSONArray("value") ?: payload.optJSONArray("items") ?: return emptyList()
        if (arr.length() == 0) return emptyList()
        val first = arr.optJSONObject(0) ?: return emptyList()
        // Support either an array of shelf objects or a flat array of items wrapped into a default shelf.
        return if (first.has("items")) {
            buildList {
                for (i in 0 until arr.length()) {
                    val shelfObj = arr.optJSONObject(i) ?: continue
                    val items = parseShelfItems(shelfObj.optJSONArray("items"))
                    if (items.isNotEmpty()) {
                        add(
                            PluginShelf(
                                id = shelfObj.optString("id").ifBlank { "${slug}_shelf_$i" },
                                title = shelfObj.optString("title").ifBlank { slug },
                                items = items,
                                layout = shelfObj.optString("layout").ifBlank { "row" },
                            ),
                        )
                    }
                }
            }
        } else {
            val items = parseShelfItems(arr)
            if (items.isEmpty()) emptyList() else listOf(PluginShelf(id = "${slug}_shelf_0", title = slug, items = items))
        }
    }

    private fun parseShelfItems(arr: JSONArray?): List<PluginShelfItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    PluginShelfItem(
                        id = obj.optString("id").ifBlank { "item_$i" },
                        title = title,
                        subtitle = obj.optString("subtitle").ifBlank { null },
                        imageUrl = obj.optString("imageUrl").ifBlank { obj.optString("image_url") }.ifBlank { null },
                        deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { null },
                        badge = obj.optString("badge").ifBlank { null },
                    ),
                )
            }
        }
    }

    internal fun parseSearchHits(slug: String, payload: JSONObject): List<PluginSearchHit> {
        val arr = payload.optJSONArray("hits") ?: payload.optJSONArray("value") ?: payload.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    PluginSearchHit(
                        id = obj.optString("id").ifBlank { "${slug}_hit_$i" },
                        pluginSlug = slug,
                        title = title,
                        subtitle = obj.optString("subtitle").ifBlank { null },
                        imageUrl = obj.optString("imageUrl").ifBlank { obj.optString("image_url") }.ifBlank { null },
                        deepLink = obj.optString("deepLink").ifBlank { obj.optString("deep_link") }.ifBlank { null },
                        kind = obj.optString("kind").ifBlank { "item" },
                        score = obj.optDouble("score", 0.5),
                    ),
                )
            }
        }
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
