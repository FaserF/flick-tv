package de.faserf.desktop.players

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.windows.WindowsRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

enum class ExternalPlayerPlatform { WINDOWS, LINUX }

enum class ExternalLaunchStatus { LAUNCHED, NOT_INSTALLED }

/** Outcome returned to callers when an external player finishes (or fallback sync triggers). */
data class ExternalPlaybackResult(val completed: Boolean, val positionMs: Long? = null)

sealed class ExternalPlayerAttempt {
    data class Command(val command: List<String>) : ExternalPlayerAttempt()
    data class OpenUrl(val url: String, val checkHandler: Boolean = true) : ExternalPlayerAttempt()
}

data class ExternalPlayerLaunch(
    val streamUrl: String,
    val attempts: List<ExternalPlayerAttempt>,
    val initialPositionMs: Long = 0L,
)

/** Known external desktop players and their default launch candidates. */
enum class KnownDesktopPlayer(val id: String, val displayName: String) {
    VLC("vlc", "VLC"),
    MPV("mpv", "mpv"),
    MPC_HC("mpc_hc", "MPC-HC"),
    POTPLAYER("potplayer", "PotPlayer"),
    SYSTEM_DEFAULT("system_default", "System Default"),
    ;

    fun attempts(
        platform: ExternalPlayerPlatform,
        url: String,
        env: Map<String, String> = System.getenv(),
    ): List<ExternalPlayerAttempt> = when (this) {
        SYSTEM_DEFAULT -> listOf(ExternalPlayerAttempt.OpenUrl(url, checkHandler = false))
        VLC -> when (platform) {
            ExternalPlayerPlatform.WINDOWS -> listOfNotNull(
                env["ProgramFiles"]?.let { ExternalPlayerAttempt.Command(listOf("$it\\VideoLAN\\VLC\\vlc.exe", url)) },
                env["ProgramFiles(x86)"]?.let { ExternalPlayerAttempt.Command(listOf("$it\\VideoLAN\\VLC\\vlc.exe", url)) },
                ExternalPlayerAttempt.Command(listOf("vlc", url)),
            )
            ExternalPlayerPlatform.LINUX -> listOf(ExternalPlayerAttempt.Command(listOf("vlc", url)))
        }
        MPV -> listOf(ExternalPlayerAttempt.Command(listOf("mpv", url)))
        MPC_HC -> when (platform) {
            ExternalPlayerPlatform.WINDOWS -> listOfNotNull(
                env["ProgramFiles"]?.let { ExternalPlayerAttempt.Command(listOf("$it\\MPC-HC\\mpc-hc64.exe", url)) },
                env["ProgramFiles(x86)"]?.let { ExternalPlayerAttempt.Command(listOf("$it\\MPC-HC\\mpc-hc.exe", url)) },
                ExternalPlayerAttempt.Command(listOf("mpc-hc64", url)),
            )
            ExternalPlayerPlatform.LINUX -> emptyList()
        }
        POTPLAYER -> when (platform) {
            ExternalPlayerPlatform.WINDOWS -> listOf(
                ExternalPlayerAttempt.OpenUrl("potplayer://$url", checkHandler = true),
                ExternalPlayerAttempt.Command(listOf("PotPlayerMini64", url)),
            )
            ExternalPlayerPlatform.LINUX -> emptyList()
        }
    }

