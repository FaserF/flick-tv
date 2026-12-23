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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Lightweight, zero-dependency HTTP + RFC-6455 WebSocket server powering the
 * Tellyscope-style TV Companion Suite (offline web-app + native phone client).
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
    private val wsClients = CopyOnWriteArraySet<OutputStream>()

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start() {
        if (isRunning) return
        acceptJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val ss = ServerSocket(port)
                serverSocket = ss
                isRunning = true
                registerMdns()
                FaserfLogger.i("Companion", "Server listening on :$port")
                startVitalsPushLoop()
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

    private fun startVitalsPushLoop() {
        pushJob?.cancel()
        pushJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (wsClients.isNotEmpty()) {
                    val payload = JSONObject().put("type", "vitals").put("data", actions.getVitalsJson()).toString()
                    broadcastWsText(payload)
                }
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

            if (path == "/ws" && req.headers["upgrade"].equals("websocket", ignoreCase = true)) {
                val token = query["token"] ?: extractBearer(req.headers)
                if (auth.authenticate(token, remoteIp) == null) {
                    writeJson(output, 401, """{"ok":false,"error":"Unauthorized"}""")
                    return
                }
                val wsKey = req.headers["sec-websocket-key"].orEmpty()
                if (wsKey.isBlank()) return
                handleWebSocket(sock, input, output, wsKey)
                return
            }

            when {
                req.method == "GET" && (path == "/" || path == "/index.html") -> serveAsset(output, "companion/index.html", "text/html; charset=utf-8")
                req.method == "GET" && path == "/app.js" -> serveAsset(output, "companion/app.js", "application/javascript; charset=utf-8")
                req.method == "GET" && path == "/style.css" -> serveAsset(output, "companion/style.css", "text/css; charset=utf-8")
                req.method == "GET" && path == "/api/v1/info" -> {
                    val info = JSONObject()
                        .put("ok", true)
                        .put("name", actions.getVitalsJson().optString("device_name", Build.MODEL))
                        .put("model", Build.MODEL)
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("android", Build.VERSION.RELEASE)
                        .put("port", port)
                    writeJson(output, 200, info.toString())
                }
                req.method == "POST" && path == "/api/v1/pair" -> {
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
            req.method == "GET" && path == "/api/v1/files" -> actions.listFilesJson(query["path"].orEmpty())
            req.method == "POST" && path == "/api/v1/files/upload" -> {
                val dir = query["path"].orEmpty().ifBlank { "Download" }
                val name = req.headers["x-filename"] ?: query["name"] ?: "upload_${System.currentTimeMillis()}"
                val limited = BoundedInputStream(input, req.contentLength)
                actions.saveUploadedFile(dir, URLDecoder.decode(name, "UTF-8"), limited)
            }
            req.method == "GET" && path == "/api/v1/files/download" -> {
                val f = actions.resolveSafePath(query["path"].orEmpty())
                if (f == null || !f.isFile) {
                    writeJson(output, 404, """{"ok":false,"error":"Not found"}""")
                } else {
                    serveFile(output, f)
                }
                return
            }
            req.method == "DELETE" && path == "/api/v1/files" -> actions.deleteFile(query["path"].orEmpty())
            req.method == "GET" && path == "/api/v1/debloat" -> actions.listDebloatJson()
            req.method == "POST" && path == "/api/v1/debloat/apply" -> actions.applyDebloat(jsonStringList(readJsonBody(input, req.contentLength).optJSONArray("packages")))
            req.method == "POST" && path == "/api/v1/debloat/undo" -> actions.undoDebloat(jsonStringList(readJsonBody(input, req.contentLength).optJSONArray("packages")))
            req.method == "GET" && path == "/api/v1/tweaks" -> actions.getTweaksJson()
            req.method == "POST" && path == "/api/v1/tweaks" -> {
                val b = readJsonBody(input, req.contentLength)
                actions.applyTweak(b.optString("key"), b.optString("value"))
            }
            req.method == "POST" && path == "/api/v1/shell" -> actions.runShell(readJsonBody(input, req.contentLength).optString("command"))
            req.method == "GET" && path == "/api/v1/access" -> JSONObject().put("ok", true).put("devices", auth.listDevices())
            req.method == "POST" && path == "/api/v1/access/revoke" -> {
                val id = readJsonBody(input, req.contentLength).optString("id")
                JSONObject().put("ok", if (id == "all") { auth.revokeAll(); true } else auth.revoke(id))
            }
            else -> {
                writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found: $path").toString())
                return
            }
        }
        writeJson(output, if (res.optBoolean("ok", true)) 200 else 400, res.toString())
    }

    private suspend fun handleStreamingInstall(req: HttpHead, input: InputStream): JSONObject {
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

    private suspend fun handleWebSocket(sock: Socket, input: InputStream, output: OutputStream, wsKey: String) {
        val accept = computeWebSocketAccept(wsKey)
        val headers = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
        sock.soTimeout = 0
        wsClients.add(output)
        try {
            sendWsText(output, JSONObject().put("type", "vitals").put("data", actions.getVitalsJson()).toString())
            while (true) {
                val frame = readWsFrame(input) ?: break
                if (frame.opcode == 8) break
                if (frame.opcode == 9) { sendWsFrame(output, 10, frame.payload); continue }
                if (frame.opcode != 1) continue
                val msg = runCatching { JSONObject(frame.payload.toString(Charsets.UTF_8)) }.getOrNull() ?: continue
                val reply = when (msg.optString("type")) {
                    "key" -> actions.sendKey(msg.optString("key"))
                    "text" -> actions.sendText(msg.optString("text"))
                    "pointer" -> actions.sendPointer(msg.optDouble("x", 0.5).toFloat(), msg.optDouble("y", 0.5).toFloat(), msg.optInt("dx", 0), msg.optInt("dy", 0), msg.optBoolean("click", false))
                    "launch" -> actions.launchApp(msg.optString("package"))
                    "ping" -> JSONObject().put("ok", true).put("type", "pong")
                    else -> JSONObject().put("ok", false)
                }
                sendWsText(output, JSONObject().put("type", "ack").put("data", reply).toString())
            }
        } finally {
            wsClients.remove(output)
        }
    }

    private fun broadcastWsText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        wsClients.forEach { out ->
            runCatching { synchronized(out) { sendWsFrame(out, 1, bytes) } }
                .onFailure { wsClients.remove(out) }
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
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            regListener = listener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterMdns() {
        runCatching { regListener?.let { nsdManager?.unregisterService(it) } }
        regListener = null
    }

    private fun serveAsset(output: OutputStream, assetPath: String, contentType: String) {
        val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            writeJson(output, 404, """{"ok":false,"error":"Asset missing"}""")
            return
        }
        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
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

    private fun writeJson(output: OutputStream, code: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val status = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Error" }
        val hdr = "HTTP/1.1 $code $status\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: Authorization, Content-Type, X-Filename\r\nAccess-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\nConnection: close\r\n\r\n"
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

    private data class HttpHead(val method: String, val path: String, val headers: Map<String, String>, val contentLength: Long)
    private data class WsFrame(val opcode: Int, val payload: ByteArray)

    private fun readHttpHead(input: InputStream): HttpHead? {
        val buf = ByteArrayOutputStream()
        var prev = 0
        var state = 0
        while (buf.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) break
            prev = b
        }
        val lines = buf.toString("ISO_8859_1").split("\r\n").filter { it.isNotEmpty() }
        val reqParts = lines.firstOrNull()?.split(" ") ?: return null
        if (reqParts.size < 2) return null
        val headers = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        return HttpHead(reqParts[0].uppercase(), reqParts[1], headers, headers["content-length"]?.toLongOrNull() ?: 0L)
    }

    private fun readJsonBody(input: InputStream, length: Long): JSONObject {
        if (length <= 0L || length > 1_048_576L) return JSONObject()
        val buf = ByteArray(length.toInt())
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n <= 0) break
            read += n
        }
        return runCatching { JSONObject(String(buf, 0, read, Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    private fun readWsFrame(input: InputStream): WsFrame? {
        val b1 = input.read(); if (b1 == -1) return null
        val b2 = input.read(); if (b2 == -1) return null
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        var len = (b2 and 0x7F).toLong()
        if (len == 126L) len = (((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)).toLong()
        else if (len == 127L) {
            len = 0L; repeat(8) { len = (len shl 8) or (input.read().toLong() and 0xFF) }
        }
        if (len < 0L || len > 1_048_576L) return null
        val mask = if (masked) ByteArray(4) { input.read().toByte() } else null
        val payload = ByteArray(len.toInt())
        var off = 0
        while (off < payload.size) {
            val n = input.read(payload, off, payload.size - off)
            if (n <= 0) return null
            off += n
        }
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        return WsFrame(opcode, payload)
    }

    private fun sendWsText(output: OutputStream, text: String) {
        synchronized(output) { sendWsFrame(output, 1, text.toByteArray(Charsets.UTF_8)) }
    }

    private fun sendWsFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        output.write(0x80 or (opcode and 0x0F))
        when {
            payload.size <= 125 -> output.write(payload.size)
            payload.size <= 65535 -> { output.write(126); output.write((payload.size shr 8) and 0xFF); output.write(payload.size and 0xFF) }
            else -> {
                output.write(127)
                val l = payload.size.toLong()
                for (shift in 56 downTo 0 step 8) output.write(((l shr shift) and 0xFF).toInt())
            }
        }
        output.write(payload)
        output.flush()
    }

    private fun parseQuery(q: String): Map<String, String> = q.split('&').mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) null else URLDecoder.decode(part.substring(0, idx), "UTF-8") to URLDecoder.decode(part.substring(idx + 1), "UTF-8")
    }.toMap()

    private fun extractBearer(headers: Map<String, String>): String? =
        headers["authorization"]?.takeIf { it.startsWith("Bearer ", true) }?.substring(7)?.trim()

    private fun jsonStringList(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }

    private class BoundedInputStream(private val src: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val v = src.read(); if (v >= 0) remaining--; return v
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val n = src.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        const val SERVICE_TYPE = "_faserf-tv._tcp."
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        fun computeWebSocketAccept(clientKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1").digest((clientKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }
    }
}
