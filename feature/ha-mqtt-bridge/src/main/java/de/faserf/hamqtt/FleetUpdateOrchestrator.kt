// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.MqttClientManager
import de.faserf.hamqtt.updates.AndroidSystemUpdateProvider
import de.faserf.hamqtt.updates.AppsUpdateProvider
import de.faserf.hamqtt.updates.HomeAssistantNativeUpdateProvider
import de.faserf.hamqtt.updates.HomeAssistantUpdaterOptions
import de.faserf.hamqtt.updates.LauncherOtaUpdateProvider
import de.faserf.hamqtt.updates.LauncherPluginsUpdateProvider
import de.faserf.hamqtt.updates.MorpheUpdateProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.FleetUpdateSnapshot
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HomeAssistantUpdateProvider
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateCheckContext
import de.faserf.updater.UpdateEngine
import de.faserf.updater.UpdateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Centralized fleet-wide update orchestrator powered by repo-template's modular [UpdateEngine]
 * with 6 native `update-source-*` providers plus sandboxed JS plugin support and strict HA loop guards.
 */
class FleetUpdateOrchestrator(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val mqtt: MqttClientManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val http = BridgeHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val isTvDevice: Boolean
        get() = context.packageManager.hasSystemFeature("android.software.leanback")

    private val engine = UpdateEngine(scope)
    private val morpheSource by lazy { MorphePortalSource(http) }
    private val sysUpdater by lazy { SystemAndPlayUpdater(context, configStore, adb, http) { engine.upsertItem(it) } }
    private val apkInstaller by lazy {
        FleetApkInstaller(context, configStore, adb, http) {
            engine.upsertItem(it)
            publishLocalSnapshot()
        }
    }
    private val checkers by lazy {
        val ver = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0" }.getOrDefault("0.0.0")
        FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = UpdateRepository(UpdateCacheStore(context), http, context.packageName, ver),
            forgejoSource = ForgejoReleaseSource(http),
            morpheSource = morpheSource,
            storeSource = HybridStoreSource(http),
            isTvDevice = isTvDevice,
        )
    }

    val haClient by lazy { HaFleetUpdateClient(configStore, http) }

    private val remoteSnapshots = ConcurrentHashMap<String, FleetUpdateSnapshot>()
    private val _morpheLastRun = MutableStateFlow<MorpheBuildRunStatus?>(null)
    val morpheLastRun: StateFlow<MorpheBuildRunStatus?> = _morpheLastRun.asStateFlow()

    var haOptionsProvider: () -> HomeAssistantUpdaterOptions = { HomeAssistantUpdaterOptions() }

    val allItems: StateFlow<List<ManagedUpdateItem>> get() = engine.allItems
    val categories: StateFlow<List<UpdateCategoryMeta>> get() = engine.categories
    val isChecking: StateFlow<Boolean> get() = engine.isChecking

    var onLocalItemChanged: ((ManagedUpdateItem) -> Unit)?
        get() = engine.onItemChanged
        set(value) { engine.onItemChanged = value }

    init {
        engine.registerProvider(LauncherOtaUpdateProvider(checkers, apkInstaller))
        engine.registerProvider(AndroidSystemUpdateProvider(sysUpdater))
        engine.registerProvider(LauncherPluginsUpdateProvider(sysUpdater))
        engine.registerProvider(AppsUpdateProvider(configStore, checkers, apkInstaller) { installedAppSummaries() })
        engine.registerProvider(
            MorpheUpdateProvider(
                configStore = configStore,
                checkers = checkers,
                morpheSource = morpheSource,
                apkInstaller = apkInstaller,
                installedAppsProvider = { installedAppSummaries() },
                onRunStatus = { _morpheLastRun.value = it },
            ),
        )
        engine.registerProvider(
            HomeAssistantNativeUpdateProvider.create(
                configStore = configStore,
                http = http,
                excludedDeviceIdsProvider = { remoteSnapshots.keys + configStore.current.deviceId },
                optionsProvider = { haOptionsProvider() },
            ),
        )
    }

    /** Registers any external/sandboxed JS [LauncherPlugin] declaring the `update_source` facet. */
    fun registerPlugin(plugin: LauncherPlugin, enabled: Boolean = true): Boolean =
        engine.registerPluginProvider(plugin, enabled = enabled)

    fun setProviderEnabled(providerId: String, enabled: Boolean) =
        engine.setProviderEnabled(providerId, enabled)

    /** Loop-safe snapshot of local non-HA update items for Companion/MQTT/HA export. */
    fun localItemsSnapshot(): List<ManagedUpdateItem> = engine.exportableItemsSnapshot()

    fun installedAppSummaries(): List<InstalledAppSummary> = runCatching {
        val pm = context.packageManager
        pm.getInstalledPackages(0).mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            val vCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            InstalledAppSummary(info.packageName, pm.getApplicationLabel(appInfo).toString(), info.versionName.orEmpty(), vCode)
        }
    }.getOrDefault(emptyList())

    fun registerMqttSync() {
        val cfg = configStore.current
        val prefix = cfg.topicPrefix
        mqtt.registerHandler("$prefix/+/updates/snapshot") { topic, payload ->
            val senderId = topic.split('/').getOrNull(1) ?: return@registerHandler
            if (senderId == configStore.current.deviceId) return@registerHandler
            runCatching {
                val snap = FleetUpdateSnapshot.fromJson(JSONObject(payload))
                remoteSnapshots[snap.deviceId] = snap
                snap.morpheLastRun?.let { if (_morpheLastRun.value == null) _morpheLastRun.value = it }
                engine.setExternalItems("mqtt:${snap.deviceId}", snap.items.filterNot { it.isHomeAssistantOrigin() })
            }
        }
        mqtt.registerHandler("$prefix/fleet/updates/custom_sources") { _, payload ->
            val decoded = CustomUpdateSource.decodeList(payload)
            if (decoded.isNotEmpty() || payload.trim() == "[]") {
                configStore.update { it.copy(customUpdateSourcesJson = CustomUpdateSource.encodeList(decoded)) }
            }
        }
        mqtt.registerHandler("$prefix/${cfg.deviceId}/update/+/cmd") { topic, payload ->
            val targetId = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            val cmd = runCatching { JSONObject(payload).optString("action", payload) }.getOrDefault(payload).uppercase()
            scope.launch {
                when (cmd) {
                    "CHECK", "CHECK_ALL" -> checkAll()
                    "MORPHE_REBUILD" -> triggerMorpheRebuild()
                    "UPDATE_ALL" -> localItemsSnapshot().filter { it.isDetected() && it.hasUpdate }.forEach { runUpdate(it) }
                    "INSTALL", "UPDATE" -> localItemsSnapshot().firstOrNull { it.id == targetId }?.let { runUpdate(it) }
                    else -> Unit
                }
            }
        }
    }

    suspend fun checkAll(): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val ctx = UpdateCheckContext(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            devicePlatform = if (isTvDevice) "android-tv" else "android",
            channel = UpdateChannel.fromWire(cfg.updateChannel),
            force = true,
            excludedDeviceIds = remoteSnapshots.keys + cfg.deviceId,
        )
        val items = engine.checkAll(ctx)
        publishLocalSnapshot()
        items
    }

    suspend fun runUpdate(item: ManagedUpdateItem, backup: Boolean? = null, version: String? = null) {
        val cfg = configStore.current
        if (!item.isHomeAssistantOrigin() && item.deviceId != cfg.deviceId) {
            mqtt.publish(
                "${cfg.topicPrefix}/${item.deviceId}/update/${item.id}/cmd",
                JSONObject().put("action", "INSTALL").toString(),
            )
            return
        }
        engine.install(item, backup = backup, version = version)
    }

    suspend fun skipItem(item: ManagedUpdateItem) { engine.skip(item) }
    suspend fun clearSkipItem(item: ManagedUpdateItem) { engine.clearSkip(item) }
    suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? = engine.refreshItem(item)
    suspend fun loadReleaseNotes(item: ManagedUpdateItem): String? = engine.fetchReleaseNotes(item)

    suspend fun triggerMorpheRebuild() {
        engine.executeProviderAction("update-source-morphe", "rebuild")
    }

    fun addAndSyncCustomSource(source: CustomUpdateSource) {
        val cur = CustomUpdateSource.decodeList(configStore.current.customUpdateSourcesJson)
        val encoded = CustomUpdateSource.encodeList(cur.filterNot { it.id == source.id } + source)
        configStore.update { it.copy(customUpdateSourcesJson = encoded) }
        mqtt.publish("${configStore.current.topicPrefix}/fleet/updates/custom_sources", encoded, retained = true)
    }

    private fun publishLocalSnapshot() {
        val cfg = configStore.current
        val exportable = localItemsSnapshot().filterNot {
            it.providerId == HomeAssistantUpdateProvider.PROVIDER_ID || it.isHomeAssistantOrigin()
        }
        val snap = FleetUpdateSnapshot(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            devicePlatform = if (isTvDevice) "android-tv" else "android",
            updatedAtMs = System.currentTimeMillis(),
            items = exportable,
            morpheLastRun = _morpheLastRun.value,
        )
        mqtt.publish("${cfg.topicPrefix}/${cfg.deviceId}/updates/snapshot", snap.toJson().toString(), retained = true)
    }
}
