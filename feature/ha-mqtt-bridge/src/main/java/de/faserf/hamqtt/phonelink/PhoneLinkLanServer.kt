// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import de.faserf.common.FaserfLogger
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Lightweight direct LAN/Tailscale HTTP RPC & Frame Server for Phone Link (`:8766`),
 * advertised via Android NSD/mDNS (`_faserf-link._tcp.`).
 */
class PhoneLinkLanServer(
    private val context: Context,
    private val config: PhoneLinkConfigStore,
    private val preferredPort: Int = DEFAULT_PORT,
) {
    private var executor: ExecutorService? = null
    private var serverSocket: ServerSocket? = null
    private var nsdManager: NsdManager? = null
    private var regListener: NsdManager.RegistrationListener? = null
    @Volatile private var running = false

    fun start(): Int {
        if (running) return serverSocket?.localPort ?: 0
        val sock = runCatching { ServerSocket(preferredPort) }
            .getOrElse { ServerSocket(0) }
        serverSocket = sock
        running = true
        val pool = ThreadPoolExecutor(
            2,
            MAX_WORKERS,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(MAX_QUEUED_CONNECTIONS),
            ThreadPoolExecutor.DiscardPolicy(),
        )
        executor = pool
        val port = sock.localPort
        PhoneLinkEventBus.updateStatus { it.copy(lanServerPort = port, pairingPin = "") }
        registerNsd(port)
        pool.execute {
            while (running) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                pool.execute { handleClient(client) }
            }
        }
        FaserfLogger.i(TAG, "PhoneLink LAN server listening on :$port")
        return port
    }

    fun stop() {
        running = false
        runCatching { regListener?.let { nsdManager?.unregisterService(it) } }
        regListener = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        PhoneLinkEventBus.updateStatus { it.copy(lanServerPort = 0) }
    }

    private fun registerNsd(port: Int) {
        val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = mgr
        val info = NsdServiceInfo().apply {
            serviceName = "FaserF-Link-${config.deviceId}"
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("device_id", config.deviceId)
            setAttribute("model", android.os.Build.MODEL.orEmpty().take(32))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        regListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { err -> FaserfLogger.w(TAG, "NSD registration skipped", err) }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val headBytes = readHeaderBytes(input) ?: return
            val lines = headBytes.toString(Charsets.ISO_8859_1).split("\r\n").filter { it.isNotEmpty() }
            val parts = lines.firstOrNull()?.split(" ") ?: return
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            val headers = HashMap<String, String>()
            lines.drop(1).forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY) {
                writeJson(out, 400, JSONObject().put("ok", false).put("error", "Payload too large"))
                return
            }
            val bodyBytes = if (contentLength > 0) {
                ByteArray(contentLength).also { buf ->
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    if (read < contentLength) {
                        writeJson(out, 400, JSONObject().put("ok", false).put("error", "Incomplete request body"))
                        return
                    }
                }
            } else {
                ByteArray(0)
            }
            val bodyStr = bodyBytes.toString(Charsets.UTF_8)
            val bodyJson = if (bodyStr.isNotBlank()) runCatching { JSONObject(bodyStr) }.getOrDefault(JSONObject()) else JSONObject()

            when {
                method == "GET" && path == "/api/v1/info" -> {
                    writeJson(
                        out,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("device_id", config.deviceId)
                            .put("model", android.os.Build.MODEL.orEmpty())
                            .put("protocol", "faserf-link-v1"),
                    )
                }
                method == "POST" && path == "/api/v1/pair" -> {
                    if (config.isPairingLockedOut()) {
                        writeJson(out, 429, JSONObject().put("ok", false).put("error", "Too many failed attempts; locked out"))
                    } else if (!config.isPairingWindowActive()) {
                        writeJson(out, 403, JSONObject().put("ok", false).put("error", "Pairing window closed"))
                    } else {
                        val pin = bodyJson.optString("pin").trim()
                        val expected = config.activePairingPin()
                        val match = expected.isNotEmpty() && MessageDigest.isEqual(
                            pin.toByteArray(Charsets.UTF_8),
                            expected.toByteArray(Charsets.UTF_8),
                        )
                        if (!match) {
                            config.recordPairingFailure()
                            writeJson(out, 401, JSONObject().put("ok", false).put("error", "Invalid PIN"))
                        } else {
                            config.resetPairingFailures()
                            val token = config.generateAuthToken()
                            config.addPairedLanToken(token)
                            config.closePairingWindow()
                            writeJson(out, 200, JSONObject().put("ok", true).put("token", token).put("device_id", config.deviceId))
                        }
                    }
                }
                !isAuthorized(headers) -> {
                    writeJson(out, 401, JSONObject().put("ok", false).put("error", "Unauthorized"))
                }
                method == "GET" && path == "/api/v1/telemetry" -> {
                    writeJson(
                        out,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("telemetry", PhoneLinkRpcDispatcher.collectTelemetry(context)),
                    )
                }
                method == "POST" && path == "/api/v1/rpc" -> {
                    val rpcMethod = bodyJson.optString("method", bodyJson.optString("action"))
                    val params = bodyJson.optJSONObject("params") ?: JSONObject()
                    val res = PhoneLinkRpcDispatcher.dispatch(context, rpcMethod, params, config)
                    writeJson(out, if (res.optBoolean("ok", true)) 200 else 400, res)
                }
                method == "GET" && path == "/api/v1/frame" -> {
                    val (bytes, isProtected) = PhoneLinkScreenStreamer.latestFrame()
                    if (bytes == null) {
                        writeJson(out, 200, JSONObject().put("ok", true).put("has_frame", false))
                    } else {
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: image/webp\r\nX-Protected-App: $isProtected\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        out.write(hdr.toByteArray(Charsets.US_ASCII))
                        out.write(bytes)
                        out.flush()
                    }
                }
                else -> writeJson(out, 404, JSONObject().put("ok", false).put("error", "Not found"))
            }
        }
    }

    private fun readHeaderBytes(input: BufferedInputStream): ByteArray? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) return buf.toByteArray()
        }
        return null
    }

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        val auth = headers["authorization"].orEmpty()
        val token = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
        return config.isLanTokenValid(token)
    }

    private fun writeJson(out: OutputStream, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            429 -> "Too Many Requests"
            else -> "Bad Request"
        }
        val hdr = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val TAG = "PhoneLinkLanServer"
        const val SERVICE_TYPE = "_faserf-link._tcp."
        const val DEFAULT_PORT = 8766
        private const val MAX_BODY = 20 * 1024 * 1024
        private const val MAX_HEADER_BYTES = 16_384
        private const val MAX_WORKERS = 16
        private const val MAX_QUEUED_CONNECTIONS = 32
    }
}
