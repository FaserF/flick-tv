// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import org.json.JSONObject
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Media category displayed in Discord Rich Presence. */
enum class DiscordPresenceKind(val label: String, val largeImageKey: String) {
    CINEMA("Cinema", "cinema_icon"),
    VIDEO("Video Hub", "video_icon"),
    MUSIC("Music", "music_icon"),
    LIVE_TV("Live TV", "livetv_icon"),
}

/** Snapshot of active playback pushed to Discord Rich Presence. */
data class DiscordPresenceActivity(
    val kind: DiscordPresenceKind,
    val title: String,
    val subtitle: String = "",
    val paused: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val provider: String = "",
)

/**
 * Pure-JVM Discord Rich Presence IPC client (`\\.\pipe\discord-ipc-0` on Windows).
 *
 * Gracefully degrades to a silent no-op when Discord is not running or on headless Linux CI.
 */
class DesktopDiscordRpc(
    private val clientId: String = DEFAULT_CLIENT_ID,
    private val pidProvider: () -> Long = { ProcessHandle.current().pid() },
) : AutoCloseable {
    @Volatile private var pipe: RandomAccessFile? = null
    @Volatile private var connected: Boolean = false
    @Volatile var lastPayloadJson: String? = null
        private set

    fun updateActivity(activity: DiscordPresenceActivity, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        val payload = buildSetActivityPayload(activity, pidProvider(), nowEpochSec)
        lastPayloadJson = payload.toString()
        return sendFrame(OP_FRAME, payload)
    }

    fun clearActivity(): Boolean {
        val payload = buildClearActivityPayload(pidProvider())
        lastPayloadJson = payload.toString()
        return sendFrame(OP_FRAME, payload)
    }

    private fun ensureConnected(): RandomAccessFile? {
        if (connected && pipe != null) return pipe
        val os = System.getProperty("os.name").orEmpty()
        if (!os.startsWith("Windows")) return null
        for (slot in 0..9) {
            val path = "\\\\.\\pipe\\discord-ipc-$slot"
            val opened = runCatching { RandomAccessFile(path, "rw") }.getOrNull() ?: continue
            val handshake = buildHandshakePayload(clientId)
            val ok = runCatching {
                opened.write(encodeFrame(OP_HANDSHAKE, handshake))
            }.isSuccess
            if (ok) {
                pipe = opened
                connected = true
                return opened
            }
            runCatching { opened.close() }
        }
        return null
    }

    private fun sendFrame(opcode: Int, payload: JSONObject): Boolean {
        val target = ensureConnected() ?: return false
        return runCatching {
            target.write(encodeFrame(opcode, payload))
            true
        }.getOrElse { err ->
            DesktopLog.d(TAG) { "Discord RPC write failed; disconnecting: ${err.message}" }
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
        private const val TAG = "DesktopDiscordRpc"
        const val DEFAULT_CLIENT_ID = "1289476102948102144"
        const val OP_HANDSHAKE = 0
        const val OP_FRAME = 1
        const val OP_CLOSE = 2

        fun buildHandshakePayload(clientId: String = DEFAULT_CLIENT_ID): JSONObject =
            JSONObject().put("v", 1).put("client_id", clientId)

        fun buildSetActivityPayload(
            activity: DiscordPresenceActivity,
            pid: Long,
            nowEpochSec: Long = System.currentTimeMillis() / 1000L,
            nonce: String = UUID.randomUUID().toString(),
        ): JSONObject {
            val details = activity.title.trim().take(128).ifBlank { "Smart Home Launcher" }
            val stateParts = buildList {
                if (activity.subtitle.isNotBlank()) add(activity.subtitle.trim())
                if (activity.provider.isNotBlank()) add(activity.provider.trim())
                add(if (activity.paused) "Paused" else activity.kind.label)
            }
            val actObj = JSONObject()
                .put("details", details)
                .put("state", stateParts.joinToString(" • ").take(128))
                .put("type", if (activity.kind == DiscordPresenceKind.MUSIC) 2 else 3)
                .put(
                    "assets",
                    JSONObject()
                        .put("large_image", activity.kind.largeImageKey)
                        .put("large_text", "Smart Home Launcher · ${activity.kind.label}")
                        .put("small_image", if (activity.paused) "pause" else "play")
                        .put("small_text", if (activity.paused) "Paused" else "Playing"),
                )
            if (!activity.paused && activity.durationSeconds > 0.0) {
                val startSec = (nowEpochSec - activity.positionSeconds.toLong().coerceAtLeast(0L)).coerceAtLeast(0L)
                val endSec = startSec + activity.durationSeconds.toLong().coerceAtLeast(1L)
                actObj.put("timestamps", JSONObject().put("start", startSec).put("end", endSec))
            } else if (!activity.paused) {
                val startSec = (nowEpochSec - activity.positionSeconds.toLong().coerceAtLeast(0L)).coerceAtLeast(0L)
                actObj.put("timestamps", JSONObject().put("start", startSec))
            }
            return JSONObject()
                .put("cmd", "SET_ACTIVITY")
                .put("nonce", nonce)
                .put(
                    "args",
                    JSONObject()
                        .put("pid", pid)
                        .put("activity", actObj),
                )
        }

        fun buildClearActivityPayload(pid: Long, nonce: String = UUID.randomUUID().toString()): JSONObject =
            JSONObject()
                .put("cmd", "SET_ACTIVITY")
                .put("nonce", nonce)
                .put("args", JSONObject().put("pid", pid).put("activity", JSONObject.NULL))

        /** Encodes a Discord IPC frame: 4-byte little-endian opcode + 4-byte length + UTF-8 JSON bytes. */
        fun encodeFrame(opcode: Int, payload: JSONObject): ByteArray {
            val jsonBytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
            val buf = ByteBuffer.allocate(8 + jsonBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(opcode)
            buf.putInt(jsonBytes.size)
            buf.put(jsonBytes)
            return buf.array()
        }
    }
}
