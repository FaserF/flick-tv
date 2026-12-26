// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Manages the Windows-exclusive `gamakay-daemon.exe` sidecar lifecycle (`127.0.0.1:17890`).
 * Adopts an already-running instance cleanly, or launches a bundled binary headlessly if present.
 */
class OmniDeskSidecarManager(
    private val port: Int = DEFAULT_PORT,
) : Closeable {
    private var managedProcess: Process? = null
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    val baseUrl: String get() = "http://127.0.0.1:$port"

    fun ensureStarted(): Boolean {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
            _running.value = false
            return false
        }
        if (isPortReachable("127.0.0.1", port)) {
            _running.value = true
            DesktopLog.i(TAG) { "Adopted existing OmniDesk daemon on :$port" }
            return true
        }
        val exe = findBundledExecutable()
        if (exe == null) {
            DesktopLog.i(TAG) { "OmniDesk daemon binary not bundled; running in fallback mode" }
            _running.value = false
            return false
        }
        return runCatching {
            val pb = ProcessBuilder(exe.toAbsolutePath().toString())
                .directory(exe.parent.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
            managedProcess = pb.start()
            Thread.sleep(600L)
            val reachable = isPortReachable("127.0.0.1", port)
            _running.value = reachable
            DesktopLog.i(TAG) { "Started OmniDesk sidecar from $exe (reachable=$reachable)" }
            reachable
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed to start OmniDesk sidecar" }
            _running.value = false
        }.getOrDefault(false)
    }

    fun isReachable(): Boolean = isPortReachable("127.0.0.1", port).also { _running.value = it }

    private fun findBundledExecutable(): Path? {
        val candidates = listOfNotNull(
            System.getProperty("compose.application.resources.dir")?.let { Path.of(it, "omnidesk", "gamakay-daemon.exe") },
            Path.of(System.getProperty("user.dir"), "omnidesk", "gamakay-daemon.exe"),
            System.getenv("LOCALAPPDATA")?.let { Path.of(it, "OmniDesk", "gamakay-daemon.exe") },
        )
        return candidates.firstOrNull { Files.isRegularFile(it) }
    }

    private fun isPortReachable(host: String, targetPort: Int): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, targetPort), 300)
            true
        }
    }.getOrDefault(false)

    override fun close() {
        managedProcess?.let { proc ->
            runCatching {
                proc.destroy()
                if (!proc.waitFor(2, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                }
                DesktopLog.i(TAG) { "Stopped managed OmniDesk sidecar" }
            }
        }
        managedProcess = null
        _running.value = false
    }

    companion object {
        const val DEFAULT_PORT = 17890
        private const val TAG = "OmniDeskSidecar"
    }
}
