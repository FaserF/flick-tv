package de.faserf.hamqtt.companion

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.BoundedInputStream
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.HttpHead
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.extractBearer
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.jsonStringList
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.parseQuery
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.readHttpHead
import de.faserf.hamqtt.companion.TvCompanionHttpHelpers.readJsonBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Lightweight, zero-dependency HTTP + RFC-6455 WebSocket server powering the
 * TV Companion Suite (offline web-app + native phone client).
 */
class TvCompanionServer(
    private val context: Context,
    private val scope: CoroutineScope,
    val auth: CompanionAuthStore,
    private val actions: TvCompanionActions,
    val port: Int = DEFAULT_PORT,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var pushJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var regListener: NsdManager.RegistrationListener? = null
    private var launcherRegListener: NsdManager.RegistrationListener? = null
    private val wsClients = CopyOnWriteArraySet<OutputStream>()

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var nativeHaConnected: Boolean = false

    var onHaProvision: ((JSONObject) -> Unit)? = null
    var onHaDeprovision: (() -> Unit)? = null
    var onUpdatesSnapshot: (() -> JSONArray)? = null
    var onUpdatesCheck: (() -> Unit)? = null
    var onUpdateInstall: ((String, String?) -> JSONObject)? = null
    var onSettingsSnapshot: (() -> JSONObject)? = null
    var onSettingsPatch: ((JSONObject) -> JSONObject)? = null
    var onRemoteSettingsSchema: (() -> JSONObject)? = null
    var onRemoteSettingsMutate: ((JSONObject) -> JSONObject)? = null
    var onMeshActivity: (() -> JSONObject?)? = null
    var onMeshConnectCommand: ((JSONObject) -> JSONObject)? = null
    var onMeshHandoff: ((JSONObject) -> JSONObject)? = null
    var onMeshFileDrop: ((JSONObject) -> JSONObject)? = null
    var onBackupExport: (() -> JSONObject)? = null
    var onBackupRestore: ((JSONObject) -> JSONObject)? = null

    fun start() {
        if (isRunning) return
        acceptJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val ss = ServerSocket(port)
                serverSocket = ss
                isRunning = true
                registerMdns()
                FaserfLogger.i("Companion", "Server listening on :$port")
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { handleClient(client) }
                }
            }.onFailure { err ->
                FaserfLogger.w("Companion", "Server start error: ${err.message}")
            }
            isRunning = false
        }
    }

    fun stop() {
        isRunning = false
        unregisterMdns()
        pushJob?.cancel()
        acceptJob?.cancel()
        wsClients.forEach { runCatching { it.close() } }
        wsClients.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    fun pairingSummaryJson(): JSONObject {
        val (pin, secret) = auth.ensureActivePairingSession()
        val ip = localLanIp()
        val baseUrl = if (ip.isNotBlank()) "http://$ip:$port" else "http://127.0.0.1:$port"
        return JSONObject()
            .put("ok", true)
            .put("running", isRunning)
            .put("port", port)
            .put("url", baseUrl)
            .put("pin", pin)
            .put("qr_url", "$baseUrl/#pair=$secret")
            .put("devices_count", auth.deviceCount())
            .put("ws_clients", wsClients.size)
    }

    fun broadcastEvent(type: String, data: JSONObject) {
        if (wsClients.isEmpty()) return
        val payload = JSONObject().put("type", type).put("data", data).toString()
        TvCompanionWsHandler.broadcastText(wsClients, payload)
    }

    private fun ensureVitalsPushLoop() {
        if (pushJob?.isActive == true || wsClients.isEmpty()) return
        pushJob = scope.launch(Dispatchers.IO) {
            while (isActive && wsClients.isNotEmpty()) {
                val payload = JSONObject().put("type", "vitals").put("data", actions.getVitalsJson()).toString()
                TvCompanionWsHandler.broadcastText(wsClients, payload)
                delay(2_000L)
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val remoteIp = sock.inetAddress?.hostAddress.orEmpty()
            val req = readHttpHead(input) ?: return
            val path = req.path.substringBefore('?')
            val query = parseQuery(req.path.substringAfter('?', ""))

            if (req.method == "OPTIONS") {
                writeJson(output, 204, "")
                return
            }

            if ((path == "/ws" || path == "/ws/cast") && req.headers["upgrade"].equals("websocket", ignoreCase = true)) {
                if (!TvCompanionHttpHelpers.isAllowedWsOrigin(req.headers, localLanIp())) {
                    writeJson(output, 403, """{"ok":false,"error":"Forbidden origin"}""")
                    return
                }
                val token = query["token"] ?: extractBearer(req.headers)
                if (auth.authenticate(token, remoteIp) == null) {
                    writeJson(output, 401, """{"ok":false,"error":"Unauthorized"}""")
                    return
                }
                val wsKey = req.headers["sec-websocket-key"].orEmpty()
                if (wsKey.isBlank()) return
                if (path == "/ws/cast") TvCompanionWsHandler.handleCastWs(sock, input, output, wsKey)
                else {
                    ensureVitalsPushLoop()
                    TvCompanionWsHandler.handleControlWs(sock, input, output, wsKey, actions, wsClients)
                }
                return
            }

            when {
                req.method == "GET" && (path == "/" || path == "/index.html") -> serveAsset(output, "companion/index.html", "text/html; charset=utf-8")
                req.method == "GET" && path == "/app.js" -> serveAsset(output, "companion/app.js", "application/javascript; charset=utf-8")
                req.method == "GET" && path == "/style.css" -> serveAsset(output, "companion/style.css", "text/css; charset=utf-8")
                req.method == "GET" && path == "/api/v1/info" -> {
                    val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
                    val devId = actions.resolveDeviceId()
                    val devName = actions.resolveDeviceName()
                    val info = JSONObject()
                        .put("ok", true)
                        .put("device_id", devId)
                        .put("device_name", devName)
                        .put("name", devName)
                        .put("device_class", if (isTv) "android_tv" else "android_mobile")
                        .put("launcher_version", runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrDefault("0.0.0"))
                        .put("protocol_version", 2)
                        .put("native_ha_connected", nativeHaConnected)
                        .put("model", Build.MODEL)
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("android", Build.VERSION.RELEASE)
                        .put("port", port)
                        .put("capabilities", org.json.JSONArray(buildList {
                            addAll(listOf("remote", "apps", "processes", "screenshot", "updates", "tweaks", "debloat", "sideload", "shell", "settings_sync", "backup", "ha_provision", "files", "learn_sendevent"))
                            if (actions.tclTv.isTclTv()) add("tcl_tv")
                        }))
                    writeJson(output, 200, info.toString())
                }
                req.method == "POST" && path == "/api/v1/pair" -> {
                    if (auth.isLockedOut()) {
                        writeJson(output, 429, JSONObject().put("ok", false).put("error", "Too many failed attempts; locked out").toString())
                        return
                    }
                    if (!auth.isPairingActive()) {
                        writeJson(output, 403, JSONObject().put("ok", false).put("error", "Pairing window closed; open pairing on TV").toString())
                        return
                    }
                    val body = readJsonBody(input, req.contentLength)
                    val cred = body.optString("pin").ifBlank { body.optString("secret") }
                    val devName = body.optString("device_name", req.headers["user-agent"].orEmpty().take(32))
                    val paired = auth.pairWithCredential(cred, devName, remoteIp)
                    if (paired == null) {
                        writeJson(output, 401, JSONObject().put("ok", false).put("error", "Invalid or expired PIN/QR code").toString())
                    } else {
                        writeJson(output, 200, JSONObject().put("ok", true).put("token", paired.bearerToken).put("device_id", paired.deviceId).put("device_name", paired.deviceName).toString())
                    }
                }
                else -> handleAuthenticatedApi(req, path, query, input, output, remoteIp)
            }
        }
    }

    private suspend fun handleAuthenticatedApi(
        req: HttpHead,
        path: String,
        query: Map<String, String>,
        input: InputStream,
        output: OutputStream,
        remoteIp: String,
    ) {
        val token = extractBearer(req.headers) ?: query["token"]
        if (auth.authenticate(token, remoteIp) == null) {
            writeJson(output, 401, JSONObject().put("ok", false).put("error", "Unauthorized").toString())
            return
        }
        val res: JSONObject = when {
            req.method == "GET" && path == "/api/v1/vitals" -> actions.getVitalsJson().put("ok", true)
            req.method == "GET" && path == "/api/v1/app_stats" -> actions.listAppStatsJson()
            req.method == "GET" && path == "/api/v1/screenshot" -> {
                val shot = actions.captureScreenshotPng()
                if (shot.isSuccess) writeBinary(output, 200, "image/png", shot.getOrThrow())
                else writeJson(output, 503, JSONObject().put("ok", false).put("error", shot.exceptionOrNull()?.message ?: "ADB screenshot unavailable").toString())
                return
            }
            req.method == "GET" && path == "/api/v1/apps" -> actions.listAppsJson()
            req.method == "POST" && path == "/api/v1/apps/launch" -> actions.launchApp(readJsonBody(input, req.contentLength).optString("package"))
            req.method == "POST" && path == "/api/v1/apps/uninstall" -> actions.uninstallApp(readJsonBody(input, req.contentLength).optString("package"))
            req.method == "GET" && path == "/api/v1/processes" -> actions.listProcessesJson()
            req.method == "POST" && path == "/api/v1/processes/stop" -> actions.stopProcess(readJsonBody(input, req.contentLength).optString("package"))
            req.method == "POST" && path == "/api/v1/remote/key" -> actions.sendKey(readJsonBody(input, req.contentLength).optString("key"))
            req.method == "POST" && path == "/api/v1/remote/text" -> actions.sendText(readJsonBody(input, req.contentLength).optString("text"))
            req.method == "POST" && path == "/api/v1/remote/pointer" -> {
                val b = readJsonBody(input, req.contentLength)
                actions.sendPointer(b.optDouble("x", 0.5).toFloat(), b.optDouble("y", 0.5).toFloat(), b.optInt("dx", 0), b.optInt("dy", 0), b.optBoolean("click", false))
            }
            req.method == "POST" && path == "/api/v1/install" -> handleStreamingInstall(req, input)
            req.method == "POST" && path == "/api/v1/install/from_path" -> {
                val rel = readJsonBody(input, req.contentLength).optString("path")
                val f = actions.resolveSafePath(rel)
                if (f != null && f.isFile) actions.installUploadedFile(f, f.name)
                else JSONObject().put("ok", false).put("error", "File not found")
            }
            req.method == "GET" && path == "/api/v1/files" -> {
                val f = query["path"]?.takeIf(String::isNotBlank)?.let(actions::resolveSafePath)
                if (f != null && f.isFile) { serveFile(output, f); return }
                actions.listFilesJson(query["path"].orEmpty())
            }
            req.method == "POST" && (path == "/api/v1/files" || path == "/api/v1/files/upload") -> {
                if (req.contentLength <= 0L || req.contentLength > TvCompanionHttpHelpers.MAX_UPLOAD_BYTES) {
                    writeJson(output, 400, """{"ok":false,"error":"Invalid or oversized upload"}""")
                    return
                }
                val dir = query["path"].orEmpty().ifBlank { "Download" }
                val name = req.headers["x-filename"] ?: query["name"] ?: "upload_${System.currentTimeMillis()}"
                actions.saveUploadedFile(dir, URLDecoder.decode(name, "UTF-8"), BoundedInputStream(input, req.contentLength))
            }
            req.method == "POST" && path == "/api/v1/learn_sendevent" -> {
                val dur = readJsonBody(input, req.contentLength).optInt("duration_s", 15)
                actions.learnSendEvent(dur)
            }
            req.method == "GET" && path == "/api/v1/files/download" -> {
                val f = actions.resolveSafePath(query["path"].orEmpty())
                if (f == null || !f.isFile) writeJson(output, 404, """{"ok":false,"error":"Not found"}""") else serveFile(output, f)
                return
            }
            req.method == "DELETE" && path == "/api/v1/files" -> actions.deleteFile(query["path"].orEmpty())
            req.method == "GET" && path == "/api/v1/debloat" -> actions.listDebloatJson()
            req.method == "POST" && path == "/api/v1/debloat/apply" -> actions.applyDebloat(jsonStringList(readJsonBody(input, req.contentLength).optJSONArray("packages")))
            req.method == "POST" && path == "/api/v1/debloat/undo" -> actions.undoDebloat(jsonStringList(readJsonBody(input, req.contentLength).optJSONArray("packages")))
            req.method == "GET" && path == "/api/v1/tweaks" -> actions.getTweaksJson()
            req.method == "POST" && path == "/api/v1/tweaks" -> {
                val b = readJsonBody(input, req.contentLength)
                val (k, v) = if (b.has("key")) {
                    b.optString("key") to b.optString("value")
                } else {
                    val firstKey = b.keys().asSequence().firstOrNull().orEmpty()
                    firstKey to (b.opt(firstKey)?.toString().orEmpty())
                }
                actions.applyTweak(k, v)
            }
            path.startsWith("/api/v1/tv/tcl/") -> {
                TvCompanionTclRoutes.handle(
                    method = req.method,
                    path = path,
                    readBody = { readJsonBody(input, req.contentLength) },
                    actions = actions,
                    broadcast = ::broadcastEvent,
                ) ?: run {
                    writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found: $path").toString())
                    return
                }
            }
            req.method == "POST" && path == "/api/v1/shell" -> actions.runShell(readJsonBody(input, req.contentLength).optString("command"))
            req.method == "GET" && path == "/api/v1/access" ->
                JSONObject().put("ok", true).put("devices", TvCompanionExtendedActions.enrichAccessDevices(auth.listDevices()))
            req.method == "POST" && path == "/api/v1/access/revoke" -> {
                val id = readJsonBody(input, req.contentLength).optString("id")
                JSONObject().put("ok", if (id == "all") { auth.revokeAll(); true } else auth.revoke(id))
            }
            req.method == "POST" && path == "/api/v1/ha/provision" -> {
                val body = readJsonBody(input, req.contentLength)
                onHaProvision?.invoke(body)
                nativeHaConnected = true
                JSONObject().put("ok", true)
            }
            req.method == "POST" && path == "/api/v1/ha/deprovision" -> {
                onHaDeprovision?.invoke()
                nativeHaConnected = false
                JSONObject().put("ok", true)
            }
            req.method == "GET" && path == "/api/v1/updates" -> {
                val raw = onUpdatesSnapshot?.invoke() ?: org.json.JSONArray()
                val filtered = org.json.JSONArray()
                for (i in 0 until raw.length()) {
                    val item = raw.optJSONObject(i) ?: continue
                    val src = item.optString("source").lowercase()
                    if (src != "ha_fleet" && src != "home_assistant" && !item.optString("id").startsWith("ha_fleet:")) {
                        filtered.put(item)
                    }
                }
                JSONObject().put("ok", true).put("updates", filtered)
            }
            req.method == "POST" && path == "/api/v1/updates/check" -> {
                onUpdatesCheck?.invoke()
                JSONObject().put("ok", true)
            }
            req.method == "POST" && path == "/api/v1/updates/install" -> {
                val b = readJsonBody(input, req.contentLength)
                onUpdateInstall?.invoke(b.optString("id"), b.optString("version").ifBlank { null })
                    ?: JSONObject().put("ok", false).put("error", "Update handler unavailable")
            }
            req.method == "GET" && path == "/api/v1/settings/snapshot" -> JSONObject().put("ok", true).put("settings", onSettingsSnapshot?.invoke() ?: JSONObject())
            req.method == "POST" && path == "/api/v1/settings/patch" -> onSettingsPatch?.invoke(readJsonBody(input, req.contentLength).optJSONObject("patch") ?: JSONObject()) ?: JSONObject().put("ok", true)
            req.method == "GET" && path == "/api/v1/settings/schema" -> {
                val schema = onRemoteSettingsSchema?.invoke()
                if (schema != null) JSONObject().put("ok", true).put("schema", schema)
                else JSONObject().put("ok", false).put("error", "Remote settings schema provider unavailable")
            }
            req.method == "POST" && path == "/api/v1/settings/mutate" -> {
                val body = readJsonBody(input, req.contentLength)
                onRemoteSettingsMutate?.invoke(body)
                    ?: JSONObject().put("ok", false).put("error", "Remote settings mutator unavailable")
            }
            req.method == "GET" && path == "/api/v1/mesh/activity" -> {
                val act = onMeshActivity?.invoke()
                JSONObject().put("ok", true).apply { if (act != null) put("activity", act) }
            }
            req.method == "POST" && path == "/api/v1/mesh/connect" -> {
                onMeshConnectCommand?.invoke(readJsonBody(input, req.contentLength))
                    ?: JSONObject().put("ok", false).put("message", "Mesh connect handler unavailable")
            }
            req.method == "POST" && path == "/api/v1/mesh/handoff" -> {
                onMeshHandoff?.invoke(readJsonBody(input, req.contentLength))
                    ?: JSONObject().put("ok", false).put("message", "Mesh handoff handler unavailable")
            }
            req.method == "POST" && path == "/api/v1/mesh/file" -> {
                onMeshFileDrop?.invoke(readJsonBody(input, req.contentLength))
                    ?: JSONObject().put("ok", false).put("message", "Mesh file drop handler unavailable")
            }
            req.method == "POST" && path == "/api/v1/backup/export" -> onBackupExport?.invoke() ?: JSONObject().put("ok", false).put("error", "Backup handler unavailable")
            req.method == "POST" && path == "/api/v1/backup/restore" -> onBackupRestore?.invoke(readJsonBody(input, req.contentLength)) ?: JSONObject().put("ok", false).put("error", "Restore handler unavailable")
            else -> {
                writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found: $path").toString())
                return
            }
        }
        writeJson(output, if (res.optBoolean("ok", true)) 200 else 400, res.toString())
    }

    private suspend fun handleStreamingInstall(req: HttpHead, input: InputStream): JSONObject {
        if (req.contentLength <= 0L || req.contentLength > TvCompanionHttpHelpers.MAX_UPLOAD_BYTES) {
            return JSONObject().put("ok", false).put("error", "Invalid or oversized APK upload")
        }
        val rawName = req.headers["x-filename"]?.let { URLDecoder.decode(it, "UTF-8") } ?: "sideload.apk"
        val safeName = File(rawName).name.ifBlank { "sideload.apk" }
        val tmp = File(context.cacheDir, "companion_upload_${System.currentTimeMillis()}_$safeName")
        return try {
            tmp.outputStream().buffered().use { out -> BoundedInputStream(input, req.contentLength).copyTo(out) }
            actions.installUploadedFile(tmp, safeName)
        } finally {
            tmp.delete()
        }
    }

    private fun registerMdns() {
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as NsdManager
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "SmartTV-${Build.MODEL.take(18)}"
                serviceType = SERVICE_TYPE
                setPort(port)
            }
            val launcherInfo = NsdServiceInfo().apply {
                val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
                serviceName = "SmartHomeLauncher-${Build.MODEL.take(18)}"
                serviceType = "_faserf-launcher._tcp."
                setPort(port)
                setAttribute("device_class", if (isTv) "android_tv" else "android_mobile")
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            regListener = listener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            val launcherListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            launcherRegListener = launcherListener
            runCatching { mgr.registerService(launcherInfo, NsdManager.PROTOCOL_DNS_SD, launcherListener) }
        }
    }

    private fun unregisterMdns() {
        runCatching { regListener?.let { nsdManager?.unregisterService(it) } }
        regListener = null
        runCatching { launcherRegListener?.let { nsdManager?.unregisterService(it) } }
        launcherRegListener = null
    }

    private fun serveAsset(output: OutputStream, assetPath: String, contentType: String) {
        val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            writeJson(output, 404, """{"ok":false,"error":"Asset missing"}""")
            return
        }
        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nContent-Security-Policy: default-src 'self'; style-src 'self' 'unsafe-inline'\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun serveFile(output: OutputStream, file: File) {
        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=\"${file.name.replace("\"", "")}\"\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        file.inputStream().buffered().use { it.copyTo(output) }
        output.flush()
    }

    private fun writeBinary(output: OutputStream, code: Int, contentType: String, bytes: ByteArray) {
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun writeJson(output: OutputStream, code: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val status = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 429 -> "Too Many Requests"; 503 -> "Service Unavailable"; else -> "Error" }
        val hdr = "HTTP/1.1 $code $status\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }

    private fun localLanIp(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress.orEmpty()
    }.getOrDefault("")

    companion object {
        const val DEFAULT_PORT = 8765
        const val SERVICE_TYPE = "_faserf-tv._tcp."
        fun computeWebSocketAccept(clientKey: String): String = TvCompanionWsHandler.computeAccept(clientKey)
    }
}
