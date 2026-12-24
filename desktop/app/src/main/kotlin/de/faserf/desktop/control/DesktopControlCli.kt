// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import com.sun.jna.Library
import com.sun.jna.Native
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import org.json.JSONObject
import java.io.FileOutputStream
import java.io.PrintStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * CLI client for `SmartHomeLauncher ctl <cmd> [json]` and `SmartHomeLauncherCtl.exe`.
 *
 * On Windows GUI subsystems, calls `Kernel32.AttachConsole(-1)` (`ATTACH_PARENT_PROCESS`)
 * so stdout/stderr appear in the invoking shell before talking to the running loopback instance.
 */
object DesktopControlCli {
    private const val ATTACH_PARENT_PROCESS = -1
    private const val TAG = "DesktopControlCli"

    private interface Kernel32Console : Library {
        fun AttachConsole(dwProcessId: Int): Boolean
    }

    fun attachParentConsoleIfNeeded() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        if (System.console() != null) return
        runCatching {
            val kernel32 = Native.load("kernel32", Kernel32Console::class.java)
            if (kernel32.AttachConsole(ATTACH_PARENT_PROCESS)) {
                val out = PrintStream(FileOutputStream("CONOUT$"), true, StandardCharsets.UTF_8)
                System.setOut(out)
                System.setErr(out)
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "AttachConsole skipped: ${err.message}" }
        }
    }

    fun execute(
        command: String,
        argsJson: String? = null,
        dataDir: Path = DesktopCache.dataDirectory(),
        timeout: Duration = Duration.ofSeconds(15),
    ): Int {
        attachParentConsoleIfNeeded()
        val controlFile = dataDir.resolve(DesktopControlServer.CONTROL_FILE_NAME)
        if (!Files.isRegularFile(controlFile)) {
            System.err.println(
                JSONObject()
                    .put("id", "ctl-1")
                    .put("ok", false)
                    .put(
                        "error",
                        JSONObject()
                            .put("code", "not_running")
                            .put("message", "Control descriptor not found at $controlFile. Start with --control-api."),
                    )
                    .toString(),
            )
            return 1
        }

        val descriptor = try {
            JSONObject(Files.readString(controlFile, StandardCharsets.UTF_8))
        } catch (e: Exception) {
            System.err.println("""{"id":"ctl-1","ok":false,"error":{"code":"bad_descriptor","message":"${e.message}"}}""")
            return 1
        }

        val port = descriptor.optInt("port", -1)
        val token = descriptor.optString("token", "")
        if (port !in 1..65535 || token.isBlank()) {
            System.err.println("""{"id":"ctl-1","ok":false,"error":{"code":"bad_descriptor","message":"Invalid port/token"}}""")
            return 1
        }

        val argsObj = if (argsJson.isNullOrBlank()) {
            JSONObject()
        } else {
            try {
                JSONObject(argsJson)
            } catch (e: Exception) {
                System.err.println("""{"id":"ctl-1","ok":false,"error":{"code":"bad_args","message":"Invalid JSON args: ${e.message}"}}""")
                return 1
            }
        }

        val body = JSONObject()
            .put("id", "ctl-1")
            .put("cmd", command)
            .put("args", argsObj)
            .toString()

        val client = HttpClient.newBuilder().connectTimeout(timeout).build()
        val request = HttpRequest.newBuilder()
            .uri(URI.create("http://${DesktopControlServer.LOOPBACK_HOST}:$port/control"))
            .timeout(timeout)
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Authorization", "Bearer $token")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build()

        return try {
            val response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            println(response.body())
            val ok = runCatching { JSONObject(response.body()).optBoolean("ok", false) }.getOrDefault(false)
            if (response.statusCode() in 200..299 && ok) 0 else 1
        } catch (e: Exception) {
            System.err.println(
                JSONObject()
                    .put("id", "ctl-1")
                    .put("ok", false)
                    .put("error", JSONObject().put("code", "transport_error").put("message", e.message ?: "request failed"))
                    .toString(),
            )
            1
        }
    }
}
