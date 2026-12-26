// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import de.faserf.control.ControlDispatcher
import de.faserf.desktop.control.DesktopControlCli
import de.faserf.desktop.control.DesktopControlServer
import de.faserf.desktop.control.DesktopControlTarget
import de.faserf.desktop.control.DesktopLogBuffer
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRemoteAgentController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.desktop.ui.DesktopShell
import de.faserf.desktop.ui.LocalDirectCompositionHost
import de.faserf.desktop.ui.toPanelCallbacks
import de.faserf.desktop.ui.toPanelState
import de.faserf.desktop.windows.DesktopSystemTray
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsNativeCoordinator
import de.faserf.desktop.windows.WindowsSingleInstanceIpc
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import dev.composedcomp.DirectCompositionCloseReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder
import kotlin.system.exitProcess

/**
 * Entrypoint for `SmartHomeLauncher.exe` (Native Windows 11 `compose-dcomp` Super-App).
 *
 * Startup hygiene:
 * - Parses CLI flags and optional trailing `faserf-app://` deep link.
 * - Registers portable `faserf-app://` protocol handler when applicable.
 * - Recovers any display mode/HDR state left behind by an abnormal prior exit on Windows.
 * - Prepares bundled Noto CJK/Hangul subtitle fonts for libmpv.
 * - Launches the native DirectComposition window with Win32 DWM chrome + FFM System Tray.
 */
