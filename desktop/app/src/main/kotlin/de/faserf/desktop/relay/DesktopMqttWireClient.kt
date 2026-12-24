// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.relay

import de.faserf.desktop.DesktopLog
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocketFactory

/** Minimal connection parameters for [DesktopMqttWireClient]. */
data class DesktopMqttConfig(
    val host: String,
    val port: Int = 1883,
    val username: String = "",
    val password: String = "",
    val useTls: Boolean = false,
    val clientId: String = "shl-desktop",
    val topicPrefix: String = "homeassistant",
    val keepAliveSeconds: Int = 30,
) {
    val isConfigured: Boolean get() = host.isNotBlank() && port in 1..65535
}

/**
 * Lightweight pure-JVM MQTT 3.1.1 client (CONNECT/CONNACK/SUBSCRIBE/PUBLISH/PINGREQ/DISCONNECT)
 * over TCP or TLS without extra library dependencies.
 */
class DesktopMqttWireClient(
    private val onMessage: (topic: String, payload: String) -> Unit,
    private val onStateChanged: (connected: Boolean) -> Unit = {},
) : AutoCloseable {
    private val connected = AtomicBoolean(false)
    private val packetId = AtomicInteger(1)
    private val writeLock = Any()
    @Volatile private var socket: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    @Volatile private var readerThread: Thread? = null

    val isConnected: Boolean get() = connected.get()

    fun connect(config: DesktopMqttConfig, subscriptions: List<String>): Boolean {
        disconnect()
        if (!config.isConfigured) return false
        return try {
            val raw = Socket()
            raw.connect(InetSocketAddress(config.host.trim(), config.port), CONNECT_TIMEOUT_MS)
            raw.soTimeout = config.keepAliveSeconds * 1000 * 2
            val sock = if (config.useTls) {
                (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(raw, config.host.trim(), config.port, true)
            } else {
                raw
            }
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val output = DataOutputStream(sock.getOutputStream())
            sendConnectPacket(output, config)
            if (!readConnAck(input)) {
                sock.close()
                return false
            }
            socket = sock
            out = output
            connected.set(true)
            onStateChanged(true)
            for (topic in subscriptions) sendSubscribe(topic)
            startReader(input)
            true
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "MQTT connect failed for ${config.host}:${config.port}" }
            disconnect()
            false
        }
    }

    fun publish(topic: String, payload: String, retain: Boolean = false): Boolean {
        val output = out ?: return false
        if (!connected.get()) return false
        return try {
            val body = ByteArrayOutputStream()
            val dos = DataOutputStream(body)
            writeUtf8(dos, topic)
            dos.write(payload.toByteArray(Charsets.UTF_8))
            val header = 0x30 or if (retain) 0x01 else 0x00
            writePacket(output, header, body.toByteArray())
            true
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "MQTT publish failed for $topic" }
            disconnect()
            false
        }
    }

    fun ping(): Boolean {
        val output = out ?: return false
        if (!connected.get()) return false
        return try {
            writePacket(output, 0xC0, ByteArray(0))
            true
        } catch (ex: IOException) {
            DesktopLog.d(TAG) { "MQTT ping failed: ${ex.message}" }
            disconnect()
            false
        }
    }

    fun disconnect() {
        val wasConnected = connected.getAndSet(false)
        val currentOut = out
        val currentSocket = socket
        out = null
        socket = null
        if (wasConnected && currentOut != null) {
            runCatching { writePacket(currentOut, 0xE0, ByteArray(0)) }
        }
        runCatching { currentSocket?.close() }
        readerThread?.interrupt()
        readerThread = null
        if (wasConnected) onStateChanged(false)
    }

    override fun close() = disconnect()

    private fun sendSubscribe(topicFilter: String) {
        val output = out ?: return
        val body = ByteArrayOutputStream()
        val dos = DataOutputStream(body)
        dos.writeShort(packetId.getAndIncrement() and 0xFFFF)
        writeUtf8(dos, topicFilter)
        dos.writeByte(0) // QoS 0
        writePacket(output, 0x82, body.toByteArray())
    }

    private fun startReader(input: DataInputStream) {
        readerThread = Thread({
            try {
                while (connected.get()) {
                    val first = input.read()
                    if (first < 0) break
                    val remaining = readRemainingLength(input)
                    val payload = ByteArray(remaining)
                    input.readFully(payload)
                    val packetType = (first ushr 4) and 0x0F
                    if (packetType == 3) { // PUBLISH
                        handlePublish(first, payload)
                    }
                }
            } catch (ex: IOException) {
                if (connected.get()) DesktopLog.d(TAG) { "MQTT reader closed: ${ex.message}" }
            } finally {
                disconnect()
            }
        }, "desktop-mqtt-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun handlePublish(header: Int, bytes: ByteArray) {
        if (bytes.size < 2) return
        val topicLen = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        var offset = 2 + topicLen
        if (offset > bytes.size) return
        val topic = String(bytes, 2, topicLen, Charsets.UTF_8)
        val qos = (header ushr 1) and 0x03
        if (qos > 0) {
            offset += 2
            if (offset > bytes.size) return
        }
        val payload = String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
        onMessage(topic, payload)
    }

    private fun sendConnectPacket(output: DataOutputStream, config: DesktopMqttConfig) {
        val body = ByteArrayOutputStream()
        val dos = DataOutputStream(body)
        writeUtf8(dos, "MQTT")
        dos.writeByte(4) // Protocol level 3.1.1
        var flags = 0x02 // Clean session
        if (config.username.isNotBlank()) flags = flags or 0x80
        if (config.password.isNotBlank()) flags = flags or 0x40
        dos.writeByte(flags)
        dos.writeShort(config.keepAliveSeconds.coerceIn(10, 300))
        writeUtf8(dos, config.clientId)
        if (config.username.isNotBlank()) writeUtf8(dos, config.username)
        if (config.password.isNotBlank()) writeUtf8(dos, config.password)
        writePacket(output, 0x10, body.toByteArray())
    }

    private fun readConnAck(input: DataInputStream): Boolean {
        val type = input.read()
        if (type != 0x20) return false
        val len = readRemainingLength(input)
        if (len != 2) return false
        input.readUnsignedByte() // session present
        val returnCode = input.readUnsignedByte()
        return returnCode == 0
    }

    private fun writePacket(output: DataOutputStream, fixedHeader: Int, body: ByteArray) {
        synchronized(writeLock) {
            output.writeByte(fixedHeader)
            var x = body.size
            do {
                var encoded = x % 128
                x /= 128
                if (x > 0) encoded = encoded or 128
                output.writeByte(encoded)
            } while (x > 0)
            if (body.isNotEmpty()) output.write(body)
            output.flush()
        }
    }

    private fun readRemainingLength(input: DataInputStream): Int {
        var multiplier = 1
        var value = 0
        do {
            val encoded = input.read()
            if (encoded < 0) throw IOException("EOF reading MQTT length")
            value += (encoded and 127) * multiplier
            multiplier *= 128
            if (multiplier > 128 * 128 * 128) throw IOException("Malformed MQTT remaining length")
        } while ((encoded and 128) != 0)
        return value
    }

    private fun writeUtf8(dos: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        dos.writeShort(bytes.size)
        dos.write(bytes)
    }

    companion object {
        private const val TAG = "DesktopMqttWireClient"
        private const val CONNECT_TIMEOUT_MS = 5_000
    }
}
