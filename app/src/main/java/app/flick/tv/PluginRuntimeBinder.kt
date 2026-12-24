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
        ecosystem.pluginStoreController.registry.get(slug)?.manifest?.copy(builtin = true, removable = false)
            ?: fallback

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

    fun bindAll() {
        if (!bound.compareAndSet(false, true)) return
        val store = ecosystem.pluginStoreController
        try {
            // Ensure all 9 built-in plugins are uniformly tracked & migrated in PluginStoreController.
            val coreBuiltins = listOf(
                BuiltinPluginConfigBridge.SLUG_MEDIA_HUB to "Media Hub",
                BuiltinPluginConfigBridge.SLUG_JELLYFIN to "Jellyfin & Emby",
                BuiltinPluginConfigBridge.SLUG_SEERR to "Seerr",
                BuiltinPluginConfigBridge.SLUG_HOME_ASSISTANT to "Home Assistant",
                BuiltinPluginConfigBridge.SLUG_ANTIGRAVITY to "Antigravity Agents",
            )
            coreBuiltins.forEach { (slug, name) ->
                if (store.registry.get(slug) == null) {
                    val m = PluginManifest(slug = slug, name = name, version = "1.0.0", builtin = true, removable = false, engine = "native:$slug")
                    val builtin = BuiltinPluginConfigBridge.createBuiltinPlugin(m, store.configStore) { ecosystem.configStore.current }
                    BuiltinPluginConfigBridge.migrateFromRuntimeConfig(m, store.configStore, ecosystem.configStore.current)
                    store.registry.register(builtin)
                }
            }
            listOf(streamingHubPlugin, messagingHubPlugin, appStorePlugin, googleHomePlugin).forEach { native ->
                BuiltinPluginConfigBridge.migrateFromRuntimeConfig(native.manifest.copy(builtin = true, removable = false), store.configStore, ecosystem.configStore.current)
                store.registry.register(native)
            }
            runCatching { store.loadInstalledThirdPartyPlugins() }
                .onFailure { FaserfLogger.w(TAG, "Failed loading persisted third-party plugins", it) }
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
            FaserfLogger.i(TAG, "Bound all 9 native built-in plugins to PluginStoreController")
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed binding native built-in plugins", e)
        }
    }

    suspend fun refreshShelves(): List<PluginShelf> {
        bindAll()
        val store = ecosystem.pluginStoreController
        val collected = store.registry.list().flatMap { plugin ->
            if (!store.configStore.load(plugin.manifest).enabled) return@flatMap emptyList()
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
        val store = ecosystem.pluginStoreController
        return store.registry.list().flatMap { plugin ->
            if (!store.configStore.load(plugin.manifest).enabled) return@flatMap emptyList()
            runCatching { plugin.search(clean) }
                .onFailure { FaserfLogger.w(TAG, "Failed searching plugin '${plugin.manifest.slug}'", it) }
                .getOrDefault(emptyList())
        }.sortedByDescending { it.score }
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
