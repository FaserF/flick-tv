// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import de.faserf.appstore.AppStorePlugin
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.googlehome.AndroidGoogleHomeSdkDriver
import de.faserf.googlehome.GeminiForHomeController
import de.faserf.googlehome.GeminiLlmConfig
import de.faserf.googlehome.GoogleHomePlugin
import de.faserf.googlehome.GoogleHomeRelayDriver
import de.faserf.googlehome.GoogleHomeSdkDriverFactory
import de.faserf.messaginghub.MessagingHubOptions
import de.faserf.messaginghub.MessagingHubPlugin
import de.faserf.messaginghub.MessagingRelayDriver
import de.faserf.messaginghub.OsMessagingDriver
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.pluginstore.BuiltinPluginConfigBridge
import de.faserf.pluginstore.BuiltinPluginConfigMappings
import de.faserf.streaminghub.StreamingHubController
import de.faserf.streaminghub.StreamingHubPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Constructs, binds, and manages all 9 native built-in plugins (`media-hub`, `jellyfin`,
 * `seerr`, `homeassistant`, `antigravity`, `streaming-hub`, `messaging-hub`, `app-store`,
 * `google-home`) against [PluginStoreController], plus reactive relay sync.
 */
internal class PluginRuntimeBinder(
    private val context: Context,
    private val ecosystem: FaserfEcosystemHost,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bound = AtomicBoolean(false)
    private val _shelves = MutableStateFlow<List<PluginShelf>>(emptyList())
    val shelves: StateFlow<List<PluginShelf>> = _shelves.asStateFlow()

    @Volatile
    var isKidsProfileProvider: () -> Boolean = { false }

    val isTv: Boolean
        get() = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecosystem.configStore.current.formFactorOverride)

    private fun manifestOrDefault(slug: String, fallback: PluginManifest): PluginManifest =
        ecosystem.pluginStoreController.registry.get(slug)?.manifest?.let(BuiltinPluginConfigBridge::normalizeOfficialManifest)
            ?: BuiltinPluginConfigBridge.normalizeOfficialManifest(fallback)

    val streamingHubController: StreamingHubController by lazy {
        StreamingHubController(
            context = context,
            configProvider = {
                val manifest = manifestOrDefault(
                    BuiltinPluginConfigBridge.SLUG_STREAMING_HUB,
                    PluginManifest(
                        slug = BuiltinPluginConfigBridge.SLUG_STREAMING_HUB,
                        name = "Streaming Hub",
                        version = "1.0.0",
                        builtin = true,
                        removable = false,
                        engine = "native:streaming-hub",
                    ),
                )
                StreamingHubPlugin.buildConfigFromStore(
                    manifest = manifest,
                    configStore = ecosystem.pluginStoreController.configStore,
                    runtime = ecosystem.configStore.current,
                )
            },
        )
    }

    val streamingHubPlugin: StreamingHubPlugin by lazy {
        val manifest = manifestOrDefault(
            BuiltinPluginConfigBridge.SLUG_STREAMING_HUB,
            PluginManifest(
                slug = BuiltinPluginConfigBridge.SLUG_STREAMING_HUB,
                name = "Streaming Hub",
                version = "1.0.0",
                builtin = true,
                removable = false,
                engine = "native:streaming-hub",
            ),
        )
        StreamingHubPlugin(
            manifest = manifest,
            configStore = ecosystem.pluginStoreController.configStore,
            controllerProvider = { streamingHubController },
            launcherContext = context,
            isTvProvider = { isTv },
        )
    }

    val messagingOsDriver: OsMessagingDriver by lazy { OsMessagingDriver(context = context) }

    private fun currentMessagingOptions(): MessagingHubOptions {
        val store = ecosystem.pluginStoreController.configStore
        val manifest = manifestOrDefault(BuiltinPluginConfigBridge.SLUG_MESSAGING_HUB, MessagingHubPlugin.defaultManifest())
        val stored = store.load(manifest)
        val merged = stored.options.toMutableMap()
        merged["enabled"] = stored.enabled && ecosystem.configStore.current.messagingHubEnabled
        merged["tv_privacy_mode"] = ecosystem.configStore.current.messagingTvPrivacyMode
        return MessagingHubOptions.fromMap(
            options = merged,
            isKidsProfileActive = isKidsProfileProvider(),
            isTvDevice = isTv,
        )
    }

    val messagingRelayDriver: MessagingRelayDriver by lazy {
        MessagingRelayDriver(
            localDeviceId = ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "tv" else "phone" },
            policyProvider = { currentMessagingOptions().toPrivacyPolicy() },
            localCommandDelegate = messagingOsDriver,
        )
    }

    val messagingHubPlugin: MessagingHubPlugin by lazy {
        MessagingHubPlugin(
            manifest = manifestOrDefault(BuiltinPluginConfigBridge.SLUG_MESSAGING_HUB, MessagingHubPlugin.defaultManifest()),
            optionsProvider = ::currentMessagingOptions,
            osDriver = messagingOsDriver,
            relayDriver = messagingRelayDriver,
        )
    }

    val appStorePlugin: AppStorePlugin by lazy {
        AppStorePlugin(
            manifest = manifestOrDefault(BuiltinPluginConfigBridge.SLUG_APP_STORE, AppStorePlugin.defaultManifest()),
            configStore = ecosystem.pluginStoreController.configStore,
            context = context,
            platform = if (isTv) de.faserf.appstore.StorePlatform.ANDROID_TV else de.faserf.appstore.StorePlatform.ANDROID_PHONE,
            deviceIdProvider = { ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "tv" else "phone" } },
        )
    }

    private val haFallbackAdapter: GoogleHomeHaFallback by lazy {
        GoogleHomeHaFallback(
            configProvider = { ecosystem.configStore.current },
            entitiesProvider = { ecosystem.haLiveRepo.state.first().entities },
            fallbackToggle = { entityId -> ecosystem.haLiveRepo.toggle(entityId) },
        )
    }

    val googleHomeSdkDriver: AndroidGoogleHomeSdkDriver by lazy {
        val oauthId = ecosystem.pluginStoreController.configStore
            .getSecret(BuiltinPluginConfigBridge.SLUG_GOOGLE_HOME, "google_oauth_client_id").orEmpty()
        GoogleHomeSdkDriverFactory.create(context, oauthId)
    }

    val googleHomeRelayDriver: GoogleHomeRelayDriver by lazy {
        GoogleHomeRelayDriver(
            isRelayHost = !isTv,
            deviceId = ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "tv" else "phone" },
            localDriver = googleHomeSdkDriver,
            haFallback = haFallbackAdapter,
        )
    }

    val geminiForHomeController: GeminiForHomeController by lazy {
        GeminiForHomeController(
            driver = googleHomeRelayDriver,
            llmConfigProvider = {
                val cfg = ecosystem.configStore.current
                val pluginKey = ecosystem.pluginStoreController.configStore
                    .getSecret(BuiltinPluginConfigBridge.SLUG_GOOGLE_HOME, "gemini_llm_api_key").orEmpty()
                when {
                    pluginKey.isNotBlank() && cfg.omniRouteUrl.isNotBlank() -> GeminiLlmConfig(
                        endpointUrl = cfg.omniRouteUrl,
                        apiKey = pluginKey,
                        model = cfg.omniRouteModel.ifBlank { "auto/fast" },
                    )
                    cfg.omniRouteFallbackEnabled && cfg.omniRouteUrl.isNotBlank() && cfg.omniRouteApiKey.isNotBlank() ->
                        GeminiLlmConfig(
                            endpointUrl = cfg.omniRouteUrl,
                            apiKey = cfg.omniRouteApiKey,
                            model = cfg.omniRouteModel.ifBlank { "auto/fast" },
                        )
                    else -> GeminiLlmConfig()
                }
            },
        )
    }

    val googleHomePlugin: GoogleHomePlugin by lazy {
        GoogleHomePlugin(
            driver = googleHomeRelayDriver,
            controller = geminiForHomeController,
            manifest = manifestOrDefault(BuiltinPluginConfigBridge.SLUG_GOOGLE_HOME, GoogleHomePlugin.defaultManifest()),
        )
    }

    private fun nexScoreManifest(): PluginManifest = BuiltinPluginConfigBridge.normalizeOfficialManifest(
        PluginManifest(
            slug = BuiltinPluginConfigMappings.SLUG_NEXSCORE,
            name = "NexScore",
            version = "1.0.0",
            builtin = true,
            removable = true,
            defaultEnabled = false,
            engine = "native:nexscore",
        ),
    )

    private fun readNexScoreOptions(): de.faserf.nexscoreui.NexScorePluginOptions {
        val opts = ecosystem.pluginStoreController.configStore.load(nexScoreManifest()).options
        return de.faserf.nexscoreui.NexScorePluginOptions.fromMap(
            opts = opts,
            fallbackHubUrl = ecosystem.configStore.current.mediaHubUrl,
        )
    }

    val nexScoreController: de.faserf.nexscoreui.NexScoreController by lazy {
        de.faserf.nexscoreui.NexScoreController(
            storageFile = java.io.File(context.filesDir, "nexscore_backup.json"),
            isPluginEnabledProvider = { isPluginActive(BuiltinPluginConfigMappings.SLUG_NEXSCORE) },
            hubWsUrlProvider = { readNexScoreOptions().hubWsUrl },
            optionsProvider = ::readNexScoreOptions,
            hubAuthTokenProvider = { ecosystem.configStore.current.mediaHubToken },
        )
    }

    private val nexScoreHomeShelfPlugin: de.faserf.plugin.LauncherPlugin by lazy {
        val resolvedManifest = nexScoreManifest()
        object : de.faserf.plugin.LauncherPlugin {
            override val manifest: PluginManifest = resolvedManifest
            override suspend fun checkHealth(): de.faserf.plugin.PluginHealthReport {
                val active = isPluginActive(manifest.slug)
                return de.faserf.plugin.PluginHealthReport(
                    slug = manifest.slug,
                    status = if (active) de.faserf.plugin.PluginHealthStatus.HEALTHY else de.faserf.plugin.PluginHealthStatus.DISABLED,
                    message = if (active) "NexScore ready" else "NexScore disabled",
                )
            }

            override suspend fun homeShelves(): List<PluginShelf> {
                if (!isPluginActive(manifest.slug)) return emptyList()
                val st = nexScoreController.state.value
                val resume = st.activeSave?.let { save ->
                    de.faserf.plugin.PluginShelfItem(
                        id = "nexscore_resume",
                        title = "Resume ${save.title}",
                        subtitle = save.summary.ifBlank { "Continue active game" },
                        deepLink = "faserf-app://nexscore?game=${save.gameId}",
                        badge = "ACTIVE",
                        aspectRatio = 16.0 / 9.0,
                    )
                }
                val primaryPlayer = st.players.firstOrNull { !it.isDeleted }
                val profile = primaryPlayer?.let { st.gamificationProfiles[it.id] }
                val rankSubtitle = if (st.pluginOptions.gamificationEnabled && profile != null) {
                    "Lvl ${profile.level} · ${profile.totalXp} XP"
                } else {
                    "Scoreboards & AI tables"
                }
                val items = listOfNotNull(
                    resume,
                    de.faserf.plugin.PluginShelfItem(
                        id = "nexscore_quick_play",
                        title = "Quick Play NexScore",
                        subtitle = "22 games, decks & Sudoku",
                        deepLink = "faserf-app://nexscore",
                        badge = "PLAY",
                        aspectRatio = 16.0 / 9.0,
                    ),
                    de.faserf.plugin.PluginShelfItem(
                        id = "nexscore_career",
                        title = "Career Rank",
                        subtitle = rankSubtitle,
                        deepLink = "faserf-app://nexscore?game=career",
                        badge = if (profile != null && st.pluginOptions.gamificationEnabled) "LVL ${profile.level}" else "RANK",
                        aspectRatio = 16.0 / 9.0,
                    ),
                )
                return listOf(PluginShelf(id = "nexscore:home", title = "NexScore", items = items))
            }
        }
    }

    fun isPluginActive(slug: String): Boolean {
        val store = ecosystem.pluginStoreController
        val clean = slug.trim().lowercase()
        if (clean == BuiltinPluginConfigBridge.SLUG_APP_STORE || clean == "settings") return true
        val plugin = store.registry.get(clean) ?: return true
        return store.configStore.isEffectivelyActive(plugin.manifest, store.currentPlatform)
    }

    fun bindProviderBridge() {
        val kernel = ecosystem.pluginStoreController.kernel
        de.faserf.common.minios.MiniOsProviderBridge.bind(
            isPluginActive = ::isPluginActive,
            mediaCatalogs = kernel::mediaCatalogs,
            audioSources = kernel::audioSources,
            smartHomeInterfaces = kernel::smartHomeInterfaces,
            connectorInterfaces = kernel::connectorInterfaces,
            automationProviders = kernel::automationProviders,
        )
    }

    fun onCatalogBootstrapped() {
        val store = ecosystem.pluginStoreController
        listOf(streamingHubPlugin, messagingHubPlugin, appStorePlugin, googleHomePlugin, nexScoreHomeShelfPlugin).forEach { native ->
            BuiltinPluginConfigBridge.migrateFromRuntimeConfig(native.manifest, store.configStore, ecosystem.configStore.current)
            store.registry.register(native)
        }
        store.kernel.boot()
        bindProviderBridge()
        store.refreshPluginCards()
    }

    fun bindAll() {
        if (!bound.compareAndSet(false, true)) return
        val store = ecosystem.pluginStoreController
        try {
            // Ensure all 38 official plugins are registered in MiniOsKernel.
            BuiltinPluginConfigMappings.ALL_OFFICIAL_PLUGINS.forEach { entry ->
                if (store.registry.get(entry.slug) == null) {
                    val m = BuiltinPluginConfigMappings.fallbackManifest(entry)
                    val plugin = if (entry.slug == BuiltinPluginConfigBridge.SLUG_PWA_APPS) {
                        BuiltinPluginConfigBridge.createPwaLauncherPlugin(m)
                    } else {
                        BuiltinPluginConfigBridge.createBuiltinPlugin(m, store.configStore) { ecosystem.configStore.current }
                    }
                    BuiltinPluginConfigBridge.migrateFromRuntimeConfig(m, store.configStore, ecosystem.configStore.current)
                    store.registry.register(plugin)
                }
            }
            listOf(streamingHubPlugin, messagingHubPlugin, appStorePlugin, googleHomePlugin, nexScoreHomeShelfPlugin).forEach { native ->
                BuiltinPluginConfigBridge.migrateFromRuntimeConfig(
                    BuiltinPluginConfigBridge.normalizeOfficialManifest(native.manifest),
                    store.configStore,
                    ecosystem.configStore.current,
                )
                store.registry.register(native)
            }
            runCatching { store.loadInstalledThirdPartyPlugins() }
                .onFailure { FaserfLogger.w(TAG, "Failed loading persisted third-party plugins", it) }
            store.kernel.boot()
            bindProviderBridge()
            store.refreshPluginCards()
            messagingRelayDriver.start()
            googleHomeRelayDriver.start()
            appStorePlugin.registerRelayHandler()
            if (!isTv) {
                scope.launch {
                    messagingOsDriver.threadsFlow.collectLatest { threads ->
                        if (threads.isNotEmpty() && currentMessagingOptions().enabled) {
                            runCatching { messagingRelayDriver.publishInboxSync(threads) }
                                .onFailure { FaserfLogger.w(TAG, "Inbox sync publish failed", it) }
                        }
                    }
                }
            }
            scope.launch {
                runCatching { googleHomeRelayDriver.refreshStructures() }
                    .onFailure { FaserfLogger.w(TAG, "Initial Google Home refresh failed", it) }
            }
            FaserfLogger.i(TAG, "Bound ${store.registry.list().size} plugins to MiniOsKernel")
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed binding native built-in plugins", e)
        }
    }

    suspend fun refreshShelves(): List<PluginShelf> {
        bindAll()
        val store = ecosystem.pluginStoreController
        val collected = store.registry.activePlugins(store.configStore, store.currentPlatform).flatMap { plugin ->
            runCatching { plugin.homeShelves() }
                .onFailure { FaserfLogger.w(TAG, "Failed collecting shelves for '${plugin.manifest.slug}'", it) }
                .getOrDefault(emptyList())
        }
        _shelves.value = collected
        return collected
    }

    suspend fun searchAll(query: String): List<PluginSearchHit> {
        bindAll()
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val result = ecosystem.pluginStoreController.kernel.universalSearch(clean)
        result.errors.forEach { (slug, msg) ->
            FaserfLogger.w(TAG, "MiniOsKernel search error for '$slug': $msg")
        }
        return (result.hits + result.connectorHits).sortedByDescending { it.score }
    }

    fun messagingThreads(): List<de.faserf.messaginghub.core.ConversationThread> =
        messagingHubPlugin.currentThreads()

    fun isMessagingKidsBlocked(): Boolean {
        val opts = currentMessagingOptions()
        return opts.blockInKidsProfile && opts.isKidsProfileActive
    }

    private var syncListenerRegistered = false
    private var dnsMonitor: de.faserf.feature.privatedns.PrivateDnsAutoSwitchMonitor? = null

    fun triggerPluginSync() {
        val cfg = ecosystem.configStore.current
        if (!cfg.pluginAutoSyncEnabled || !cfg.mediaHubConfigured) return
        scope.launch {
            runCatching { ecosystem.pluginStoreController.syncWithMediaHub() }
                .onFailure { FaserfLogger.w(TAG, "Plugin sync failed", it) }
        }
    }

    fun startSyncAndMonitors() {
        bindAll()
        if (!syncListenerRegistered) {
            syncListenerRegistered = true
            de.faserf.hamqtt.PluginRelayRouter.registerPluginsSyncChangedListener {
                triggerPluginSync()
            }
        }
        if (dnsMonitor == null) {
            runCatching {
                val dnsCtrl = de.faserf.privatedns.PrivateDnsController.create(context.applicationContext)
                dnsMonitor = de.faserf.feature.privatedns.PrivateDnsAutoSwitchMonitor(
                    context = context.applicationContext,
                    controller = dnsCtrl,
                ).also { it.start() }
            }.onFailure { FaserfLogger.w(TAG, "PrivateDns auto-switch monitor init failed", it) }
        }
        triggerPluginSync()
    }

    private companion object {
        const val TAG = "PluginRuntimeBinder"
    }
}
