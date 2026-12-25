package app.flick.tv.home

import de.faserf.common.FaserfLogger
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ephemeral local HTTP callback server active only while [QrSsoLoginDialog] is open.
 * Receives:
 *  - `GET /callback?code=...&state=...` from Home Assistant OAuth2 (Tailnet or LAN)
 *  - `GET /` mobile helper page with 1-tap OAuth launch + manual LLAT fallback form
 *  - `POST /token` manual Long-Lived Access Token submission
 */
internal class TvSsoCallbackServer(
    private val expectedState: String,
    private val pairingCode: String,
    private val authorizeUrlProvider: () -> String,
    private val onCodeReceived: (code: String) -> Unit,
    private val onTokenSubmitted: (token: String, haUrl: String?) -> Unit,
) : Closeable {
    private val serverSocket = ServerSocket(0)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "tv-sso-http").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)

    val port: Int = serverSocket.localPort
    val lanIp: String = detectLanIpv4()
    val baseUrl: String = "http://$lanIp:$port/"
    val redirectUri: String = "http://$lanIp:$port/callback"

    fun start() {
        executor.execute {
            while (!closed.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]
                val path = rawTarget.substringBefore('?')
                val query = rawTarget.substringAfter('?', "")

                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull()?.coerceIn(0, 16_384) ?: 0
                    }
                }
                val body = if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = reader.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    String(buf, 0, read)
                } else ""

                when {
                    method == "GET" && path == "/callback" -> {
                        val params = parseForm(query)
                        val code = params["code"].orEmpty()
                        val state = params["state"].orEmpty()
                        if (code.isBlank() || state != expectedState) {
                            writeHtml(s, 400, "Invalid pairing state", "The sign-in state did not match this TV session. Please scan the latest QR code on your TV.")
                        } else {
                            writeHtml(s, 200, "Signed in on TV", "Your TV received the authorization code and is completing sign-in. You can close this tab.")
                            onCodeReceived(code)
                        }
                    }
                    method == "POST" && path == "/token" -> {
                        val params = parseForm(body)
                        val token = params["token"].orEmpty().trim()
                        val state = params["state"].orEmpty()
                        val haUrl = params["ha_url"]?.trim()?.takeIf { it.isNotBlank() }
                        val stateOk = state.isNotBlank() && MessageDigest.isEqual(
                            state.toByteArray(Charsets.UTF_8),
                            expectedState.toByteArray(Charsets.UTF_8),
                        )
                        if (!stateOk) {
                            writeHtml(s, 403, "Invalid pairing state", "The pairing session token did not match this TV session. Please scan the latest QR code on your TV.")
                        } else if (token.isBlank()) {
                            writeHtml(s, 400, "Missing token", "Please paste a valid Home Assistant Long-Lived Access Token.")
                        } else {
                            writeHtml(s, 200, "Token saved on TV", "Your TV has been paired with Home Assistant. You can close this tab.")
                            onTokenSubmitted(token, haUrl)
                        }
                    }
                    else -> {
                        val authUrl = escapeHtml(authorizeUrlProvider())
                        val safeCode = escapeHtml(pairingCode)
                        val safeState = escapeHtml(expectedState)
                        val html = """
                            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8">
                            <meta name="viewport" content="width=device-width,initial-scale=1">
                            <title>Smart Home TV Sign-In</title>
                            <style>
                              body{margin:0;padding:24px;background:#020617;color:#f8fafc;font-family:system-ui,sans-serif;}
                              .card{max-width:420px;margin:0 auto;background:#0f172a;border:1px solid #334155;border-radius:18px;padding:22px;}
                              .code{display:inline-block;padding:8px 14px;border-radius:10px;background:#0c4a6e;color:#7dd3fc;font-weight:700;font-size:20px;letter-spacing:2px;}
                              .btn{display:block;width:100%;box-sizing:border-box;text-align:center;margin:16px 0;padding:12px;border-radius:999px;background:#38bdf8;color:#020617;font-weight:700;text-decoration:none;border:0;font-size:15px;}
                              input{width:100%;box-sizing:border-box;margin:6px 0 12px;padding:10px;border-radius:10px;border:1px solid #334155;background:#020617;color:#f8fafc;}
                              label{font-size:12px;color:#94a3b8;}
                            </style></head><body><div class="card">
                            <h2 style="margin-top:0">TV Sign-In</h2>
                            <p style="color:#cbd5e1;font-size:14px">Session code: <span class="code">$safeCode</span></p>
                            <a class="btn" href="$authUrl">Sign in with Home Assistant</a>
                            <hr style="border-color:#1e293b;margin:20px 0">
                            <form method="POST" action="/token">
                              <input type="hidden" name="state" value="$safeState">
                              <p style="font-size:13px;color:#cbd5e1;margin-top:0">Or paste a Long-Lived Access Token:</p>
                              <label>Access Token</label>
                              <input type="password" name="token" placeholder="eyJ..." required>
                              <label>Optional HA URL</label>
                              <input type="url" name="ha_url" placeholder="https://ha.example.com">
                              <button class="btn" type="submit" style="background:#2dd4bf">Save Token to TV</button>
                            </form></div></body></html>
                        """.trimIndent()
                        writeRaw(s, 200, html)
                    }
                }
            }.onFailure { err ->
                FaserfLogger.d("TvSsoServer", "Client handled with error: ${err.message}")
            }
        }
    }

    private fun writeHtml(socket: Socket, status: Int, title: String, message: String) {
        val html = """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>${escapeHtml(title)}</title>
            <style>body{margin:0;padding:32px;background:#020617;color:#f8fafc;font-family:system-ui,sans-serif;text-align:center;}
            .card{max-width:400px;margin:40px auto;background:#0f172a;border:1px solid #334155;border-radius:18px;padding:24px;}</style>
            </head><body><div class="card"><h2>${escapeHtml(title)}</h2><p style="color:#cbd5e1">${escapeHtml(message)}</p></div></body></html>
        """.trimIndent()
        writeRaw(socket, status, html)
    }

    private fun writeRaw(socket: Socket, status: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            in 200..299 -> "OK"
            403 -> "Forbidden"
            else -> "Bad Request"
        }
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { serverSocket.close() }
            runCatching { executor.shutdownNow() }
        }
    }

    companion object {
        internal fun parseForm(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            return buildMap {
                for (pair in raw.split('&')) {
                    if (pair.isBlank()) continue
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull() ?: continue
                    val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull().orEmpty()
                    put(k, v)
                }
            }
        }

        private fun escapeHtml(raw: String): String = raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        internal fun detectLanIpv4(): String = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return@runCatching addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }
}