fun main(args: Array<String>) {
    val cli = try {
        Cli.parse(args)
    } catch (e: Cli.Error) {
        System.err.println(e.message)
        System.err.println(Cli.USAGE)
        exitProcess(2)
    }

    cli.dataDir?.let { DesktopCache.dataDirOverride = it }

    cli.ctlCommand?.let { cmd ->
        exitProcess(
            DesktopControlCli.execute(
                command = cmd,
                dataDir = DesktopCache.dataDirectory(),
                argsJson = cli.ctlArgsJson,
            ),
        )
    }

    val defaultSink = DesktopLog.sink
    DesktopLog.sink = { level, tag, message, error ->
        DesktopLogBuffer.record(level, tag, message)
        defaultSink(level, tag, message, error)
    }

    val controlApiEnabled = cli.controlApiEnabled || DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE)

    LinkRegistration.register()

    if (System.getProperty("os.name").startsWith("Windows")) {
        de.faserf.desktop.windows.DisplayRecovery.recover(LauncherWindowsSupport.RecoveryBackend)
    }

    val fontsDir = DesktopSubtitleFonts(DesktopCache.dataDirectory().resolve("subtitle-fonts")).mpvDirectory()
    val mpvPaths = MpvLibrary.resolve()
    val identity = desktopDeviceIdentity()

    DesktopLog.i("Main") {
        "Starting SmartHomeLauncher Desktop on ${identity.platformVersion} " +
            "(mpv=${mpvPaths?.libraryFile ?: "not-found"}, fonts=${fontsDir != null}, link=${cli.link != null})"
    }

    val controller = DesktopAppController()
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val appWindow = AppWindow(initialTitle = "Smart Home Launcher")
    val singleInstanceIpc = WindowsSingleInstanceIpc(
        dataDir = DesktopCache.dataDirectory(),
        appKey = "smarthome-launcher",
        onForwardArgs = { forwarded ->
            appWindow.show()
            val link = forwarded.firstOrNull { it.contains("://") }
            if (link != null && !handleNotificationDeepLink(link, controller, appScope)) {
                controller.start(initialDeepLink = link)
            }
        },
    )
    if (!singleInstanceIpc.acquireOrForward(args.toList())) {
        DesktopLog.i("Main") { "Forwarded launch arguments to running instance; exiting." }
        singleInstanceIpc.close()
        return
    }
    val nativeCoordinator = WindowsNativeCoordinator(
        onOpenHermes = {
            controller.navigate(DesktopRoute.HERMES_CHAT)
            appWindow.show()
        },
        onOpenCommandPalette = {
            controller.toggleQuickSearch(true)
            appWindow.show()
        },
        onPlayPause = { controller.togglePause() },
        onContinuityPull = {
            controller.universalHandoff.pullToHere()
            appWindow.show()
        },
        onSessionLock = {
            if (controller.state.value.playback != null) controller.togglePause()
        },
        onClipboardSequenceChanged = {
            appScope.launch { controller.phoneLink.pullClipboard() }
        },
    )
    val remoteAgent = DesktopRemoteAgentController(
        dataDir = DesktopCache.dataDirectory(),
        initialPreset = controller.state.value.preferences.activePreset,
        companionPort = controller.state.value.preferences.companionPort,
        onLocalPromptShown = { prompt ->
            controller.onTrayNotification?.invoke(
                "Remote Approval Required",
                "${prompt.caller} requested ${prompt.action} (${prompt.tier.name}). Open Settings to approve or deny.",
            )
        },
    ).also { DesktopRemoteAgentController.activeInstance = it }
    val spotifyConnect = de.faserf.desktop.audio.DesktopSpotifyConnectReceiver(
        dataDir = DesktopCache.dataDirectory().toFile(),
        deviceNameProvider = { "Smart Home Launcher PC" },
    )
    val controlServer = if (!controlApiEnabled) null else {
        val target = DesktopControlTarget(controller)
        val dispatcher = ControlDispatcher(target)
        DesktopControlServer(
            dataDir = DesktopCache.dataDirectory(),
            requestedPort = cli.controlApiPort,
            handler = dispatcher::dispatchRaw,
        )
    }
    val tray = DesktopSystemTray(
        onShowWindow = { appWindow.show() },
        onOpenPhoneLink = {
            controller.navigate(DesktopRoute.PHONE_LINK)
            appWindow.show()
        },
        onSyncClipboard = {
            appScope.launch { controller.phoneLink.pullClipboard() }
        },
        onQuit = { appWindow.close() },
        onRemotePlayPause = {
            val active = controller.universalHandoff.activeRemoteSession.value
            if (active != null) {
                controller.universalHandoff.sendRemoteControl(if (active.isPlaying) "pause" else "play")
            }
        },
        onPullToHere = {
            controller.universalHandoff.pullToHere()
            appWindow.show()
        },
        onOpenHandoffPicker = {
            controller.openHandoff()
            appWindow.show()
        },
        onQuickPasteClipboard = { idx ->
            controller.clipboardSync.history.value.getOrNull(idx)?.let {
                controller.clipboardSync.pasteFromHistory(it)
            }
        },
        onHideWindow = { appWindow.hide() },
        onToggleRemoteAgent = { remoteAgent.toggleEnabled() },
        onOpenSwitchCraft = {
            controller.navigate(DesktopRoute.SWITCHCRAFT)
            appWindow.show()
        },
        onOpenSettings = {
            controller.navigate(DesktopRoute.SETTINGS)
            appWindow.show()
        },
        onCheckUpdates = {
            controller.updateManager.checkNow(userInitiated = true)
            appWindow.show()
        },
    )

    var exitCode = 0
    appWindow.onClose = { reason ->
        if (reason is DirectCompositionCloseReason.Failure) {
            exitCode = 1
            appWindow.close()
        } else if (!controlApiEnabled && System.getProperty("os.name").startsWith("Windows") && tray.install()) {
            appWindow.hide()
            tray.showNotification("Smart Home Launcher", "Running in background for Phone Link")
        } else {
            appWindow.close()
        }
    }

    try {
        appWindow.run(widthDp = 1280, heightDp = 780, startHidden = cli.minimized) {
            val styleState by DesktopWallpaperStyleStore.state.collectAsState()
            val isDark = styleState.style.themeMode != MaterialYouThemeMode.LIGHT
            appWindow.SyncDarkTitleBar(isDark)

            LaunchedEffect(cli.link) {
                controlServer?.start()
                remoteAgent.start()
                nativeCoordinator.start()
                val installed = tray.install()
                controller.onTrayNotification = { title, body ->
                    val prefs = controller.state.value.preferences
                    WindowsToastBridge.showToast(
                        title = title,
                        body = body,
                        appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
                        appLabel = LauncherWindowsSupport.APP_LABEL,
                        mutedApps = prefs.mutedNotificationApps,
                        respectFocusAssist = prefs.respectFocusAssist,
                        fallbackTrayNotify = { t, b -> if (installed) tray.showNotification(t, b) },
                    )
                }
                val initialLink = cli.link
                if (initialLink != null && handleNotificationDeepLink(initialLink, controller, appScope)) {
                    controller.start(initialDeepLink = null)
                } else {
                    controller.start(initialDeepLink = initialLink)
                }
                controller.phoneLink.startDiscovery()
                spotifyConnect.start()
                launch {
                    controller.clipboardSync.history.collect { entries ->
                        tray.updateClipboardHistoryItems(entries.map { it.text })
                    }
                }
                launch {
                    remoteAgent.state.collect { snap ->
                        tray.setRemoteAgentStatus(snap.toPanelState().statusLabel)
                    }
                }
            }
            DisposableEffect(Unit) {
                onDispose {
                    nativeCoordinator.close()
                    singleInstanceIpc.close()
                    spotifyConnect.stop()
                    controlServer?.close()
                    remoteAgent.close()
                    tray.close()
                    controller.close()
                }
            }

            val remoteSnap by remoteAgent.state.collectAsState()
            val remoteCallbacks = remember(remoteAgent) { remoteAgent.toPanelCallbacks() }
            CompositionLocalProvider(LocalDirectCompositionHost provides true) {
                DesktopShell(
                    controller = controller,
                    onToggleFullscreen = { appWindow.toggleFullscreen() },
                    remoteAgentState = remoteSnap.toPanelState(),
                    remoteAgentCallbacks = remoteCallbacks,
                )
            }
        }
    } finally {
        runCatching { appScope.cancel() }
        runCatching { nativeCoordinator.close() }
        runCatching { singleInstanceIpc.close() }
        runCatching { spotifyConnect.stop() }
        runCatching { controlServer?.close() }
        runCatching { remoteAgent.close() }
        runCatching { tray.close() }
        runCatching { controller.close() }
    }
    if (exitCode != 0) exitProcess(exitCode)
}

internal fun handleNotificationDeepLink(
    rawLink: String,
    controller: DesktopAppController,
    scope: CoroutineScope,
): Boolean {
    val uri = runCatching { URI(rawLink) }.getOrNull() ?: return false
    if (!uri.scheme.equals(Cli.SCHEME, ignoreCase = true) || !uri.host.equals("notif", ignoreCase = true)) {
        return false
    }
    val params = uri.rawQuery.orEmpty()
        .split('&')
        .mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else part.substring(0, eq) to URLDecoder.decode(part.substring(eq + 1), Charsets.UTF_8)
        }
        .toMap()
    val key = params["key"].orEmpty()
    if (key.isBlank()) return false
    return when (uri.path.trim('/')) {
        "dismiss" -> {
            scope.launch { controller.phoneLink.dismissNotification(key) }
            true
        }
        "reply" -> {
            val text = params["text"].orEmpty()
            if (text.isNotBlank()) {
                scope.launch { controller.phoneLink.replyNotification(key, text) }
            }
            true
        }
        else -> false
    }
}
