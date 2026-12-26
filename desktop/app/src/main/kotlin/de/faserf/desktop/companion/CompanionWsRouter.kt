// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.companion

import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpExchange
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.remote.RemoteCompanionBridge
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Single-port HTTP + RFC 6455 WebSocket multiplexer sitting in front of JDK `HttpServer`.
 * Intercepts `GET /ws/remote` upgrades and delegates them to [RemoteCompanionBridge.handleWsUpgrade],
 * while piping all other HTTP traffic transparently to the local loopback `HttpServer`.
 */
internal class CompanionWsRouter(
    listenPort: Int,
    private val upstreamPort: Int,
    private val authorizeToken: (String) -> Boolean,
    private val approvalTokenVerifier: (String) -> Boolean = { false },
    private val bridgeProvider: () -> RemoteCompanionBridge?,
    private val framePushProvider: (() -> ByteArray?)?,
) : Closeable {
    private val serverSocket = ServerSocket(listenPort, 64)
    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "companion-ws-router").apply { isDaemon = true }
    }
    @Volatile private var closed = false

    val boundPort: Int get() = serverSocket.localPort

    fun start() {
        executor.execute {
            while (!closed) {
                val client = runCatching { serverSocket.accept() }.getOrElse { break }
                executor.execute { handleConnection(client) }
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }

    private fun handleConnection(client: Socket) {
        try {
            client.soTimeout = HEADER_READ_TIMEOUT_MS
            val rawHeaderBytes = readHeaderBlock(client.getInputStream()) ?: return
            client.soTimeout = 0
            val headerText = String(rawHeaderBytes, StandardCharsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val qIdx = target.indexOf('?')
            val path = if (qIdx >= 0) target.substring(0, qIdx) else target
            val query = if (qIdx >= 0) target.substring(qIdx + 1) else ""
            val headers = parseHeaders(lines)

            val isWsRemote = method == "GET" &&
                path.trimEnd('/') == "/ws/remote" &&
                headers["upgrade"]?.equals("websocket", ignoreCase = true) == true

            if (isWsRemote) {
                handleWebSocket(client, query, headers)
            } else {
                proxyToUpstream(client, rawHeaderBytes, headerText)
            }
        } catch (err: Exception) {
            if (!closed) DesktopLog.d(TAG) { "Connection closed: ${err.message}" }
        } finally {
            runCatching { client.close() }
        }
    }

    private fun handleWebSocket(client: Socket, query: String, headers: Map<String, String>) {
        val bridge = bridgeProvider()
        if (bridge == null) {
            writeSimpleHttp(client.getOutputStream(), 503, "Service Unavailable", """{"ok":false,"error":"Remote bridge unavailable"}""")
            return
        }
        val token = extractBearerToken(headers["authorization"], query)
        if (token.isEmpty() || !authorizeToken(token)) {
            writeSimpleHttp(client.getOutputStream(), 401, "Unauthorized", """{"ok":false,"error":"Unauthorized"}""")
            return
        }
        val caller = headers["x-remote-caller"]?.takeIf { it.isNotBlank() } ?: "ws-remote"
        val approvalToken = headers["x-approval-token"]?.trim().orEmpty()
            .ifEmpty { queryParam(query, "approval_token") }
        val telegramApproved = approvalToken.isNotEmpty() && approvalTokenVerifier(approvalToken)
        bridge.handleWsUpgrade(
            socket = client,
            headers = headers,
            caller = caller,
            telegramApproved = telegramApproved,
            framePushProvider = framePushProvider,
        )
    }

    private fun proxyToUpstream(client: Socket, rawHeaderBytes: ByteArray, headerText: String) {
        Socket(InetAddress.getLoopbackAddress(), upstreamPort).use { upstream ->
            val out = upstream.getOutputStream()
            val rewritten = forceConnectionClose(headerText)
            out.write(rewritten?.toByteArray(StandardCharsets.ISO_8859_1) ?: rawHeaderBytes)
            out.flush()

            val copyUp = executor.submit {
                runCatching {
                    copyStream(client.getInputStream(), out)
                    upstream.shutdownOutput()
                }
            }
            runCatching { copyStream(upstream.getInputStream(), client.getOutputStream()) }
            runCatching { copyUp.cancel(true) }
        }
    }

    private fun forceConnectionClose(headerText: String): String? {
        val lines = headerText.removeSuffix("\r\n\r\n").split("\r\n")
        val filtered = lines.filterNot { it.startsWith("Connection:", ignoreCase = true) }
        return buildString(headerText.length + 24) {
            for (line in filtered) {
                append(line).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
    }

    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val buf = ByteArrayOutputStream(512)
        var state = 0
        while (buf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return buf.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            map[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return map
    }

    private fun extractBearerToken(authHeader: String?, query: String): String {
        if (!authHeader.isNullOrBlank() && authHeader.startsWith("Bearer ", ignoreCase = true)) {
            return authHeader.substring(7).trim()
        }
        return queryParam(query, "token")
    }

    private fun queryParam(query: String, name: String): String {
        if (query.isBlank()) return ""
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8)
            if (key == name) {
                return URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8).trim()
            }
        }
        return ""
    }

    private fun writeSimpleHttp(out: OutputStream, status: Int, reason: String, jsonBody: String) {
        val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val resp = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(resp.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }

    companion object {
        private const val TAG = "CompanionWsRouter"
        private const val HEADER_READ_TIMEOUT_MS = 5_000
        private const val MAX_HEADER_BYTES = 16 * 1024

        fun constantTimeEquals(expected: String, provided: String): Boolean {
            if (expected.isEmpty() || provided.isEmpty()) return false
            return MessageDigest.isEqual(
                expected.toByteArray(StandardCharsets.UTF_8),
                provided.toByteArray(StandardCharsets.UTF_8),
            )
        }
    }
}

/**
 * Lightweight [HttpExchange] wrapper that swaps only `Authorization` header after a caller's
 * Companion pairing token has already been verified in constant time, allowing mounted `/mcp`
 * to accept both Companion pairing tokens and the `remote-agent.json` Bearer token.
 */
internal class AuthorizedMcpExchange(
    private val delegate: HttpExchange,
    mcpBearerToken: String,
) : HttpExchange() {
    private val wrappedHeaders = Headers().apply {
        delegate.requestHeaders.forEach { (k, v) -> put(k, ArrayList(v)) }
        set("Authorization", "Bearer $mcpBearerToken")
    }

    override fun getRequestHeaders(): Headers = wrappedHeaders
    override fun getResponseHeaders(): Headers = delegate.responseHeaders
    override fun getRequestURI() = delegate.requestURI
    override fun getRequestMethod() = delegate.requestMethod
    override fun getHttpContext() = delegate.httpContext
    override fun close() = delegate.close()
    override fun getRequestBody() = delegate.requestBody
    override fun getResponseBody() = delegate.responseBody
    override fun sendResponseHeaders(rCode: Int, responseLength: Long) = delegate.sendResponseHeaders(rCode, responseLength)
    override fun getRemoteAddress() = delegate.remoteAddress
    override fun getResponseCode() = delegate.responseCode
    override fun getLocalAddress() = delegate.localAddress
    override fun getProtocol() = delegate.protocol
    override fun getAttribute(name: String?) = delegate.getAttribute(name)
    override fun setAttribute(name: String?, value: Any?) = delegate.setAttribute(name, value)
    override fun setStreams(i: InputStream?, o: OutputStream?) = delegate.setStreams(i, o)
    override fun getPrincipal() = delegate.principal
}

/** [HttpExchange] wrapper replaying pre-read request body bytes for delegating route inspection. */
internal class BufferedBodyHttpExchange(
    private val delegate: HttpExchange,
    private val bodyBytes: ByteArray,
) : HttpExchange() {
    private val bodyStream = java.io.ByteArrayInputStream(bodyBytes)

    override fun getRequestHeaders(): Headers = delegate.requestHeaders
    override fun getResponseHeaders(): Headers = delegate.responseHeaders
    override fun getRequestURI() = delegate.requestURI
    override fun getRequestMethod() = delegate.requestMethod
    override fun getHttpContext() = delegate.httpContext
    override fun close() = delegate.close()
    override fun getRequestBody(): InputStream = bodyStream
    override fun getResponseBody() = delegate.responseBody
    override fun sendResponseHeaders(rCode: Int, responseLength: Long) = delegate.sendResponseHeaders(rCode, responseLength)
    override fun getRemoteAddress() = delegate.remoteAddress
    override fun getResponseCode() = delegate.responseCode
    override fun getLocalAddress() = delegate.localAddress
    override fun getProtocol() = delegate.protocol
    override fun getAttribute(name: String?) = delegate.getAttribute(name)
    override fun setAttribute(name: String?, value: Any?) = delegate.setAttribute(name, value)
    override fun setStreams(i: InputStream?, o: OutputStream?) = delegate.setStreams(i, o)
    override fun getPrincipal() = delegate.principal
}
