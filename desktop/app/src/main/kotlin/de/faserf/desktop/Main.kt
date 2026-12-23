package de.faserf.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.ui.DesktopShell
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.RegistryRecoveryBackend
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
        val windowState = rememberWindowState(width = 1280.dp, height = 760.dp)

        LaunchedEffect(cli.link) {
            controller.start(initialDeepLink = cli.link)
        }
        DisposableEffect(Unit) {
            onDispose { controller.close() }
        }

        Window(
            onCloseRequest = {
                controller.close()
                exitApplication()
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
