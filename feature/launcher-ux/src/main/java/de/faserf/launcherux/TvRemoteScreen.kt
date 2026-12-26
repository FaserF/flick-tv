package de.faserf.launcherux

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.platform.PixelHapticsEngine
import de.faserf.common.FaserfLogger
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.tvremote.apps.ApkBundleInstaller
import de.faserf.tvremote.apps.HomeLauncherSwitcher
import de.faserf.tvremote.apps.TvAppsManager
import de.faserf.tvremote.cast.PhoneAudioMuter
import de.faserf.tvremote.cast.ScreenAudioCastController
import de.faserf.tvremote.debloat.DebloatEngine
import de.faserf.tvremote.debloat.ProtectedPackagesGuard
import de.faserf.tvremote.debloat.TvDebloatDevicesCatalog
import de.faserf.tvremote.debloat.TvHistoryAndRestore
import de.faserf.tvremote.devices.SavedTvDevice
import de.faserf.tvremote.devices.TvAccessManager
import de.faserf.tvremote.devices.TvDeviceBook
import de.faserf.tvremote.devices.TvKeyValueStore
import de.faserf.tvremote.files.TvFileManager
import de.faserf.tvremote.input.StreamingQuickDockStore
import de.faserf.tvremote.monitor.TvAdvancedMonitor
import de.faserf.tvremote.transport.AdbDirectTransport
import de.faserf.tvremote.transport.AdbWirelessPairing
import de.faserf.tvremote.transport.CompanionWsTransport
import de.faserf.tvremote.transport.ConnectionState
import de.faserf.tvremote.transport.DiscoveredTvEndpoint
import de.faserf.tvremote.transport.DualTransportCoordinator
import de.faserf.tvremote.transport.MqttFallbackBridge
import de.faserf.tvremote.transport.TvLanScanner
import de.faserf.tvremote.transport.TvTransport
import de.faserf.tvremote.transport.TvWolHelper
import de.faserf.tvremote.tweaks.PrivateDnsPreset
import de.faserf.tvremote.tweaks.TvTweaksAndShell
import de.faserf.tvremote.ui.TvRemoteCallbacks
import de.faserf.tvremote.ui.TvRemoteUiState
import de.faserf.tvremote.ui.TvRemoteVirtualAppScreen
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

private const val TAG = "TvRemoteScreen"

/**
 * Built-in Virtual App: TV Remote (`virtual.faserf.tvremote`).
 * Hosts `de.faserf.tvremote.ui.TvRemoteVirtualAppScreen` universally on both
 * Smartphone (touch / LAN / Companion WS fast-path / MQTT fallback) and
 * Android TV (10-ft D-Pad / `TV_TONAL_GLASS` zero live blur / `127.0.0.1:5555` loopback).
 */
