// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.MqttClientManager
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.FleetUpdateSnapshot
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdateCategory
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateRepository
import de.faserf.updater.UpdateTargetKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Centralized fleet-wide update orchestrator coordinating local checks, MQTT sync
 * across sibling Launchers, HA `update.*` entities, and remote update commands.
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

    private val morpheSource by lazy { MorphePortalSource(http) }
    private val sysUpdater by lazy { SystemAndPlayUpdater(context, configStore, adb, http) { upsertLocal(it) } }
    private val apkInstaller by lazy { FleetApkInstaller(context, configStore, adb, http) { upsertLocal(it); publishLocalSnapshot() } }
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

    private val localItems = ConcurrentHashMap<String, ManagedUpdateItem>()
    private val remoteSnapshots = ConcurrentHashMap<String, FleetUpdateSnapshot>()
    private var haItems: List<ManagedUpdateItem> = emptyList()

    private val _allItems = MutableStateFlow<List<ManagedUpdateItem>>(emptyList())
    val allItems: StateFlow<List<ManagedUpdateItem>> = _allItems.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _morpheLastRun = MutableStateFlow<MorpheBuildRunStatus?>(null)
    val morpheLastRun: StateFlow<MorpheBuildRunStatus?> = _morpheLastRun.asStateFlow()

    var onLocalItemChanged: ((ManagedUpdateItem) -> Unit)? = null

    fun localItemsSnapshot(): List<ManagedUpdateItem> = localItems.values.toList()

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
                emitCombined()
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
                    "UPDATE_ALL" -> localItems.values.filter { it.isDetected() && it.hasUpdate }.forEach { runUpdate(it) }
                    "INSTALL", "UPDATE" -> localItems[targetId]?.let { runUpdate(it) }
                    else -> Unit
                }
            }
        }
    }

    suspend fun checkAll(): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        if (_isChecking.value) return@withContext _allItems.value
        _isChecking.value = true
        try {
            val installed = installedAppSummaries()
            val byPkg = installed.associateBy { it.packageName }
            val channel = UpdateChannel.fromWire(configStore.current.updateChannel)

            upsertLocal(sysUpdater.checkSystemOs())
            upsertLocal(sysUpdater.checkPlaySystem())
            upsertLocal(sysUpdater.checkPlayStoreApp())
            upsertLocal(sysUpdater.checkPlayStoreApps())
            upsertLocal(sysUpdater.checkLauncherPlugins())

            for (spec in BuiltInUpdateCatalog.specs) {
                runCatching {
                    when (spec.id) {
                        BuiltInUpdateCatalog.ID_SYSTEM_OS,
                        BuiltInUpdateCatalog.ID_PLAY_SYSTEM,
                        BuiltInUpdateCatalog.ID_PLAY_STORE_APP,
                        BuiltInUpdateCatalog.ID_PLAY_STORE_APPS,
                        BuiltInUpdateCatalog.ID_LAUNCHER_PLUGINS,
                        -> return@runCatching
                        BuiltInUpdateCatalog.ID_LAUNCHER -> upsertLocal(checkers.checkLauncherSelf(channel))
                        BuiltInUpdateCatalog.ID_EDEN -> upsertLocal(checkers.checkForgejoSpec(spec, byPkg, channel))
                        BuiltInUpdateCatalog.ID_ANTIGRAVITY -> upsertLocal(checkers.checkStoreSpec(spec, byPkg))
                        else -> upsertLocal(checkers.checkGitHubSpec(spec, byPkg, channel))
                    }
                }.onFailure { err ->
                    FaserfLogger.w(TAG, "Update check failed for ${spec.id}: ${err.message}", err)
                }
            }

            runCatching {
                val (morpheItems, run) = checkers.checkMorphe(byPkg)
                morpheItems.forEach { upsertLocal(it) }
                if (run != null) _morpheLastRun.value = run
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Morphe update check failed: ${err.message}", err)
            }

            CustomUpdateSource.decodeList(configStore.current.customUpdateSourcesJson).forEach { src ->
                runCatching { upsertLocal(checkers.checkCustom(src, installed, channel)) }
                    .onFailure { err -> FaserfLogger.w(TAG, "Custom update check failed for ${src.id}: ${err.message}", err) }
            }

            haItems = haClient.fetchUpdateEntities(excludedDeviceIds = remoteSnapshots.keys + configStore.current.deviceId)
            emitCombined()
            publishLocalSnapshot()
            _allItems.value
        } finally {
            _isChecking.value = false
        }
    }

    suspend fun runUpdate(item: ManagedUpdateItem) {
        val cfg = configStore.current
        if (item.category == UpdateCategory.FLEET_HA) {
            haClient.callUpdateService("install", item.id)
            return
        }
        if (item.deviceId != cfg.deviceId) {
            mqtt.publish(
                "${cfg.topicPrefix}/${item.deviceId}/update/${item.id}/cmd",
                JSONObject().put("action", "INSTALL").toString(),
            )
            return
        }
        when (item.kind) {
            UpdateTargetKind.SYSTEM_OS -> sysUpdater.triggerSystemOsUpdate(item)
            UpdateTargetKind.PLAY_SYSTEM -> sysUpdater.triggerPlaySystemUpdate(item)
            UpdateTargetKind.PLAY_STORE_APP -> sysUpdater.triggerPlayStoreSelfUpdate(item)
            UpdateTargetKind.PLAY_STORE_APPS -> sysUpdater.triggerPlayStoreUpdateAll(item)
            UpdateTargetKind.LAUNCHER_PLUGINS -> sysUpdater.triggerLauncherPluginsUpdate(item)
            else -> if (item.downloadUrl.isNotBlank()) apkInstaller.downloadAndInstall(item)
        }
    }

    suspend fun triggerMorpheRebuild() {
        val cfg = configStore.current
        if (!cfg.morpheConfigured) return
        morpheSource.triggerRebuild(cfg.morphePortalUrl, cfg.morphePortalToken, forceFullRebuild = false, skipDeploy = true)
        morpheSource.fetchBuildRuns(cfg.morphePortalUrl, cfg.morphePortalToken).getOrNull()?.firstOrNull()?.let {
            _morpheLastRun.value = it
        }
    }

    fun addAndSyncCustomSource(source: CustomUpdateSource) {
        val cur = CustomUpdateSource.decodeList(configStore.current.customUpdateSourcesJson)
        val encoded = CustomUpdateSource.encodeList(cur.filterNot { it.id == source.id } + source)
        configStore.update { it.copy(customUpdateSourcesJson = encoded) }
        mqtt.publish("${configStore.current.topicPrefix}/fleet/updates/custom_sources", encoded, retained = true)
    }

    private fun upsertLocal(item: ManagedUpdateItem) {
        localItems[item.id] = item
        emitCombined()
        onLocalItemChanged?.invoke(item)
    }

    private fun emitCombined() {
        _allItems.value = localItems.values.toList() + remoteSnapshots.values.flatMap { it.items } + haItems
    }

    private fun publishLocalSnapshot() {
        val cfg = configStore.current
        val snap = FleetUpdateSnapshot(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            devicePlatform = if (isTvDevice) "android-tv" else "android",
            updatedAtMs = System.currentTimeMillis(),
            items = localItems.values.toList(),
            morpheLastRun = _morpheLastRun.value,
        )
        mqtt.publish("${cfg.topicPrefix}/${cfg.deviceId}/updates/snapshot", snap.toJson().toString(), retained = true)
    }

    private companion object {
        const val TAG = "FleetUpdateOrchestrator"
    }
}
