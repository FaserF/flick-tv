// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors

/**
 * Loopback-only HTTP control server for E2E automation and `SmartHomeLauncherctl`.
 *
 * Disabled by default; enabled via `--control-api [port]` or `SMARTHOME_CONTROL_API=1`.
 * Binds strictly to `127.0.0.1` and persists an ephemeral Bearer token to `<dataDir>/control.json`
 * with user-only ACL permissions.
 */
class DesktopControlServer(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val requestedPort: Int = 0,
    private val appVersion: String = "0.5.0",
    private val handler: (requestJson: String) -> String,
) : Closeable {
    private var server: HttpServer? = null
    private var tokenBytes: ByteArray = ByteArray(0)
    private var executor: java.util.concurrent.ExecutorService? = null

    val controlFile: Path = dataDir.resolve(CONTROL_FILE_NAME)

    @Volatile
    var boundPort: Int = -1
        private set

    fun start(): Int {
        if (server != null) return boundPort
        val loopback = InetAddress.getByName(LOOPBACK_HOST)
        val rawToken = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(rawToken)
        tokenBytes = token.toByteArray(StandardCharsets.UTF_8)

        val httpServer = HttpServer.create(InetSocketAddress(loopback, requestedPort), 0)
        val pool = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "smarthome-control-api").apply { isDaemon = true }
        }
        httpServer.executor = pool
        httpServer.createContext("/health") { exchange ->
            if (exchange.requestMethod != "GET") {
                sendJson(exchange, 405, """{"ok":false,"error":{"code":"method_not_allowed","message":"Use GET"}}""")
                return@createContext
            }
            sendJson(exchange, 200, """{"ok":true,"service":"smarthomelauncher-control"}""")
        }
        httpServer.createContext("/control") { exchange -> handleControl(exchange) }
        httpServer.start()

        server = httpServer
        executor = pool
        boundPort = httpServer.address.port

        writeControlDescriptor(token, boundPort)
        DesktopLog.i(TAG) { "Control API listening on $LOOPBACK_HOST:$boundPort (descriptor: $controlFile)" }
        return boundPort
    }

    private fun handleControl(exchange: HttpExchange) {
        if (exchange.requestMethod != "POST") {
            sendJson(exchange, 405, errorJson("method_not_allowed", "Use POST /control"))
            return
        }
        if (!isAuthorized(exchange)) {
            sendJson(exchange, 401, errorJson("unauthorized", "Missing or invalid Bearer token"))
            return
        }
        val body = try {
            exchange.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } catch (e: IOException) {
            DesktopLog.w(TAG, e) { "Failed to read control request body" }
            sendJson(exchange, 400, errorJson("bad_request", "Could not read body"))
            return
        }
        val response = try {
            handler(body)
        } catch (e: Exception) {
            DesktopLog.e(TAG, e) { "Control handler threw exception" }
            errorJson("internal_error", e.message ?: e::class.java.simpleName)
        }
        sendJson(exchange, 200, response)
    }

    private fun isAuthorized(exchange: HttpExchange): Boolean {
        val header = exchange.requestHeaders.getFirst("Authorization") ?: return false
        if (!header.startsWith("Bearer ", ignoreCase = false)) return false
        val provided = header.removePrefix("Bearer ").trim().toByteArray(StandardCharsets.UTF_8)
        return tokenBytes.isNotEmpty() && MessageDigest.isEqual(tokenBytes, provided)
    }

    private fun sendJson(exchange: HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun writeControlDescriptor(token: String, port: Int) {
        DesktopCache.createPrivateDirectories(dataDir)
        val payload = JSONObject()
            .put("host", LOOPBACK_HOST)
            .put("port", port)
            .put("url", "http://$LOOPBACK_HOST:$port/control")
            .put("token", token)
            .put("pid", ProcessHandle.current().pid())
            .put("version", appVersion)
            .toString(2)
        Files.writeString(controlFile, payload, StandardCharsets.UTF_8)
        restrictFileToCurrentUser(controlFile)
    }

    override fun close() {
        server?.stop(0)
        server = null
        executor?.shutdownNow()
        executor = null
        boundPort = -1
        tokenBytes = ByteArray(0)
        try {
            Files.deleteIfExists(controlFile)
        } catch (e: IOException) {
            DesktopLog.w(TAG, e) { "Could not remove $controlFile on shutdown" }
        }
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val CONTROL_FILE_NAME = "control.json"
        const val ENV_ENABLE = "SMARTHOME_CONTROL_API"
        private const val TOKEN_BYTES = 32
        private const val TAG = "DesktopControlServer"

        fun isEnabledByEnv(env: (String) -> String? = System::getenv): Boolean {
            val raw = env(ENV_ENABLE)?.trim()?.lowercase() ?: return false
            return raw == "1" || raw == "true" || raw == "yes"
        }

        private fun errorJson(code: String, message: String): String =
            JSONObject()
                .put("id", JSONObject.NULL)
                .put("ok", false)
                .put("error", JSONObject().put("code", code).put("message", message))
                .toString()

        internal fun restrictFileToCurrentUser(file: Path) {
            val os = System.getProperty("os.name").orEmpty()
            if (os.startsWith("Windows")) {
                val user = System.getenv("USERNAME")?.takeIf { it.isNotBlank() } ?: return
                val domain = System.getenv("USERDOMAIN")?.takeIf { it.isNotBlank() }
                val principal = if (domain != null) "$domain\\$user" else user
                try {
                    val proc = ProcessBuilder(
                        "icacls",
                        file.toAbsolutePath().toString(),
                        "/inheritance:r",
                        "/grant:r",
                        "${principal}:(R,W)",
                    ).redirectErrorStream(true).start()
                    val exit = proc.waitFor()
                    if (exit != 0) {
                        DesktopLog.w(TAG) { "icacls returned $exit for $file" }
                    }
                } catch (e: Exception) {
                    DesktopLog.w(TAG, e) { "Failed to apply user-only ACL to $file" }
                }
            } else {
                try {
                    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
                } catch (_: UnsupportedOperationException) {
                    // Non-POSIX filesystem; parent directory is already created private when possible.
                } catch (e: IOException) {
                    DesktopLog.w(TAG, e) { "Could not chmod 600 $file" }
                }
            }
        }
    }
}