@Composable
fun TvRemoteScreen(
    configStore: EcosystemConfigStore,
    onSendRemote: (JSONObject) -> Boolean,
    onSendMedia: (JSONObject) -> Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val uiMode = remember(context) { context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager }
    val isTv = remember(uiMode) { uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION }
    val keyDir = remember(context) { File(context.filesDir, "adb_keys").apply { mkdirs() } }
    val store = remember(context) { PrefsTvKeyValueStore(context) }

    val scanner = remember(context) { TvLanScanner(context) }
    val deviceBook = remember(store) { TvDeviceBook(store) }
    val accessManager = remember(store) { TvAccessManager(store) }
    val pairing = remember(keyDir) { AdbWirelessPairing(keyDir) }
    val catalog = remember(store) { TvDebloatDevicesCatalog(store) }
    val history = remember(store) { TvHistoryAndRestore(store) }
    val guard = remember { ProtectedPackagesGuard() }
    val debloat = remember(guard, history, store) { DebloatEngine(guard, history, store) }
    val appsMgr = remember(guard) { TvAppsManager(guard) }
    val apkInstaller = remember { ApkBundleInstaller() }
    val launcherSwitcher = remember { HomeLauncherSwitcher() }
    val fileMgr = remember { TvFileManager() }
    val monitor = remember { TvAdvancedMonitor() }
    val tweaks = remember { TvTweaksAndShell() }
    val quickDock = remember(store) { StreamingQuickDockStore(store) }
    val castController = remember(context) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ScreenAudioCastController(
            object : PhoneAudioMuter {
                override fun getCurrentVolume(): Int = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                override fun setVolume(value: Int) {
                    runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }
                        .onFailure { err -> FaserfLogger.w("TvRemote", "Volume adjust error: ${err.message}") }
                }
            },
        )
    }

    val mqttBridge = remember(onSendRemote, onSendMedia) {
        MqttFallbackBridge { topicSuffix, payloadJson ->
            val obj = runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject())
            val ok = if (topicSuffix == "media") onSendMedia(obj) else onSendRemote(obj)
            if (ok) Result.success(Unit) else Result.failure(IllegalStateException("MQTT fallback offline"))
        }
    }

    val endpoints by scanner.endpoints.collectAsState()
    val scanning by scanner.isScanning.collectAsState()
    val castState by castController.state.collectAsState()
    val transferProgress by fileMgr.progress.collectAsState()
    val vitals by monitor.vitals.collectAsState()
    val sparkline by monitor.networkSparkline60s.collectAsState()
    val appStats by monitor.appStats.collectAsState()

    var activeTransport by remember { mutableStateOf<TvTransport?>(null) }
    var activeCompanionWs by remember { mutableStateOf<CompanionWsTransport?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var uiState by remember {
        mutableStateOf(
            TvRemoteUiState(
                pinnedStreaming = quickDock.pinnedPresets(),
                savedDevices = deviceBook.list(),
                launcherPresets = launcherSwitcher.presets,
                protectedPackages = guard.allProtectedPackages().keys,
            ),
        )
    }

    fun updateState(block: (TvRemoteUiState) -> TvRemoteUiState) {
        uiState = block(uiState)
    }

    suspend fun connectTo(ep: DiscoveredTvEndpoint) {
        activeTransport?.disconnect()
        val adbPort = ep.adbPort ?: configStore.current.localAdbPort.takeIf { it > 0 } ?: 5555
        val adb = AdbDirectTransport(host = ep.host, port = adbPort, keyDir = keyDir, isLoopback = ep.isLoopback)
        val savedTok = store.getString("companion_token_${ep.host}", "")
        val ws = ep.companionPort?.let { CompanionWsTransport(host = ep.host, port = it, authToken = savedTok, mqttFallback = mqttBridge) }
        activeCompanionWs = ws
        val coord = DualTransportCoordinator(adb = adb, companionWs = ws, mqttFallback = mqttBridge)
        activeTransport = coord
        val arpMac = TvWolHelper.readArpMac(ep.host).orEmpty()
        val saved = deviceBook.save(
            SavedTvDevice(
                id = "${ep.host}:$adbPort",
                name = ep.name,
                host = ep.host,
                adbPort = adbPort,
                companionPort = ep.companionPort,
                isLoopback = ep.isLoopback,
                macAddress = arpMac,
                lastConnectedMs = System.currentTimeMillis(),
            ),
        )
        updateState { it.copy(activeDevice = saved, connectionState = ConnectionState.CONNECTING, statusMessage = "Connecting to ${saved.name}…", savedDevices = deviceBook.list()) }
        val res = coord.connect()
        if (res.isSuccess) {
            val next = TvRemoteScreenHelpers.hydrateAfterConnect(
                coord, uiState.currentDir, uiState.hardwareFacts, uiState.nowPlaying, saved.id,
                pairing, accessManager, catalog, debloat, appsMgr, launcherSwitcher,
                fileMgr, monitor, history, saved, ep.isLoopback, uiState,
            )
            updateState { next }
        } else {
            updateState { it.copy(connectionState = coord.connectionState.value, statusMessage = res.exceptionOrNull()?.message ?: "Connection failed") }
            PixelHapticsEngine.rejectPulse(context, view)
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val src = pendingSaveFile ?: return@rememberLauncherForActivityResult
        pendingSaveFile = null
        if (uri != null) updateState { it.copy(statusMessage = if (TvRemoteScreenHelpers.writeFileToUri(context, src, uri)) "Saved ${src.name}" else "Failed saving file") }
    }
    val uploadFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val tr = activeTransport ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val tmp = TvRemoteScreenHelpers.copyUriToTempFile(context, uri, "upload.bin") ?: return@launch
            val res = fileMgr.uploadToTv(tr, tmp, uiState.currentDir)
            val entries = fileMgr.browse(tr, uiState.currentDir).getOrDefault(uiState.files)
            tmp.delete()
            updateState { it.copy(files = entries, statusMessage = if (res.isSuccess) "Uploaded ${tmp.name}" else res.exceptionOrNull()?.message ?: "Upload failed") }
        }
    }
    val installApkPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val tr = activeTransport ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val tmp = TvRemoteScreenHelpers.copyUriToTempFile(context, uri, "launcher.apk") ?: return@launch
            val res = launcherSwitcher.installAndSetSmartHomeDefault(tr, tmp, apkInstaller)
            val homePkg = launcherSwitcher.queryCurrentHomePackage(tr).orEmpty()
            tmp.delete()
            updateState { it.copy(currentHomePackage = homePkg, statusMessage = res.message) }
        }
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            PhoneScreenAudioCaptureService.activeTransportProvider = { activeTransport }
            PhoneScreenAudioCaptureService.activeControllerProvider = { castController }
            castController.startSession(enableVideo = true, enableAudio = true, autoMutePhone = true)
            val svc = Intent(context, PhoneScreenAudioCaptureService::class.java)
                .putExtra(PhoneScreenAudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                .putExtra(PhoneScreenAudioCaptureService.EXTRA_RESULT_DATA, result.data)
                .putExtra(PhoneScreenAudioCaptureService.EXTRA_ENABLE_AUDIO, true)
            context.startForegroundService(svc)
        }
    }
    LaunchedEffect(isTv) {
        if (isTv) {
            connectTo(DiscoveredTvEndpoint("This TV (Loopback)", configStore.current.localAdbHost.ifBlank { AdbDirectTransport.LOOPBACK_HOST }, configStore.current.localAdbPort.takeIf { it > 0 } ?: 5555, isLoopback = true, source = "loopback"))
        } else {
            deviceBook.lastConnected()?.let { last ->
                connectTo(DiscoveredTvEndpoint(last.name, last.host, last.adbPort, companionPort = last.companionPort, isLoopback = last.isLoopback, source = "saved"))
            }
            scanner.scan(includeLoopback = false, durationMs = 10_000L)
        }
    }

    // Live 2s polling for Now Playing, Vitals & Per-App telemetry while connected.
    LaunchedEffect(activeTransport, uiState.connectionState) {
        val tr = activeTransport ?: return@LaunchedEffect
        if (uiState.connectionState != ConnectionState.CONNECTED) return@LaunchedEffect
        while (isActive) {
            val np = tr.readNowPlaying().getOrNull()
            if (np != null) updateState { it.copy(nowPlaying = np) }
            monitor.poll(tr)
            monitor.pollAppStats(tr)
            delay(2_000L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            castController.stopSession()
            scope.launch { activeTransport?.disconnect() }
        }
    }

    LaunchedEffect(uiState.activeDevice?.id, uiState.activeDevice?.name) {
        val dev = uiState.activeDevice
        val stateJson = JSONObject()
            .put("deviceId", dev?.id.orEmpty())
            .put("host", dev?.host.orEmpty())
            .put("name", dev?.name.orEmpty())
            .toString()
        UniversalHandoffBridgeHost.instance?.reportActiveContext(
            appId = "tv_remote",
            title = dev?.name?.let { "TV Remote · $it" } ?: "TV Remote",
            stateJson = stateJson,
        )
    }

    BackHandler(onBack = onBack)

    val callbacks = remember(activeTransport, uiState.activeDevice, uiState.currentDir) {
        TvRemoteCallbacks(
            onSendKey = { key -> PixelHapticsEngine.elasticTick(context, view); scope.launch { activeTransport?.sendKey(key) ?: onSendRemote(JSONObject().put("command", key.name)) } },
            onSendText = { txt -> PixelHapticsEngine.springDetent(context, view); scope.launch { activeTransport?.sendText(txt) ?: onSendRemote(JSONObject().put("command", "INPUT_TEXT").put("text", txt)) } },
            onPointerEvent = { evt -> scope.launch { activeTransport?.sendPointer(evt) } },
            onGamepadEvent = { evt -> scope.launch { activeTransport?.sendGamepad(evt) } },
            onModeChange = { m -> PixelHapticsEngine.springDetent(context, view); updateState { it.copy(inputMode = m) } },
            onLaunchStreaming = { preset -> PixelHapticsEngine.confirmWave(context, view); scope.launch { activeTransport?.let { appsMgr.launchApp(it, preset.packageName) } } },
            onToggleStreamingPin = { id ->
                quickDock.togglePin(id)
                updateState { it.copy(pinnedStreaming = quickDock.pinnedPresets()) }
            },
            onSearchYouTube = { query -> scope.launch { activeTransport?.let { TvRemoteScreenHelpers.searchYouTubeOnTv(it, query) } } },
            onOpenInMediaHub = { np -> scope.launch { activeTransport?.let { appsMgr.launchApp(it, "de.faserf.mediahub") } } },
            onDisableDebloatApp = { app ->
                val tr = activeTransport ?: return@TvRemoteCallbacks
                val tvId = uiState.activeDevice?.id ?: return@TvRemoteCallbacks
                scope.launch {
                    val res = debloat.disablePackage(tvId, tr, app.packageName, app.label)
                    updateState { it.copy(history = history.getHistory(tvId), statusMessage = if (res.succeeded) "Disabled ${app.label}" else res.message) }
                }
            },
            onUndoHistory = { entry ->
                val tr = activeTransport ?: return@TvRemoteCallbacks
                val tvId = uiState.activeDevice?.id ?: return@TvRemoteCallbacks
                scope.launch {
                    history.undoEntry(tvId, tr, entry.id)
                    updateState { it.copy(history = history.getHistory(tvId)) }
                }
            },
            onRestoreEverything = {
                val tr = activeTransport ?: return@TvRemoteCallbacks
                val tvId = uiState.activeDevice?.id ?: return@TvRemoteCallbacks
                scope.launch {
                    val count = history.restoreEverything(tvId, tr).getOrDefault(0)
                    updateState { it.copy(history = history.getHistory(tvId), statusMessage = "Restored $count apps") }
                }
            },
            onReturnToShipped = {
                val tr = activeTransport ?: return@TvRemoteCallbacks
                val tvId = uiState.activeDevice?.id ?: return@TvRemoteCallbacks
                scope.launch {
                    val count = history.returnToShippedState(tvId, tr).getOrDefault(0)
                    updateState { it.copy(history = history.getHistory(tvId), statusMessage = "Returned to shipped state ($count changes)") }
                }
            },
            onSelectCatalog = { entry ->
                scope.launch {
                    val list = catalog.fetchDeviceList(entry, false).getOrDefault(emptyList())
                    updateState { it.copy(matchedCatalog = entry, debloatApps = list) }
                }
            },
            onLaunchApp = { app -> scope.launch { activeTransport?.let { appsMgr.launchApp(it, app.packageName) } } },
            onForceStopApp = { app -> scope.launch { activeTransport?.let { appsMgr.forceStop(it, app.packageName) } } },
            onUninstallUserApp = { app ->
                scope.launch {
                    activeTransport?.let { appsMgr.uninstallUserApp(it, app, confirmedByUser = true) }
                        ?.onFailure { err -> updateState { s -> s.copy(statusMessage = err.message ?: "Blocked") } }
                }
            },
            onSwitchLauncher = { preset ->
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val res = launcherSwitcher.switchLauncher(tr, preset)
                    val cur = launcherSwitcher.queryCurrentHomePackage(tr).orEmpty()
                    updateState { it.copy(currentHomePackage = cur, statusMessage = res.message) }
                }
            },
            onInstallSmartHomeDefault = { installApkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
            onBrowseDir = { dir ->
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val entries = fileMgr.browse(tr, dir).getOrDefault(emptyList())
                    updateState { it.copy(currentDir = dir, files = entries) }
                }
            },
            onUploadFileToTv = { uploadFileLauncher.launch(arrayOf("*/*")) },
            onSaveFileToPhone = { entry ->
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val localFile = File(context.cacheDir, "tv_dl_${entry.name}")
                    val dlRes = fileMgr.downloadFromTv(tr, entry.path, localFile)
                    if (dlRes.isSuccess) {
                        pendingSaveFile = localFile
                        saveDocumentLauncher.launch(entry.name)
                    } else {
                        updateState { it.copy(statusMessage = dlRes.exceptionOrNull()?.message ?: "Download failed") }
                    }
                }
            },
            onOpenMediaOnTv = { entry, preferMediaHub ->
                scope.launch {
                    activeTransport?.let { fileMgr.openMediaOnTv(it, entry.path, preferMediaHub) }
                }
            },
            onFileClick = { entry ->
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    TvRemoteScreenHelpers.downloadAndHandleFileClick(
                        context = context,
                        transport = tr,
                        entry = entry,
                        fileMgr = fileMgr,
                        apkInstaller = apkInstaller,
                        onStatus = { msg -> updateState { it.copy(statusMessage = msg) } },
                    )
                }
            },
            onCancelTransfer = { fileMgr.cancelActiveTransfer() },
            onUndoTransfer = { scope.launch { activeTransport?.let { fileMgr.undoLastTransfer(it) } } },
            onApplyDns = { name ->
                scope.launch {
                    val preset = runCatching { PrivateDnsPreset.valueOf(name) }.getOrDefault(PrivateDnsPreset.AUTOMATIC)
                    activeTransport?.let { tweaks.applyPrivateDns(it, preset) }
                    updateState { it.copy(statusMessage = "DNS set to ${preset.label}") }
                }
            },
            onSetAnimationScale = { scale ->
                scope.launch { activeTransport?.let { tweaks.setAnimationScale(it, scale) }; updateState { it.copy(statusMessage = "Animation ${scale}x") } }
            },
            onTrimCaches = { scope.launch { activeTransport?.let { tweaks.trimCaches(it) }; updateState { it.copy(statusMessage = "Caches trimmed") } } },
            onScreenOffAudio = { scope.launch { activeTransport?.let { tweaks.screenOffKeepAudio(it) } } },
            onRestartTv = { scope.launch { activeTransport?.let { tweaks.restartTv(it, confirmedByUser = true) } } },
            onScreenshot = {
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val shot = tr.captureScreenshotPng()
                    val msg = if (shot.isSuccess) {
                        TvRemoteScreenHelpers.saveScreenshotToMediaStore(
                            context,
                            shot.getOrThrow(),
                            "tv_screenshot_${System.currentTimeMillis()}.png",
                        ).getOrElse { it.message ?: "Save failed" }
                    } else {
                        shot.exceptionOrNull()?.message ?: "Shot failed"
                    }
                    updateState { it.copy(statusMessage = msg) }
                }
            },
            onRunShell = { cmd, confirmed ->
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val res = tweaks.runInteractiveShell(tr, cmd, mutationConfirmed = confirmed)
                    updateState { it.copy(shellOutput = res.getOrNull()?.combined ?: res.exceptionOrNull()?.message.orEmpty()) }
                }
            },
            onCopyShell = { out -> TvRemoteScreenHelpers.copyToClipboard(context, "TV Shell", out); updateState { it.copy(statusMessage = "Copied shell output") } },
            onReportIssue = {
                val report = tweaks.buildGitHubIssueReport(uiState.hardwareFacts, "1.0", uiState.statusMessage, uiState.shellOutput)
                val url = tweaks.buildGitHubIssueUrl("FaserF/smarthome-launcher", "TV Remote Report: ${uiState.hardwareFacts.model}", report)
                TvRemoteScreenHelpers.openUrl(context, url)
            },
            onRescan = { scope.launch { scanner.scan(includeLoopback = isTv, durationMs = 10_000L) } },
            onConnectEndpoint = { ep -> scope.launch { connectTo(ep) } },
            onConnectSaved = { d ->
                scope.launch {
                    connectTo(DiscoveredTvEndpoint(d.name, d.host, d.adbPort, companionPort = d.companionPort, isLoopback = d.isLoopback, source = "saved"))
                }
            },
            onManualConnect = { h, p -> scope.launch { connectTo(DiscoveredTvEndpoint("Manual ($h)", h, p, source = "manual")) } },
            onRenameDevice = { d, newName -> deviceBook.rename(d.id, newName); updateState { it.copy(savedDevices = deviceBook.list()) } },
            onForgetDevice = { d -> deviceBook.forget(d.id); updateState { it.copy(savedDevices = deviceBook.list()) } },
            onWakeDevice = { d -> scope.launch { if (d.macAddress.isNotBlank()) TvWolHelper.sendMagicPacket(d.macAddress) } },
            onPairCode = { host, port, code ->
                scope.launch {
                    val res = pairing.pairWithFreshPort(host, port, code, { scanner.resolveFreshPairingPort(it) })
                    updateState { it.copy(statusMessage = res.getOrNull()?.message ?: res.exceptionOrNull()?.message ?: "Pairing error") }
                }
            },
            onPairCompanionPin = { host, port, pin ->
                scope.launch {
                    val ws = CompanionWsTransport(host, port)
                    val res = ws.pairWithPin(pin)
                    if (res.isSuccess) {
                        store.putString("companion_token_$host", res.getOrThrow())
                        updateState { it.copy(statusMessage = "Paired Companion :$port") }
                        connectTo(DiscoveredTvEndpoint("Companion ($host)", host, adbPort = 5555, companionPort = port, source = "paired"))
                    } else {
                        updateState { it.copy(statusMessage = res.exceptionOrNull()?.message ?: "PIN pairing failed") }
                    }
                }
            },
            onToggleCast = { start, audio ->
                if (start) {
                    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                    if (mgr != null) projectionLauncher.launch(mgr.createScreenCaptureIntent())
                    else castController.startSession(enableVideo = true, enableAudio = audio, autoMutePhone = true)
                } else {
                    context.startService(Intent(context, PhoneScreenAudioCaptureService::class.java).setAction(PhoneScreenAudioCaptureService.ACTION_STOP))
                    castController.stopSession()
                }
            },
            onMarkKeyMine = { key ->
                accessManager.markAsMine(key.fingerprintSha256, true)
                updateState { s -> s.copy(authorizedKeys = s.authorizedKeys.map { if (it.fingerprintSha256 == key.fingerprintSha256) it.copy(isMine = true) else it }) }
            },
            onRevokeOthers = {
                scope.launch {
                    val tr = activeTransport ?: return@launch
                    val ownFp = runCatching { pairing.localKeyFingerprintSha256() }.getOrDefault("")
                    accessManager.revokeOthers(tr, uiState.authorizedKeys, ownFp)
                }
            },
        )
    }

    TvRemoteVirtualAppScreen(
        state = uiState.copy(
            discoveredEndpoints = endpoints,
            isScanning = scanning,
            castState = castState,
            transferProgress = transferProgress,
            vitals = vitals,
            appStats = appStats,
            sparkline = sparkline,
        ),
        callbacks = callbacks,
        isTv = isTv,
        onBack = onBack,
    )
}
