package de.faserf.desktop

import de.faserf.desktop.windows.WindowsRegistry
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Registers the `faserf-app://` URI scheme for portable builds that were not installed by the MSIX
 * or Inno Setup installer.
 *
 * - Windows: writes `HKCU\Software\Classes\faserf-app` with `shell\open\command` quoting launcher and `%1`.
 * - Linux: writes `~/.local/share/applications/smarthomelauncher-url-handler.desktop` and runs `xdg-mime`.
 */
object LinkRegistration {
    private const val TAG = "LinkRegistration"
    const val SCHEME = "faserf-app"
    val SCHEMES = listOf("faserf-app", "smarthome-launcher")

    fun register() {
        val launcher = System.getProperty("jpackage.app-path")?.let(Path::of) ?: return
        val os = System.getProperty("os.name")
        try {
            when {
                os.startsWith("Windows") -> if (isPortableWindowsCopy(launcher)) registerWindows(launcher)
                os.startsWith("Linux") -> if (isPortableLinuxCopy(launcher, System.getenv())) registerLinux(launcher)
            }
        } catch (e: RuntimeException) {
            DesktopLog.w(TAG, e) { "Registering $SCHEME:// links failed" }
        } catch (e: IOException) {
            DesktopLog.w(TAG, e) { "Registering $SCHEME:// links failed" }
        }
    }

    /** True for portable Windows app images (not MSIX under WindowsApps, not Inno Setup with unins000.exe). */
    fun isPortableWindowsCopy(launcher: Path): Boolean =
        !launcher.toString().lowercase().contains("\\windowsapps\\") && !Files.exists(launcher.resolveSibling("unins000.exe"))

    /** True for portable Linux app images outside Flatpak, AppImage, and `/opt/smarthomelauncher/`. */
    fun isPortableLinuxCopy(launcher: Path, env: Map<String, String>): Boolean =
        env["FLATPAK_ID"].isNullOrEmpty() &&
            env["APPIMAGE"].isNullOrEmpty() &&
            !launcher.normalize().invariantSeparatorsPathString.startsWith("/opt/smarthomelauncher/")

    /** Windows `shell\open\command` value quoting both launcher and URL placeholder. */
    fun windowsCommand(launcher: Path): String = "\"$launcher\" \"%1\""

    /** Linux desktop entry invoking a sibling `smarthomelauncher.sh` wrapper when present. */
    fun linuxDesktopFile(launcher: Path): String {
        val target = launcher.parent?.resolveSibling("smarthomelauncher.sh")?.takeIf(Files::isRegularFile) ?: launcher
        val quoted = target.invariantSeparatorsPathString.replace(Regex("""[\\"`$]"""), """\\$0""").replace("%", "%%")
        val exec = "\"$quoted\" %u".replace("\\", "\\\\")
        val mimes = SCHEMES.joinToString(";") { "x-scheme-handler/$it" }
        return """
            |[Desktop Entry]
            |Type=Application
            |Name=Smart Home Launcher
            |Exec=$exec
            |MimeType=$mimes;
            |NoDisplay=true
            |Terminal=false
            |
        """.trimMargin()
    }

    private fun registerWindows(launcher: Path) {
        val root = WindowsRegistry.Root.CURRENT_USER
        val command = windowsCommand(launcher)
        for (scheme in SCHEMES) {
            val key = "Software\\Classes\\$scheme"
            if (WindowsRegistry.string(root, "$key\\shell\\open\\command", "") == command) continue
            fun write(path: String, value: String, data: String) {
                check(WindowsRegistry.setString(root, path, value, data)) { "Could not write $path" }
            }
            write(key, "", "URL:Smart Home Launcher")
            write(key, "URL Protocol", "")
            write("$key\\DefaultIcon", "", "\"$launcher\",0")
            write("$key\\shell\\open\\command", "", command)
            DesktopLog.i(TAG) { "Registered $scheme:// protocol handler" }
        }
    }

    private fun registerLinux(launcher: Path) {
        val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() }?.let(Path::of)
            ?: Path.of(System.getProperty("user.home"), ".local", "share")
        val applications = dataHome.resolve("applications")
        val file = applications.resolve("smarthomelauncher-url-handler.desktop")
        val content = linuxDesktopFile(launcher)
        if (Files.isRegularFile(file) && Files.readString(file) == content) return
        Files.createDirectories(applications)
        Files.writeString(file, content)
        for (scheme in SCHEMES) {
            try {
                val process = ProcessBuilder("xdg-mime", "default", file.fileName.toString(), "x-scheme-handler/$scheme")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start()
                if (process.waitFor() != 0) DesktopLog.w(TAG) { "xdg-mime ($scheme) returned ${process.exitValue()}" }
            } catch (e: IOException) {
                DesktopLog.w(TAG) { "xdg-mime unavailable: ${e.message}" }
            }
            DesktopLog.i(TAG) { "Registered $scheme:// protocol handler" }
        }
    }
}
