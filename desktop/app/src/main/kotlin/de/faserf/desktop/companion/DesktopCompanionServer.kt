package de.faserf.desktop.companion

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.DesktopLog
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * Lightweight JDK HTTP Companion Server for Windows Desktop (:8765).
 * Implements the unified Smart Home Launcher Companion v2 contract so
 * FaserF/ha-smarthome-launcher discovers and controls Windows Desktop natively.
 */
class DesktopCompanionServer(
    private val port: Int = DEFAULT_PORT,
    private val deviceId: String,
    private val deviceName: String = InetAddress.getLocalHost().hostName.ifBlank { "Windows Desktop" },
    private val launcherVersion: String = "8.6.0",
    private val onProvisionHa: (JSONObject) -> Unit = {},
    private val onDeprovisionHa: () -> Unit = {},
    private val onRemoteKey: (String) -> Boolean = { true },
    private val onUpdatesQuery: () -> JSONArray = { JSONArray() },
    private val onUpdateCheck: () -> Unit = {},
    private val onUpdateInstall: (String, String?) -> JSONObject = { id, _ ->
        JSONObject().put("ok", true).put("id", id)
    },
    private val onSettingsSnapshot: () -> JSONObject = { JSONObject() },
    private val onSettingsPatch: (JSONObject) -> JSONObject = { JSONObject().put("ok", true) },
    private val onOmniDeskStatus: () -> JSONObject = { JSONObject().put("ok", true) },
    private val onOmniDeskCommand: (String, JSONObject) -> JSONObject = { action, _ ->
        JSONObject().put("ok", false).put("action", action)
    },
    private val onAmbilightStatus: () -> JSONObject = { JSONObject().put("ok", true) },
    private val onAmbilightConfig: (JSONObject) -> JSONObject = { JSONObject().put("ok", true) },
    private val telegramApprovalRequiredProvider: () -> Boolean = { true },
    private val onPermissionsQuery: () -> JSONObject = {
        de.faserf.desktop.windows.LauncherWindowsSupport.inspectPermissions().toJson()
    },
    private val onSystemAction: (String, JSONObject) -> JSONObject = { action, params ->
        de.faserf.desktop.windows.WindowsSystemControl.executeAction(action, params)
    },
) {
    private val random = SecureRandom()
    private val tokens = ConcurrentHashMap.newKeySet<String>()
    private var server: HttpServer? = null
    private var jmdns: JmDNS? = null
    @Volatile private var activePin: String = rotatePin()
    @Volatile var nativeHaConnected: Boolean = false

    fun rotatePin(): String {
        val code = (100000 + random.nextInt(900000)).toString()
        activePin = code
        return code
    }

    fun start() {
        if (server != null) return
        val srv = HttpServer.create(InetSocketAddress(port), 0)
        srv.executor = Executors.newCachedThreadPool()
        srv.createContext("/") { ex -> handle(ex) }
        srv.start()
        server = srv
        registerMdns()
        DesktopLog.i(TAG) { "Desktop Companion server listening on :$port (device=$deviceId)" }
    }

    fun stop() {
        runCatching { jmdns?.unregisterAllServices(); jmdns?.close() }
        jmdns = null
        server?.stop(0)
        server = null
    }

    private fun registerMdns() {
        runCatching {
            val dns = JmDNS.create(InetAddress.getLocalHost())
            jmdns = dns
            val props = mapOf(
                "device_id" to deviceId,
                "device_class" to DEVICE_CLASS,
                "name" to deviceName,
                "version" to launcherVersion,
            )
            dns.registerService(ServiceInfo.create("_faserf-tv._tcp.local.", deviceName, port, 0, 0, props))
            dns.registerService(ServiceInfo.create("_faserf-launcher._tcp.local.", deviceName, port, 0, 0, props))
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "mDNS advertisement skipped" }
        }
    }

    private fun isAuthorized(ex: HttpExchange): Boolean {
        val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
        val token = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
        return token.isNotEmpty() && tokens.contains(token)
    }

    private fun readJson(ex: HttpExchange): JSONObject {
        val raw = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun sendJson(ex: HttpExchange, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun handle(ex: HttpExchange) {
        val method = ex.requestMethod.uppercase()
        val path = ex.requestURI.path
        if (method == "GET" && path == "/api/v1/info") {
            sendJson(
                ex,
                200,
                JSONObject()
                    .put("ok", true)
                    .put("device_id", deviceId)
                    .put("device_name", deviceName)
                    .put("name", deviceName)
                    .put("device_class", DEVICE_CLASS)
                    .put("launcher_version", launcherVersion)
                    .put("protocol_version", 2)
                    .put("native_ha_connected", nativeHaConnected)
                    .put("port", port)
                    .put("capabilities", JSONArray(listOf("remote", "updates", "settings_sync", "ha_provision", "omnidesk", "ambilight"))),
            )
            return
        }
        if (method == "POST" && path == "/api/v1/pair") {
            val body = readJson(ex)
            val pin = body.optString("pin").trim()
            if (pin != activePin) {
                sendJson(ex, 401, JSONObject().put("ok", false).put("error", "Invalid PIN"))
                return
            }
            val buf = ByteArray(32)
            random.nextBytes(buf)
            val token = buf.joinToString("") { "%02x".format(it) }
            tokens.add(token)
            rotatePin()
            sendJson(ex, 200, JSONObject().put("ok", true).put("token", token))
            return
        }
        if (!isAuthorized(ex)) {
            sendJson(ex, 401, JSONObject().put("ok", false).put("error", "Unauthorized"))
            return
        }
        when {
            method == "POST" && path == "/api/v1/ha/provision" -> {
                onProvisionHa(readJson(ex))
                sendJson(ex, 200, JSONObject().put("ok", true))
            }
            method == "POST" && path == "/api/v1/ha/deprovision" -> {
                onDeprovisionHa()
                nativeHaConnected = false
                sendJson(ex, 200, JSONObject().put("ok", true))
            }
            method == "GET" && path == "/api/v1/vitals" -> {
                val rt = Runtime.getRuntime()
                val usedPct = ((rt.totalMemory() - rt.freeMemory()) * 100.0 / rt.maxMemory().coerceAtLeast(1L))
                val osVitals = de.faserf.desktop.windows.WindowsSystemControl.readVitals()
                sendJson(
                    ex,
                    200,
                    JSONObject()
                        .put("ok", true)
                        .put("ram_percent", usedPct)
                        .put("screen_on", true)
                        .put("local_adb_ready", false)
                        .put("accessibility_ready", false)
                        .put("os_vitals", osVitals.toJson()),
                )
            }
            method == "GET" && path == "/api/v1/permissions" ->
                sendJson(ex, 200, onPermissionsQuery())
            method == "POST" && path.startsWith("/api/v1/system/") -> {
                val action = path.removePrefix("/api/v1/system/").trim('/')
                val body = readJson(ex)
                if (telegramApprovalRequiredProvider() && !body.optBoolean("telegram_approved", false)) {
                    sendJson(
                        ex,
                        403,
                        JSONObject()
                            .put("ok", false)
                            .put("blocked", true)
                            .put("telegram_approval_required", true)
                            .put("status", "TELEGRAM_APPROVAL_REQUIRED"),
                    )
                    return
                }
                val res = onSystemAction(action, body)
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
            method == "POST" && path == "/api/v1/remote/key" -> {
                val ok = onRemoteKey(readJson(ex).optString("key"))
                sendJson(ex, if (ok) 200 else 400, JSONObject().put("ok", ok))
            }
            method == "GET" && path == "/api/v1/updates" ->
                sendJson(ex, 200, JSONObject().put("ok", true).put("updates", onUpdatesQuery()))
            method == "POST" && path == "/api/v1/updates/check" -> {
                onUpdateCheck()
                sendJson(ex, 200, JSONObject().put("ok", true))
            }
            method == "POST" && path == "/api/v1/updates/install" -> {
                val body = readJson(ex)
                val res = onUpdateInstall(body.optString("id"), body.optString("version").ifBlank { null })
                sendJson(ex, if (res.optBoolean("ok", true)) 200 else 400, res)
            }
            method == "GET" && path == "/api/v1/settings/snapshot" ->
                sendJson(ex, 200, JSONObject().put("ok", true).put("settings", onSettingsSnapshot()))
            method == "POST" && path == "/api/v1/settings/patch" ->
                sendJson(ex, 200, onSettingsPatch(readJson(ex).optJSONObject("patch") ?: JSONObject()))
            method == "GET" && path == "/api/v1/omnidesk/status" ->
                sendJson(ex, 200, onOmniDeskStatus())
            method == "POST" && path == "/api/v1/omnidesk/command" -> {
                val body = readJson(ex)
                val action = body.optString("action")
                val params = body.optJSONObject("params") ?: body
                val res = onOmniDeskCommand(action, params)
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
            method == "POST" && path == "/api/v1/remote/input" -> {
                val body = readJson(ex)
                val approved = body.optBoolean("telegram_approved", false)
                if (!approved) {
                    sendJson(ex, 403, JSONObject().put("ok", false).put("blocked", true).put("status", "TELEGRAM_APPROVAL_REQUIRED"))
                    return
                }
                val ok = de.faserf.desktop.windows.WindowsInputInjector.inject(
                    body.optString("action"),
                    body.optJSONObject("params") ?: body,
                )
                sendJson(ex, if (ok) 200 else 400, JSONObject().put("ok", ok))
            }
            method == "GET" && path == "/api/v1/remote/frame" -> {
                val approved = ex.requestURI.query.orEmpty().contains("approved=1")
                if (!approved) {
                    sendJson(ex, 403, JSONObject().put("ok", false).put("blocked", true).put("status", "TELEGRAM_APPROVAL_REQUIRED"))
                    return
                }
                val bytes = de.faserf.desktop.windows.WindowsInputInjector.captureScreenJpeg()
                if (bytes == null) {
                    sendJson(ex, 501, JSONObject().put("ok", false).put("error", "Screen capture unavailable on this platform"))
                    return
                }
                ex.responseHeaders.set("Content-Type", "image/jpeg")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            method == "GET" && path == "/api/v1/ambilight/status" ->
                sendJson(ex, 200, onAmbilightStatus())
            method == "POST" && path == "/api/v1/ambilight/config" ->
                sendJson(ex, 200, onAmbilightConfig(readJson(ex)))
            else -> sendJson(ex, 404, JSONObject().put("ok", false).put("error", "Not found: $path"))
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        const val DEVICE_CLASS = "windows_desktop"
        private const val TAG = "DesktopCompanionServer"
    }
}
