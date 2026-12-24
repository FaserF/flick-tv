package de.faserf.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import de.faserf.control.ControlDispatcher
import de.faserf.desktop.control.DesktopControlCli
import de.faserf.desktop.control.DesktopControlServer
import de.faserf.desktop.control.DesktopControlTarget
import de.faserf.desktop.control.DesktopLogBuffer
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.ui.DesktopShell
import de.faserf.desktop.windows.DesktopSystemTray
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.RegistryRecoveryBackend
import de.faserf.desktop.windows.WindowsToastBridge
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder
import kotlin.system.exitProcess

/**
 * Entrypoint for `SmartHomeLauncher.exe` (Compose Desktop Super-App).
 *
 * Startup hygiene:
 * - Parses CLI flags and optional trailing `faserf-app://` deep link.
 * - Registers portable `faserf-app://` protocol handler when applicable.
 * - Recovers any display mode/HDR state left behind by an abnormal prior exit on Windows.
 * - Prepares bundled Noto CJK/Hangul subtitle fonts for libmpv.
 * - Launches the adaptive Desktop / Force 10-ft TV Mode shell with bidirectional Cast.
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
        exitProcess(DesktopControlCli.execute(cmd, cli.ctlArgsJson, DesktopCache.dataDirectory()))
    }

    val defaultSink = DesktopLog.sink
    DesktopLog.sink = { level, tag, message, error ->
        DesktopLogBuffer.record(level, tag, message)
        defaultSink(level, tag, message, error)
    }

    val controlApiEnabled = cli.controlApiEnabled || DesktopControlServer.isEnabledByEnv()

    LinkRegistration.register()

    if (System.getProperty("os.name").startsWith("Windows")) {
        DisplayRecovery.recover(RegistryRecoveryBackend)
    }

    val fontsDir = DesktopSubtitleFonts(DesktopCache.dataDirectory().resolve("subtitle-fonts")).mpvDirectory()
    val mpvPaths = MpvLibrary.resolve()
    val identity = desktopDeviceIdentity()

    DesktopLog.i("Main") {
        "Starting SmartHomeLauncher Desktop on ${identity.platformVersion} " +
            "(mpv=${mpvPaths?.libraryFile ?: "not-found"}, fonts=${fontsDir != null}, link=${cli.link != null})"
    }

    application {
        val controller = remember { DesktopAppController() }
        val controlServer = remember(controlApiEnabled) {
            if (!controlApiEnabled) null else {
                val target = DesktopControlTarget(controller)
                val dispatcher = ControlDispatcher(target)
                DesktopControlServer(
                    dataDir = DesktopCache.dataDirectory(),
                    requestedPort = cli.controlApiPort,
                    handler = dispatcher::dispatchRaw,
                )
            }
        }
        val windowState = rememberWindowState(width = 1280.dp, height = 760.dp)
        var windowVisible by remember { mutableStateOf(!cli.minimized) }
        val tray = remember {
            DesktopSystemTray(
                onShowWindow = { windowVisible = true },
                onOpenPhoneLink = {
                    controller.navigate(DesktopRoute.PHONE_LINK)
                    windowVisible = true
                },
                onSyncClipboard = {
                    @Suppress("OPT_IN_USAGE")
                    GlobalScope.launch { controller.phoneLink.pullClipboard() }
                },
                onQuit = {
                    controller.close()
                    exitApplication()
                },
                onRemotePlayPause = {
                    val active = controller.universalHandoff.activeRemoteSession.value
                    if (active != null) {
                        controller.universalHandoff.sendRemoteControl(if (active.isPlaying) "pause" else "play")
                    }
                },
                onPullToHere = {
                    controller.universalHandoff.pullToHere()
                    windowVisible = true
                },
                onOpenHandoffPicker = {
                    controller.openHandoff()
                    windowVisible = true
                },
                onQuickPasteClipboard = { idx ->
                    controller.clipboardSync.history.value.getOrNull(idx)?.let {
                        controller.clipboardSync.pasteFromHistory(it)
                    }
                },
            )
        }

        LaunchedEffect(cli.link) {
            controlServer?.start()
            val installed = tray.install()
            controller.onTrayNotification = { title, body ->
                val prefs = controller.state.value.preferences
                WindowsToastBridge.showToast(
                    title = title,
                    body = body,
                    mutedApps = prefs.mutedNotificationApps,
                    respectFocusAssist = prefs.respectFocusAssist,
                    fallbackTrayNotify = { t, b -> if (installed) tray.showNotification(t, b) },
                )
            }
            val initialLink = cli.link
            if (initialLink != null && handleNotificationDeepLink(initialLink, controller)) {
                controller.start(initialDeepLink = null)
            } else {
                controller.start(initialDeepLink = initialLink)
            }
            controller.phoneLink.startDiscovery()
            launch {
                controller.clipboardSync.history.collect { entries ->
                    tray.updateClipboardHistoryItems(entries.map { it.text })
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                controlServer?.close()
                tray.close()
                controller.close()
            }
        }

        Window(
            visible = windowVisible,
            onCloseRequest = {
                if (System.getProperty("os.name").startsWith("Windows") && tray.install()) {
                    windowVisible = false
                    tray.showNotification("Smart Home Launcher", "Running in background for Phone Link")
                } else {
                    tray.close()
                    controller.close()
                    exitApplication()
                }
            },
            title = "Smart Home Launcher",
            state = windowState,
        ) {
            DesktopShell(
                controller = controller,
                onToggleFullscreen = {
                    windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Fullscreen
                    }
                },
            )
        }
    }
}

internal fun handleNotificationDeepLink(rawLink: String, controller: DesktopAppController): Boolean {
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
    @Suppress("OPT_IN_USAGE")
    return when (uri.path.trim('/')) {
        "dismiss" -> {
            GlobalScope.launch { controller.phoneLink.dismissNotification(key) }
            true
        }
        "reply" -> {
            val text = params["text"].orEmpty()
            if (text.isNotBlank()) {
                GlobalScope.launch { controller.phoneLink.replyNotification(key, text) }
            }
            true
        }
        else -> false
    }
}