    companion object {
        fun findById(id: String): KnownDesktopPlayer? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** Optional observer invoked after each external player launch attempt. */
fun interface ExternalPlayersObserver {
    fun externalPlayerLaunched(started: ExternalPlayerAttempt?, status: ExternalLaunchStatus)
}

/** Host probe/launcher abstraction enabling deterministic testing without spawning real players. */
interface DesktopSystem {
    val platform: ExternalPlayerPlatform
    val environment: Map<String, String>
    suspend fun commandExists(command: String): Boolean
    suspend fun fileExists(path: String): Boolean
    fun handles(scheme: String): Boolean
    fun start(command: List<String>): Boolean
    fun open(url: String): Boolean

    class Real(windows: Boolean = System.getProperty("os.name").startsWith("Windows")) : DesktopSystem {
        override val platform: ExternalPlayerPlatform =
            if (windows) ExternalPlayerPlatform.WINDOWS else ExternalPlayerPlatform.LINUX
        private val isWindows = platform == ExternalPlayerPlatform.WINDOWS

        override val environment: Map<String, String> = System.getenv()

        override suspend fun commandExists(command: String): Boolean = withContext(Dispatchers.IO) {
            val lookup = if (isWindows) {
                listOf("where.exe", command)
            } else {
                listOf("sh", "-c", "command -v \"\$1\" >/dev/null 2>&1", "sh-command-probe", command)
            }
            probe(lookup) != null
        }

        override suspend fun fileExists(path: String): Boolean = withContext(Dispatchers.IO) { File(path).isFile }

        override fun handles(scheme: String): Boolean = if (isWindows) {
            try {
                WindowsRegistry.string(WindowsRegistry.Root.CLASSES_ROOT, "$scheme\\shell\\open\\command", "") != null
            } catch (e: IllegalStateException) {
                DesktopLog.w(TAG, e) { "Reading the $scheme handler failed" }
                false
            }
        } else {
            probe(listOf("xdg-mime", "query", "default", "x-scheme-handler/$scheme"))?.isNotBlank() == true
        }

        override fun start(command: List<String>): Boolean {
            val program = command.firstOrNull() ?: return false
            if (isWindows && isBatchFile(program)) {
                DesktopLog.w(TAG) { "Refusing batch file $program to prevent cmd.exe metacharacter injection" }
                return false
            }
            return try {
                val args = if (isWindows) command.drop(1).map(::windowsArgument) else command.drop(1)
                ProcessBuilder(listOf(program) + args)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                    .outputStream.close()
                DesktopLog.i(TAG) { "Started external player $program" }
                true
            } catch (e: IOException) {
                DesktopLog.d(TAG) { "$program didn't start: ${e.javaClass.simpleName}" }
                false
            }
        }

        override fun open(url: String): Boolean = try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                true
            } else {
                false
            }
        } catch (e: Exception) {
            DesktopLog.w(TAG, e) { "Opening URL with system handler failed" }
            false
        }

        private companion object {
            const val TAG = "ExternalPlayers"
        }
    }

    companion object {
        /** Detects `.bat`/`.cmd` files (including Windows trailing dot/space trimming). */
        fun isBatchFile(program: String): Boolean {
            val name = program.trimEnd('.', ' ')
            return name.endsWith(".bat", ignoreCase = true) || name.endsWith(".cmd", ignoreCase = true)
        }
    }
}

/**
 * Launches external desktop video players (VLC, mpv, MPC-HC, PotPlayer, or system default).
 * Never logs stream URLs or command lines since stream URLs carry authentication tokens.
 */
class DesktopPlayerApps(
    private val system: DesktopSystem,
    private val observer: ExternalPlayersObserver? = null,
) {
    val platform: ExternalPlayerPlatform get() = system.platform

    suspend fun launch(
        launch: ExternalPlayerLaunch,
        ended: (ExternalPlaybackResult) -> Unit = {},
    ): ExternalLaunchStatus = withContext(Dispatchers.IO) {
        val started = launch.attempts.firstOrNull(::tryAttempt)
        val status = if (started != null) ExternalLaunchStatus.LAUNCHED else ExternalLaunchStatus.NOT_INSTALLED
        DesktopLog.i(TAG) { "${started ?: "No attempt"} of ${launch.attempts.size} started" }
        observer?.externalPlayerLaunched(started, status)
        // Desktop external players do not report live playback position back; trigger fallback sync hook.
        if (status == ExternalLaunchStatus.LAUNCHED) ended(ExternalPlaybackResult(completed = false, positionMs = null))
        status
    }

    private fun tryAttempt(attempt: ExternalPlayerAttempt): Boolean = when (attempt) {
        is ExternalPlayerAttempt.OpenUrl -> {
            val scheme = attempt.url.substringBefore(':', "")
            if (attempt.checkHandler && !system.handles(scheme)) false else system.open(attempt.url)
        }
        is ExternalPlayerAttempt.Command -> system.start(attempt.command)
    }

    private companion object {
        const val TAG = "ExternalPlayers"
    }
}

/** Quotes an argument per `CommandLineToArgvW` rules so embedded quotes/backslashes never split arguments. */
fun windowsArgument(argument: String): String {
    if (argument.isNotEmpty() && argument.none { it == '"' || it.isWhitespace() }) return argument
    return buildString {
        append('"')
        var backslashes = 0
        for (c in argument) {
            if (c == '\\') {
                backslashes++
                continue
            }
            repeat(if (c == '"') 2 * backslashes + 1 else backslashes) { append('\\') }
            append(c)
            backslashes = 0
        }
        repeat(2 * backslashes) { append('\\') }
        append('"')
    }
}

/** Runs a probe command with a bounded timeout, forcibly killing hung processes. */
fun probe(command: List<String>, timeoutSeconds: Long = 5): String? {
    val process = try {
        ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (_: IOException) {
        return null
    }
    process.outputStream.close()
    if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return null
    }
    return process.inputStream.bufferedReader().use { it.readText() }.takeIf { process.exitValue() == 0 }
}
