package de.faserf.hamqtt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.common.MutualDiscoveryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent foreground service publishing complete Home Assistant MQTT Auto-Discovery
 * for `notify`, `media_player`, `remote`, 4 actionable `update` entities, `select`,
 * `button`, `text`, `sensor`, and `binary_sensor`. Replaces HA `androidtv` + `androidtv_remote`.
 */
class HaMqttBridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var configStore: EcosystemConfigStore
    private lateinit var mqtt: MqttClientManager
    private lateinit var discovery: MutualDiscoveryClient
    private lateinit var adb: LoopbackAdbClient
    private lateinit var dualNotify: DualNotificationEngine
    private lateinit var synergyBus: CrossDeviceSynergyBus
    private lateinit var updater: MultiTargetUpdateOrchestrator
    lateinit var fleetUpdater: FleetUpdateOrchestrator
        private set
    lateinit var remoteSettings: RemoteSettingsSyncBridge
        private set
    private lateinit var audio: AudioManager
    lateinit var companionServer: de.faserf.hamqtt.companion.TvCompanionServer
        private set
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var deviceEventReceiver: android.content.BroadcastReceiver? = null
    @Volatile private var cachedAppPackages: List<String> = emptyList()
    @Volatile private var cachedAppPackagesAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        if (!promoteForeground()) {
            stopSelf()
            return
        }
        instance = this
        configStore = EcosystemConfigStore(this)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        adb = LoopbackAdbClient(File(filesDir, "adb_keys"))
        mqtt = MqttClientManager(configStore, scope) { onMqttConnected() }
        discovery = MutualDiscoveryClient(this, configStore, mqtt)
        dualNotify = DualNotificationEngine(
            context = this,
            scope = scope,
            onActionCallback = { noticeId, actionId ->
                if (actionId == "resume_now") {
                    LauncherNotificationListenerService.sendTransportCommand(this, "play")
                }
                val cfg = configStore.current
                val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
                mqtt.publish("$base/notify/action", JSONObject().put("id", noticeId).put("action", actionId).toString())
            },
        )
        val isTv = packageManager.hasSystemFeature("android.software.leanback")
        synergyBus = CrossDeviceSynergyBus(
            configStore = configStore,
            mqtt = mqtt,
            scope = scope,
            isTvDevice = isTv,
            pauseLocalMedia = { LauncherNotificationListenerService.sendTransportCommand(this, "pause") },
            resumeLocalMedia = { LauncherNotificationListenerService.sendTransportCommand(this, "play") },
            dispatchHud = { payload -> dualNotify.dispatch(payload) },
            dismissHud = { id -> dualNotify.dismissById(id) },
            launchHandoff = { pkg, _ -> launchPackage(pkg) },
        )
        CrossDeviceSynergyBus.bindStatic(mqtt, configStore.current.topicPrefix, configStore.current.deviceId, configStore.current.deviceName)
        CallSynergyDetector.onCallEvent = { ev -> synergyBus.publishCallEvent(ev) }
        LauncherAccessibilityService.onInputFocusChanged = { focused, hint -> synergyBus.onLocalInputFocusChanged(focused, hint) }
        updater = MultiTargetUpdateOrchestrator(this, configStore, adb) { st ->
            val cfg = configStore.current
            val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
            mqtt.publish("$base/update/${st.target}/state", st.toJson().toString(), retained = true)
        }
        fleetUpdater = FleetUpdateOrchestrator(this, configStore, adb, mqtt, scope)
        remoteSettings = RemoteSettingsSyncBridge(
            configStore = configStore,
            mqtt = mqtt,
            onExportPhonePrefs = { RemoteSettingsSyncBridge.phonePrefsExporter?.invoke() },
            onApplyPhonePrefs = { RemoteSettingsSyncBridge.phonePrefsApplier?.invoke(it) },
        )

        registerMqttHandlers()
        val companionAuth = de.faserf.hamqtt.companion.CompanionAuthStore(this)
        val companionActions = de.faserf.hamqtt.companion.TvCompanionActions(this, configStore, adb, companionAuth)
        companionServer = de.faserf.hamqtt.companion.TvCompanionServer(this, scope, companionAuth, companionActions)
        de.faserf.hamqtt.companion.CompanionUpdateBridge.bind(
            context = this,
            scope = scope,
            server = companionServer,
            configStore = configStore,
            fleetUpdater = fleetUpdater,
            remoteSettings = remoteSettings,
            onConfigPatched = { registerMqttHandlers() },
        )
        companionServer.start()
        scope.launch { fleetUpdater.checkAll() }
        discovery.start()
        mqtt.start()
        AutomationRuntimeBridge.init(this, configStore, adb, mqtt, scope)
        registerSystemEventObservers()
        startTelemetryLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("config_patch_json")?.let { raw ->
            runCatching {
                configStore.applyJsonPatch(JSONObject(raw))
                registerMqttHandlers()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) instance = null
        CallSynergyDetector.onCallEvent = null
        LauncherAccessibilityService.onInputFocusChanged = null
        CrossDeviceSynergyBus.unbindStatic()
        unregisterSystemEventObservers()
        if (::companionServer.isInitialized) companionServer.stop()
        dualNotify.dismissOverlay()
        discovery.stop()
        mqtt.stop()
        adb.disconnect()
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteForeground(): Boolean {
        val mgr = getSystemService(NotificationManager::class.java)
            ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(CH_BRIDGE, "HA MQTT Bridge", NotificationManager.IMPORTANCE_LOW))
        }
        val notif: Notification = NotificationCompat.Builder(this, CH_BRIDGE)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Launcher MQTT Bridge")
            .setContentText("Connected to Home Assistant MQTT")
            .setOngoing(true)
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            true
        } catch (t: Throwable) {
            de.faserf.common.FaserfLogger.w("BridgeService", "startForeground deferred/denied on API ${Build.VERSION.SDK_INT}: ${t.message}", t)
            false
        }
    }

    private suspend fun onMqttConnected() {
        registerMqttHandlers()
        val cfg = configStore.current
        if (cfg.wolMac.isBlank() && cfg.localAdbEnabled) {
            val mac = adb.discoverMacAddress(cfg.localAdbHost, cfg.localAdbPort)
            if (mac.isNotBlank()) configStore.update { it.copy(wolMac = mac) }
        }
        publishDiscoveryPayloads()
        updater.checkAll()
        scope.launch { fleetUpdater.checkAll() }
        val platform = if (packageManager.hasSystemFeature("android.software.leanback")) "android-tv" else "android"
        remoteSettings.publishLocalSnapshot(platform)
        publishTelemetry()
    }

    private fun registerMqttHandlers() {
        val cfg = configStore.current
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val prefix = cfg.topicPrefix.trim('/').ifEmpty { "faserf" }
        mqtt.registerHandler("$base/notify/command") { _, payload ->
            runCatching { dualNotify.dispatch(JSONObject(payload)) }
        }
        mqtt.registerHandler("$prefix/broadcast/notify/command") { _, payload ->
            runCatching { dualNotify.dispatch(JSONObject(payload)) }
        }
        if (::synergyBus.isInitialized) {
            CrossDeviceSynergyBus.bindStatic(mqtt, prefix, cfg.deviceId, cfg.deviceName)
            synergyBus.registerMqttHandlers()
        }
        mqtt.registerHandler("$base/media_player/command") { _, payload ->
            scope.launch { handleMediaCommand(payload) }
        }
        mqtt.registerHandler("$base/remote/command") { _, payload ->
            scope.launch { handleRemoteCommand(payload) }
        }
        mqtt.registerHandler("$base/update/+/install") { topic, _ ->
            val target = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            scope.launch {
                when (target) {
                    "os" -> updater.installOsUpdate()
                    "launcher" -> updater.installLauncherUpdate()
                    "smarttube" -> updater.installSmartTubeUpdate()
                    "play_store" -> updater.installPlayStoreUpdates()
                }
            }
        }
        mqtt.registerHandler("$base/button/+/press") { topic, _ ->
            val key = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            scope.launch { handleButtonPress(key) }
        }
        mqtt.registerHandler("$base/text/home_banner/set") { _, payload ->
            sendBroadcast(Intent(ACTION_SET_BANNER).setPackage(packageName).putExtra("text", payload))
            mqtt.publish("$base/text/home_banner/state", payload, retained = true)
        }
        if (::fleetUpdater.isInitialized) fleetUpdater.registerMqttSync()
        if (::remoteSettings.isInitialized) remoteSettings.registerMqttHandlers()
    }

    private fun publishDiscoveryPayloads() {
        if (::companionServer.isInitialized && companionServer.nativeHaConnected) {
            return
        }
        val cfg = configStore.current
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val avail = HaMqttDiscovery.availabilityTopic(cfg.topicPrefix, cfg.deviceId)
        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0" }.getOrDefault("1.0.0")
        val dev = HaMqttDiscovery.deviceObject(
            cfg.deviceId, cfg.deviceName, Build.MANUFACTURER, Build.MODEL,
            "Android ${Build.VERSION.RELEASE} / Launcher $ver",
            cfg.wolMac.takeIf { it.isNotBlank() }, cfg.mediaHubUrl.takeIf { it.isNotBlank() },
        )

        fun pub(component: String, key: String, name: String, extra: JSONObject.() -> Unit) {
            val topic = HaMqttDiscovery.configTopic(component, "${cfg.deviceId}_$key", cfg.discoveryPrefix)
            val body = HaMqttDiscovery.entityConfig(cfg.deviceId, key, name, dev, avail, extra)
            mqtt.publish(topic, body.toString(), retained = true)
        }

        pub("notify", "notify", "TV Notification") {
            put("command_topic", "$base/notify/command")
        }
        pub("media_player", "media", "TV Media Player") {
            put("state_topic", "$base/media_player/state")
            put("command_topic", "$base/media_player/command")
            put("json_attributes_topic", "$base/media_player/attributes")
        }
        pub("remote", "remote", "TV Remote") {
            put("state_topic", "$base/remote/state")
            put("command_topic", "$base/remote/command")
        }
        listOf("os" to "Android TV OS Update", "launcher" to "Launcher Update", "smarttube" to "SmartTube Update", "play_store" to "Google Play Store Updates").forEach { (id, label) ->
            pub("update", "update_$id", label) {
                put("state_topic", "$base/update/$id/state"); put("command_topic", "$base/update/$id/install"); put("payload_install", "INSTALL")
            }
        }
        pub("text", "home_banner", "Home Screen Banner") {
            put("state_topic", "$base/text/home_banner/state")
            put("command_topic", "$base/text/home_banner/set")
        }
        listOf("check_updates" to "Check Updates", "screensaver" to "Start Screensaver", "backup" to "Backup Launcher", "restore" to "Restore Launcher").forEach { (k, lbl) ->
            pub("button", k, lbl) { put("command_topic", "$base/button/$k/press") }
        }
        pub("sensor", "foreground_app", "Foreground App") { put("state_topic", "$base/sensor/foreground_app/state") }
        pub("binary_sensor", "local_adb", "Local ADB Loopback") { put("state_topic", "$base/binary_sensor/local_adb/state") }
        pub("binary_sensor", "accessibility", "Accessibility Service") { put("state_topic", "$base/binary_sensor/accessibility/state") }
    }

    private suspend fun handleMediaCommand(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject().put("action", raw)
        when (val action = obj.optString("action").lowercase()) {
            "play", "pause", "stop", "next", "previous", "play_pause", "seek" ->
                LauncherNotificationListenerService.sendTransportCommand(this, action, obj.optLong("position_ms", 0L))
            "volume_up" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            "volume_down" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            "mute" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            "unmute" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            "volume_set" -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val target = (obj.optDouble("volume", 0.5).coerceIn(0.0, 1.0) * max).toInt()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
            "select_source" -> launchPackage(obj.optString("source"))
        }
        publishTelemetry()
    }

    private suspend fun handleRemoteCommand(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject().put("command", raw)
        val cfg = configStore.current
        when (val cmd = obj.optString("command").ifBlank { obj.optString("action") }.uppercase()) {
            "TURN_ON", "WAKE" -> adb.sendKeyEvent(KeyEvent.KEYCODE_WAKEUP, cfg.localAdbHost, cfg.localAdbPort)
            "TURN_OFF", "SLEEP" -> adb.sendKeyEvent(KeyEvent.KEYCODE_SLEEP, cfg.localAdbHost, cfg.localAdbPort)
            "DPAD_UP" -> adb.sendKeyEvent(KeyEvent.KEYCODE_DPAD_UP, cfg.localAdbHost, cfg.localAdbPort)
            "DPAD_DOWN" -> adb.sendKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN, cfg.localAdbHost, cfg.localAdbPort)
            "DPAD_LEFT" -> adb.sendKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, cfg.localAdbHost, cfg.localAdbPort)
            "DPAD_RIGHT" -> adb.sendKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, cfg.localAdbHost, cfg.localAdbPort)
            "DPAD_CENTER", "OK", "ENTER" -> adb.sendKeyEvent(KeyEvent.KEYCODE_DPAD_CENTER, cfg.localAdbHost, cfg.localAdbPort)
            "BACK" -> if (LauncherAccessibilityService.instance?.performGlobalKey("back") != true) adb.sendKeyEvent(KeyEvent.KEYCODE_BACK, cfg.localAdbHost, cfg.localAdbPort)
            "HOME" -> if (LauncherAccessibilityService.instance?.performGlobalKey("home") != true) adb.sendKeyEvent(KeyEvent.KEYCODE_HOME, cfg.localAdbHost, cfg.localAdbPort)
            "MENU" -> adb.sendKeyEvent(KeyEvent.KEYCODE_MENU, cfg.localAdbHost, cfg.localAdbPort)
            "INPUT_TEXT" -> {
                val txt = obj.optString("text")
                if (LauncherAccessibilityService.instance?.injectText(txt) != true) adb.inputText(txt, cfg.localAdbHost, cfg.localAdbPort)
            }
            "LAUNCH_APP" -> launchPackage(obj.optString("package"))
            "OPEN_URL" -> obj.optString("url").takeIf { it.startsWith("http") || it.startsWith("market://") }?.let { u ->
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            "SHELL" -> obj.optString("cmd").takeIf { it.isNotBlank() }?.let { adb.shell(it, cfg.localAdbHost, cfg.localAdbPort) }
            "KEYCODE" -> obj.optInt("keycode", -1).takeIf { it > 0 }?.let { adb.sendKeyEvent(it, cfg.localAdbHost, cfg.localAdbPort) }
        }
    }

    private suspend fun handleButtonPress(key: String) {
        when (key) {
            "check_updates" -> updater.checkAll()
            "screensaver" -> runCatching { startActivity(Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "backup" -> sendBroadcast(Intent(ACTION_BACKUP_REQUEST).setPackage(packageName))
            "restore" -> sendBroadcast(Intent(ACTION_RESTORE_REQUEST).setPackage(packageName))
        }
    }

    private fun launchPackage(pkg: String) {
        if (pkg.isBlank()) return
        val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        }
    }

    private fun currentForegroundPackage(): String {
        LauncherAccessibilityService.foregroundPackage.takeIf { it.isNotBlank() }?.let { return it }
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return ""
        val now = System.currentTimeMillis()
        return runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now)
                ?.maxByOrNull { it.lastTimeUsed }?.packageName.orEmpty()
        }.getOrDefault("")
    }

    private fun publishTelemetry() {
        val cfg = configStore.current
        if (!cfg.mqttConfigured) return
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val snap = LauncherNotificationListenerService.media.value
        val fg = currentForegroundPackage()
        val powerOn = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
        mqtt.publish("$base/media_player/state", if (!powerOn) "standby" else snap.state, retained = true)
        mqtt.publish("$base/remote/state", if (powerOn) "ON" else "OFF", retained = true)
        mqtt.publish("$base/sensor/foreground_app/state", fg.ifBlank { packageName }, retained = true)
        mqtt.publish("$base/binary_sensor/local_adb/state", if (adb.connected) "ON" else "OFF", retained = true)
        mqtt.publish("$base/binary_sensor/accessibility/state", if (LauncherAccessibilityService.instance != null) "ON" else "OFF", retained = true)
        val attrs = JSONObject().put("media_title", snap.title).put("media_artist", snap.artist)
            .put("source", fg).put("volume_level", vol).put("wol_mac", cfg.wolMac)
            .put("source_list", JSONArray(getInstalledAppPackages()))
        mqtt.publish("$base/media_player/attributes", attrs.toString(), retained = true)
        if (::synergyBus.isInitialized) synergyBus.publishLocalPeerState()
    }

    fun invalidateAppPackagesCache() {
        cachedAppPackagesAtMs = 0L
    }

    private fun getInstalledAppPackages(): List<String> {
        val now = System.currentTimeMillis()
        val cached = cachedAppPackages
        if (cached.isNotEmpty() && now - cachedAppPackagesAtMs < APP_PACKAGES_CACHE_TTL_MS) {
            return cached
        }
        val refreshed = runCatching {
            val leanback = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            packageManager.queryIntentActivities(leanback, 0).map { it.activityInfo.packageName }.distinct().take(60)
        }.onFailure {
            de.faserf.common.FaserfLogger.w("BridgeService", "PackageManager source_list query failed", it)
        }.getOrDefault(cached)
        cachedAppPackages = refreshed
        cachedAppPackagesAtMs = now
        return refreshed
    }

    private fun startTelemetryLoop() {
        scope.launch { while (true) { publishTelemetry(); delay(15_000L) } }
    }

    private fun registerSystemEventObservers() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                val caps = cm?.getNetworkCapabilities(network)
                val transport = when {
                    caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                    caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
                    caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
                    else -> "other"
                }
                AutomationRuntimeBridge.dispatchNetworkTransport(transport)
            }
        }
        networkCallback = cb
        runCatching { cm?.registerDefaultNetworkCallback(cb) }
            .onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "NetworkCallback registration failed", it) }

        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> AutomationRuntimeBridge.dispatchScreenState(true)
                    Intent.ACTION_SCREEN_OFF -> AutomationRuntimeBridge.dispatchScreenState(false)
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == android.os.BatteryManager.BATTERY_STATUS_FULL
                        if (level >= 0) AutomationRuntimeBridge.dispatchBatteryState((level * 100) / scale, charging)
                    }
                }
            }
        }
        deviceEventReceiver = rx
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        runCatching { registerReceiver(rx, filter) }
            .onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "Device event receiver registration failed", it) }
    }

    private fun unregisterSystemEventObservers() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        networkCallback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "NetworkCallback unregister warning", it) } }
        networkCallback = null
        deviceEventReceiver?.let { rx -> runCatching { unregisterReceiver(rx) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "Device event receiver unregister warning", it) } }
        deviceEventReceiver = null
    }

    companion object {
        @Volatile
        private var instance: HaMqttBridgeService? = null

        fun publishToPairedTv(subTopic: String, payload: String): Boolean {
            val svc = instance ?: return false
            val cfg = svc.configStore.current
            val targetId = cfg.pairedTvDeviceId.trim().ifBlank { return false }
            return svc.mqtt.publish("${HaMqttDiscovery.baseTopic(cfg.topicPrefix, targetId)}/$subTopic", payload, qos = 1, retained = false)
        }
        fun companionPairingJson(): JSONObject? = instance?.takeIf { it::companionServer.isInitialized }?.companionServer?.pairingSummaryJson()
        fun rotateCompanionPin(): JSONObject? = instance?.takeIf { it::companionServer.isInitialized }?.let {
            it.companionServer.auth.rotatePairingSession(); it.companionServer.pairingSummaryJson()
        }
        fun fleetUpdaterOrNull(): FleetUpdateOrchestrator? = instance?.takeIf { it::fleetUpdater.isInitialized }?.fleetUpdater
        fun remoteSettingsOrNull(): RemoteSettingsSyncBridge? = instance?.takeIf { it::remoteSettings.isInitialized }?.remoteSettings

        private const val CH_BRIDGE = "faserf_mqtt_bridge"
        private const val NOTIF_ID = 4201
        private const val APP_PACKAGES_CACHE_TTL_MS = 5 * 60_000L
        const val ACTION_SET_BANNER = "de.faserf.launcher.SET_BANNER"
        const val ACTION_BACKUP_REQUEST = "de.faserf.launcher.BACKUP_REQUEST"
        const val ACTION_RESTORE_REQUEST = "de.faserf.launcher.RESTORE_REQUEST"

        fun start(context: Context, configPatchJson: String? = null) {
            val intent = Intent(context, HaMqttBridgeService::class.java).apply {
                if (!configPatchJson.isNullOrBlank()) putExtra("config_patch_json", configPatchJson)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
