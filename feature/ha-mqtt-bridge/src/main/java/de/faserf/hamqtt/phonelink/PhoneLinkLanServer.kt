// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import de.faserf.common.FaserfLogger
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Lightweight direct LAN/Tailscale HTTP RPC & Frame Server for Phone Link (`:8766`),
 * advertised via Android NSD/mDNS (`_faserf-link._tcp.`).
 */
class PhoneLinkLanServer(
    private val context: Context,
    private val config: PhoneLinkConfigStore,
    private val preferredPort: Int = DEFAULT_PORT,
) {
    private val executor = Executors.newCachedThreadPool()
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
        val port = sock.localPort
        PhoneLinkEventBus.updateStatus { it.copy(lanServerPort = port, pairingPin = config.getOrRotatePin()) }
        registerNsd(port)
        executor.execute {
            while (running) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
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
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val out = s.getOutputStream()
            val reqLine = reader.readLine() ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            val headers = HashMap<String, String>()
            var line: String?
            while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                val idx = line!!.indexOf(':')
                if (idx > 0) headers[line!!.substring(0, idx).trim().lowercase()] = line!!.substring(idx + 1).trim()
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyChars = if (contentLength > 0 && contentLength <= MAX_BODY) {
                CharArray(contentLength).also { buf ->
                    var read = 0
                    while (read < contentLength) {
                        val n = reader.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                }
            } else {
                CharArray(0)
            }
            val bodyStr = String(bodyChars)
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
                            .put("protocol", "faserf-link-v1")
                            .put("telemetry", PhoneLinkRpcDispatcher.collectTelemetry(context)),
                    )
                }
                method == "POST" && path == "/api/v1/pair" -> {
                    val pin = bodyJson.optString("pin").trim()
                    if (pin != config.getOrRotatePin()) {
                        writeJson(out, 401, JSONObject().put("ok", false).put("error", "Invalid PIN"))
                    } else {
                        val token = config.generateAuthToken()
                        config.addPairedLanToken(token)
                        config.getOrRotatePin(forceRotate = true)
                        writeJson(out, 200, JSONObject().put("ok", true).put("token", token).put("device_id", config.deviceId))
                    }
                }
                !isAuthorized(headers) -> {
                    writeJson(out, 401, JSONObject().put("ok", false).put("error", "Unauthorized"))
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

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        val auth = headers["authorization"].orEmpty()
        val token = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
        return config.isLanTokenValid(token)
    }

    private fun writeJson(out: OutputStream, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val reason = if (status == 200) "OK" else if (status == 401) "Unauthorized" else if (status == 404) "Not Found" else "Bad Request"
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
    }
}
