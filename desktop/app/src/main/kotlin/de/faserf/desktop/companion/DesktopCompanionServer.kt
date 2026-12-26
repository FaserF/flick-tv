// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.companion

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.remote.RemoteCompanionBridge
import de.faserf.desktop.remote.WindowsMcpServer
import de.faserf.desktop.state.DesktopRemoteAgentController
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
    private val allowLanBind: Boolean = false,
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
    private val onRemoteSettingsSchema: (() -> JSONObject)? = null,
    private val onRemoteSettingsMutate: ((JSONObject) -> JSONObject)? = null,
    var onMeshActivity: (() -> JSONObject?)? = null,
    var onMeshConnectCommand: ((JSONObject) -> JSONObject)? = null,
    var onMeshHandoff: ((JSONObject) -> JSONObject)? = null,
    var onMeshFileDrop: ((JSONObject) -> JSONObject)? = null,
    private val onOmniDeskStatus: () -> JSONObject = { JSONObject().put("ok", true) },
    private val onOmniDeskCommand: (String, JSONObject) -> JSONObject = { action, _ ->
        JSONObject().put("ok", false).put("action", action)
    },
    private val onAmbilightStatus: () -> JSONObject = { JSONObject().put("ok", true) },
    private val onAmbilightConfig: (JSONObject) -> JSONObject = { JSONObject().put("ok", true) },
    private val telegramApprovalRequiredProvider: () -> Boolean = { true },
    private val approvalTokenVerifier: (String) -> Boolean = { false },
    private val interactiveApprovalProvider: (String, JSONObject) -> Boolean = { _, _ -> false },
    private val onPermissionsQuery: () -> JSONObject = {
        de.faserf.desktop.windows.LauncherWindowsSupport.inspectPermissions().toJson()
    },
    private val onSystemAction: (String, JSONObject) -> JSONObject = { action, params ->
        de.faserf.desktop.windows.WindowsSystemControl.executeAction(action, params)
    },
    private val remoteAgentProvider: () -> DesktopRemoteAgentController? = { DesktopRemoteAgentController.activeInstance },
    private val mcpServerProvider: () -> WindowsMcpServer? = { remoteAgentProvider()?.mcpServer },
    private val remoteBridgeProvider: () -> RemoteCompanionBridge? = { remoteAgentProvider()?.companionBridge },
    private val extraBearerTokenVerifier: ((String) -> Boolean)? = { tok -> remoteAgentProvider()?.verifyBearerToken(tok) == true },
    private val mcpTokenForDelegationProvider: () -> String? = { remoteAgentProvider()?.bearerTokenForDelegation() },
    private val mcpPortProvider: () -> Int? = {
        remoteAgentProvider()?.state?.value?.let { if (it.mcpBound) it.mcpBoundPort else it.mcpPort }
    },
    private val mcpUrlProvider: () -> String? = {
        remoteAgentProvider()?.state?.value?.let { it.mcpUrl.ifBlank { it.companionMcpUrl }.ifBlank { null } }
    },
    private val policyTier2ModeProvider: () -> String? = {
        remoteAgentProvider()?.state?.value?.policy?.tier2?.approvalMode?.name
    },
    private val framePushProvider: (() -> ByteArray?)? = {
        de.faserf.desktop.windows.WindowsInputInjector.captureScreenJpeg()
    },
) {
    private val random = SecureRandom()
    private val tokens = ConcurrentHashMap.newKeySet<String>()
    private var server: HttpServer? = null
    private var serverExecutor: ExecutorService? = null
    private var wsRouter: CompanionWsRouter? = null
    private var jmdns: JmDNS? = null
    private val failedPinAttempts = AtomicInteger(0)
    private val pinLockoutUntilMs = AtomicLong(0L)
    @Volatile private var activePin: String = rotatePin()
    @Volatile var nativeHaConnected: Boolean = false
    @Volatile var boundPort: Int = port
        private set

    fun rotatePin(): String {
        val code = (100000 + random.nextInt(900000)).toString()
        activePin = code
        failedPinAttempts.set(0)
        return code
    }

    private fun isApprovalVerified(ex: HttpExchange, body: JSONObject, action: String): Boolean {
        val headerTok = ex.requestHeaders.getFirst("X-Approval-Token").orEmpty().trim()
        val bodyTok = body.optString("approval_token").trim()
        val queryTok = ex.requestURI.rawQuery.orEmpty()
            .split('&')
            .firstOrNull { it.startsWith("approval_token=") }
            ?.substringAfter('=')
            ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
            .orEmpty()
            .trim()
        val token = headerTok.ifEmpty { bodyTok.ifEmpty { queryTok } }
        if (token.isNotEmpty() && approvalTokenVerifier(token)) return true
        return interactiveApprovalProvider(action, body)
    }

    /** Returns wildcard `0.0.0.0` only when LAN bind is explicitly opted in; defaults to loopback. */
    fun resolveBindAddress(): InetAddress =
        if (allowLanBind) InetAddress.getByName("0.0.0.0") else InetAddress.getLoopbackAddress()

    fun start() {
        if (server != null) return
        val bindAddr = resolveBindAddress()
        val srv = HttpServer.create(InetSocketAddress(bindAddr, 0), 0)
        val exec = Executors.newCachedThreadPool()
        srv.executor = exec
        srv.createContext("/") { ex -> handle(ex) }
        srv.start()
        val router = CompanionWsRouter(
            listenPort = port,
            upstreamPort = srv.address.port,
            authorizeToken = ::isTokenAuthorized,
            approvalTokenVerifier = approvalTokenVerifier,
            bridgeProvider = remoteBridgeProvider,
            framePushProvider = framePushProvider,
        )
        try {
            router.start()
        } catch (err: Exception) {
            srv.stop(0)
            exec.shutdownNow()
            router.close()
            throw err
        }
        server = srv
        serverExecutor = exec
        wsRouter = router
        boundPort = router.boundPort
        registerMdns()
        DesktopLog.i(TAG) { "Desktop Companion server listening on :$boundPort (device=$deviceId)" }
    }

    fun stop() {
        runCatching { jmdns?.unregisterAllServices(); jmdns?.close() }
        jmdns = null
        wsRouter?.close()
        wsRouter = null
        server?.stop(0)
        server = null
        serverExecutor?.shutdownNow()
        serverExecutor = null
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
            dns.registerService(ServiceInfo.create("_faserf-tv._tcp.local.", deviceName, boundPort, 0, 0, props))
            dns.registerService(ServiceInfo.create("_faserf-launcher._tcp.local.", deviceName, boundPort, 0, 0, props))
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "mDNS advertisement skipped" }
        }
    }

    private fun isPairingTokenValid(candidate: String): Boolean {
        if (candidate.isEmpty()) return false
        var matched = false
        for (tok in tokens) {
            if (CompanionWsRouter.constantTimeEquals(tok, candidate)) matched = true
        }
        return matched
    }

    private fun isTokenAuthorized(candidate: String): Boolean {
        if (candidate.isEmpty()) return false
        if (isPairingTokenValid(candidate)) return true
        return extraBearerTokenVerifier?.invoke(candidate) == true
    }

    private fun extractBearer(ex: HttpExchange): String {
        val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
        return if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
    }

    private fun isAuthorized(ex: HttpExchange): Boolean = isTokenAuthorized(extractBearer(ex))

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
        if (path == "/mcp" || path.startsWith("/mcp/")) {
            val mcp = mcpServerProvider()
            if (mcp == null) {
                sendJson(ex, 503, JSONObject().put("ok", false).put("error", "MCP server unavailable"))
                return
            }
            val token = extractBearer(ex)
            val delegationToken = mcpTokenForDelegationProvider()
            val targetExchange = if (isPairingTokenValid(token) && !delegationToken.isNullOrBlank()) {
                AuthorizedMcpExchange(ex, delegationToken)
            } else {
                ex
            }
            mcp.handleHttpExchange(targetExchange)
            return
        }
        if (method == "GET" && path == "/api/v1/info") {
            val capabilities = mutableListOf("remote", "updates", "settings_sync", "ha_provision", "omnidesk", "ambilight")
            val hasRemoteAgent = mcpServerProvider() != null || remoteBridgeProvider() != null
            if (hasRemoteAgent) {
                capabilities.addAll(listOf("mcp", "remote_agent", "remote_shell", "remote_files", "remote_windows"))
            }
            val info = JSONObject()
                .put("ok", true)
                .put("device_id", deviceId)
                .put("device_name", deviceName)
                .put("name", deviceName)
                .put("device_class", DEVICE_CLASS)
                .put("launcher_version", launcherVersion)
                .put("protocol_version", 2)
                .put("native_ha_connected", nativeHaConnected)
                .put("port", boundPort)
                .put("capabilities", JSONArray(capabilities))
            mcpPortProvider()?.let { info.put("mcp_port", it) }
            mcpUrlProvider()?.let { info.put("mcp_url", it) }
            policyTier2ModeProvider()?.let { info.put("policy_tier2_mode", it) }
            sendJson(ex, 200, info)
            return
        }
        if (method == "POST" && path == "/api/v1/pair") {
            val now = System.currentTimeMillis()
            val lockUntil = pinLockoutUntilMs.get()
            if (now < lockUntil) {
                sendJson(ex, 429, JSONObject().put("ok", false).put("error", "PIN locked; retry later"))
                return
            }
            val body = readJson(ex)
            val pin = body.optString("pin").trim()
            if (!CompanionWsRouter.constantTimeEquals(activePin, pin)) {
                val attempts = failedPinAttempts.incrementAndGet()
                if (attempts >= MAX_PIN_ATTEMPTS) {
                    pinLockoutUntilMs.set(now + PIN_LOCKOUT_MS)
                    rotatePin()
                    sendJson(ex, 429, JSONObject().put("ok", false).put("error", "Too many invalid PIN attempts; PIN rotated"))
                } else {
                    sendJson(ex, 401, JSONObject().put("ok", false).put("error", "Invalid PIN"))
                }
                return
            }
            failedPinAttempts.set(0)
            pinLockoutUntilMs.set(0L)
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
                val bridge = remoteBridgeProvider()
                if (bridge != null && bridge.handleHttpExchange(ex)) {
                    return
                }
                val action = path.removePrefix("/api/v1/system/").trim('/')
                val body = readJson(ex)
                if (telegramApprovalRequiredProvider() && !isApprovalVerified(ex, body, "system:$action")) {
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
            method == "GET" && path == "/api/v1/settings/schema" -> {
                val schema = onRemoteSettingsSchema?.invoke()
                if (schema != null) sendJson(ex, 200, JSONObject().put("ok", true).put("schema", schema))
                else sendJson(ex, 503, JSONObject().put("ok", false).put("error", "Remote settings schema unavailable"))
            }
            method == "POST" && path == "/api/v1/settings/mutate" -> {
                val res = onRemoteSettingsMutate?.invoke(readJson(ex))
                    ?: JSONObject().put("ok", false).put("error", "Remote settings mutator unavailable")
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
            method == "GET" && path == "/api/v1/mesh/activity" -> {
                val act = onMeshActivity?.invoke()
                sendJson(ex, 200, JSONObject().put("ok", true).apply { if (act != null) put("activity", act) })
            }
            method == "POST" && path == "/api/v1/mesh/connect" -> {
                val res = onMeshConnectCommand?.invoke(readJson(ex))
                    ?: JSONObject().put("ok", false).put("message", "Mesh connect handler unavailable")
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
            method == "POST" && path == "/api/v1/mesh/handoff" -> {
                val res = onMeshHandoff?.invoke(readJson(ex))
                    ?: JSONObject().put("ok", false).put("message", "Mesh handoff handler unavailable")
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
            method == "POST" && path == "/api/v1/mesh/file" -> {
                val res = onMeshFileDrop?.invoke(readJson(ex))
                    ?: JSONObject().put("ok", false).put("message", "Mesh file drop handler unavailable")
                sendJson(ex, if (res.optBoolean("ok", false)) 200 else 400, res)
            }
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
                val rawBytes = ex.requestBody.use { it.readBytes() }
                val raw = rawBytes.toString(Charsets.UTF_8)
                val body = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                val bridge = remoteBridgeProvider()
                if (bridge != null && body.has("kind")) {
                    bridge.handleHttpExchange(BufferedBodyHttpExchange(ex, rawBytes))
                    return
                }
                if (telegramApprovalRequiredProvider() && !isApprovalVerified(ex, body, "remote_input")) {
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
                if (telegramApprovalRequiredProvider() && !isApprovalVerified(ex, JSONObject(), "remote_frame")) {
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
            path.startsWith("/api/v1/remote/") -> {
                val bridge = remoteBridgeProvider()
                val normalized = path.trimEnd('/')
                if (bridge != null && normalized == "/api/v1/remote/policy" && (method == "PUT" || method == "POST")) {
                    val body = readJson(ex)
                    val updated = de.faserf.desktop.remote.RemotePolicyConfig.fromJson(body, bridge.policyEngine.config)
                    bridge.policyEngine.updateConfig(updated)
                    remoteAgentProvider()?.persistAndRefreshFromBridge()
                    sendJson(
                        ex,
                        200,
                        JSONObject().put("channel", "policy").put("ok", true).put("payload", updated.toJson()),
                    )
                    return
                }
                if (bridge != null && bridge.handleHttpExchange(ex)) {
                    return
                }
                sendJson(ex, 404, JSONObject().put("ok", false).put("error", "Not found: $path"))
            }
            else -> sendJson(ex, 404, JSONObject().put("ok", false).put("error", "Not found: $path"))
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        const val DEVICE_CLASS = "windows_desktop"
        private const val TAG = "DesktopCompanionServer"
        private const val MAX_PIN_ATTEMPTS = 5
        private const val PIN_LOCKOUT_MS = 60_000L
    }
}
