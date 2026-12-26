// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import org.json.JSONObject
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Clean-room Discord IPC pipe client supporting Windows named pipes (`\\.\pipe\discord-ipc-0..9`).
 * Delegates presence payload formatting to [DesktopDiscordRpc].
 */
class DiscordRichPresenceClient(
    private val clientId: String = DesktopDiscordRpc.DEFAULT_CLIENT_ID,
    private val pidProvider: () -> Long = { ProcessHandle.current().pid() },
) : AutoCloseable {
    @Volatile private var pipe: RandomAccessFile? = null
    @Volatile private var connected: Boolean = false
    @Volatile var lastFrameJson: String? = null
        private set

    fun connect(): Boolean {
        if (connected && pipe != null) return true
        val os = System.getProperty("os.name").orEmpty()
        if (!os.startsWith("Windows", ignoreCase = true)) return false
        for (slot in 0..9) {
            val path = "\\\\.\\pipe\\discord-ipc-$slot"
            val raf = runCatching { RandomAccessFile(path, "rw") }.getOrNull() ?: continue
            val hs = DesktopDiscordRpc.buildHandshakePayload(clientId)
            val ok = runCatching { raf.write(packFrame(DesktopDiscordRpc.OP_HANDSHAKE, hs)) }.isSuccess
            if (ok) {
                pipe = raf
                connected = true
                return true
            }
            runCatching { raf.close() }
        }
        return false
    }

    fun setActivity(activity: DiscordPresenceActivity): Boolean {
        val payload = DesktopDiscordRpc.buildSetActivityPayload(activity, pidProvider())
        lastFrameJson = payload.toString()
        val target = if (connected && pipe != null) pipe else if (connect()) pipe else null
        target ?: return false
        return runCatching { target.write(packFrame(DesktopDiscordRpc.OP_FRAME, payload)); true }.getOrElse {
            close()
            false
        }
    }

    fun clear(): Boolean {
        val payload = DesktopDiscordRpc.buildClearActivityPayload(pidProvider())
        lastFrameJson = payload.toString()
        val target = pipe ?: return false
        return runCatching { target.write(packFrame(DesktopDiscordRpc.OP_FRAME, payload)); true }.getOrElse {
            close()
            false
        }
    }

    override fun close() {
        connected = false
        val p = pipe
        pipe = null
        runCatching { p?.close() }
    }

    companion object {
        fun packFrame(opcode: Int, payload: JSONObject): ByteArray {
            val body = payload.toString().toByteArray(StandardCharsets.UTF_8)
            return ByteBuffer.allocate(8 + body.size)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(opcode)
                .putInt(body.size)
                .put(body)
                .array()
        }
    }
}
