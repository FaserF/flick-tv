package de.faserf.hamqtt.companion

import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArraySet

/**
 * RFC-6455 WebSocket frame utilities and handlers for `/ws` (control + vitals)
 * and `/ws/cast` (binary H.264 video + audio streaming to `CastFrameHub`).
 */
internal object TvCompanionWsHandler {
    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    data class WsFrame(val opcode: Int, val payload: ByteArray)

    fun computeAccept(clientKey: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1").digest((clientKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(sha1)
    }

    fun writeUpgradeResponse(output: OutputStream, wsKey: String) {
        val accept = computeAccept(wsKey)
        val headers = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    suspend fun handleControlWs(
        sock: Socket,
        input: InputStream,
        output: OutputStream,
        wsKey: String,
        actions: TvCompanionActions,
        wsClients: CopyOnWriteArraySet<OutputStream>,
    ) {
        writeUpgradeResponse(output, wsKey)
        sock.soTimeout = 0
        wsClients.add(output)
        try {
            sendText(output, JSONObject().put("type", "vitals").put("data", actions.getVitalsJson()).toString())
            while (true) {
                val frame = readFrame(input) ?: break
                if (frame.opcode == 8) break
                if (frame.opcode == 9) {
                    sendFrame(output, 10, frame.payload)
                    continue
                }
                if (frame.opcode != 1) continue
                val msg = runCatching { JSONObject(frame.payload.toString(Charsets.UTF_8)) }.getOrNull() ?: continue
                val reply = when (msg.optString("type")) {
                    "key" -> {
                        val keyName = msg.optString("key").ifBlank { keyCodeToName(msg.optInt("code", 0)) }
                        actions.sendKey(keyName)
                    }
                    "text" -> actions.sendText(msg.optString("text").ifBlank { msg.optString("value") })
                    "pointer" -> actions.sendPointer(
                        msg.optDouble("x", 0.5).toFloat(),
                        msg.optDouble("y", 0.5).toFloat(),
                        msg.optDouble("dx", 0.0).toInt(),
                        msg.optDouble("dy", 0.0).toInt(),
                        msg.optBoolean("click", msg.optString("action") == "tap"),
                    )
                    "scroll" -> actions.sendPointer(
                        0.5f,
                        0.5f,
                        (-msg.optDouble("dx", 0.0)).toInt(),
                        (-msg.optDouble("dy", 0.0)).toInt(),
                        false,
                    )
                    "gamepad" -> {
                        val keyName = msg.optString("key").ifBlank { keyCodeToName(msg.optInt("code", 0)) }
                        if (msg.optBoolean("pressed", true)) actions.sendKey(keyName)
                        else JSONObject().put("ok", true).put("released", keyName)
                    }
                    "launch", "app_launch" -> actions.launchApp(msg.optString("package"))
                    "ping" -> JSONObject().put("ok", true).put("type", "pong")
                    else -> JSONObject().put("ok", false)
                }
                sendText(output, JSONObject().put("type", "ack").put("data", reply).toString())
            }
        } finally {
            wsClients.remove(output)
        }
    }

    fun handleCastWs(sock: Socket, input: InputStream, output: OutputStream, wsKey: String) {
        writeUpgradeResponse(output, wsKey)
        sock.soTimeout = 0
        while (true) {
            val frame = readFrame(input) ?: break
            if (frame.opcode == 8) break
            if (frame.opcode == 9) {
                sendFrame(output, 10, frame.payload)
                continue
            }
            if (frame.opcode == 2) {
                CastFrameHub.decodeBinaryFrame(frame.payload)?.let(CastFrameHub::dispatch)
            }
        }
    }

    fun broadcastText(wsClients: CopyOnWriteArraySet<OutputStream>, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        wsClients.forEach { out ->
            runCatching { synchronized(out) { sendFrame(out, 1, bytes) } }
                .onFailure { wsClients.remove(out) }
        }
    }

    private fun sendText(output: OutputStream, text: String) {
        synchronized(output) { sendFrame(output, 1, text.toByteArray(Charsets.UTF_8)) }
    }

    private fun keyCodeToName(code: Int): String = when (code) {
        19 -> "DPAD_UP"
        20 -> "DPAD_DOWN"
        21 -> "DPAD_LEFT"
        22 -> "DPAD_RIGHT"
        23 -> "DPAD_CENTER"
        4 -> "BACK"
        3 -> "HOME"
        82 -> "MENU"
        85 -> "MEDIA_PLAY_PAUSE"
        87 -> "MEDIA_NEXT"
        88 -> "MEDIA_PREVIOUS"
        24 -> "VOLUME_UP"
        25 -> "VOLUME_DOWN"
        164 -> "MUTE"
        26 -> "POWER"
        223 -> "SLEEP"
        224 -> "WAKEUP"
        176 -> "SETTINGS"
        else -> ""
    }

    fun sendFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        output.write(0x80 or (opcode and 0x0F))
        when {
            payload.size <= 125 -> output.write(payload.size)
            payload.size <= 65535 -> {
                output.write(126)
                output.write((payload.size shr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }
            else -> {
                output.write(127)
                val l = payload.size.toLong()
                for (shift in 56 downTo 0 step 8) output.write(((l shr shift) and 0xFF).toInt())
            }
        }
        output.write(payload)
        output.flush()
    }

    fun readFrame(input: InputStream): WsFrame? {
        val b1 = input.read(); if (b1 == -1) return null
        val b2 = input.read(); if (b2 == -1) return null
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        var len = (b2 and 0x7F).toLong()
        if (len == 126L) len = (((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)).toLong()
        else if (len == 127L) {
            len = 0L; repeat(8) { len = (len shl 8) or (input.read().toLong() and 0xFF) }
        }
        if (len < 0L || len > 4_194_304L) return null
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
}
