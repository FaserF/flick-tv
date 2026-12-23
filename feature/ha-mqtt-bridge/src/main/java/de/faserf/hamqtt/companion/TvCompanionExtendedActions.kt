package de.faserf.hamqtt.companion

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Base64
import de.faserf.hamqtt.LoopbackAdbClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Decoded audio/video frame received over `/ws/cast` from a paired phone.
 */
data class ReceivedCastFrame(
    val timestampUs: Long,
    val isAudio: Boolean,
    val isKeyFrame: Boolean,
    val payload: ByteArray,
)

/**
 * In-process listener implemented by `TvCastReceiverActivity` so Phone -> TV casting
 * renders live with zero external app install.
 */
fun interface CastFrameSink {
    fun onFrame(frame: ReceivedCastFrame)
}

object CastFrameHub {
    private val sinks = CopyOnWriteArraySet<CastFrameSink>()

    fun register(sink: CastFrameSink) { sinks.add(sink) }
    fun unregister(sink: CastFrameSink) { sinks.remove(sink) }
    fun hasListeners(): Boolean = sinks.isNotEmpty()

    fun dispatch(frame: ReceivedCastFrame) {
        sinks.forEach { sink ->
            runCatching { sink.onFrame(frame) }
        }
    }

    /**
     * Parses both:
     * - 13-byte `ScreenAudioCastController.encodeFramedPacket` header (flags, int64 ts, int32 len)
     * - 2-byte `CompanionWsTransport` header (type 1=video/2=audio, keyframe 0/1)
     */
    fun decodeBinaryFrame(raw: ByteArray): ReceivedCastFrame? {
        if (raw.size < 3) return null
        if (raw.size >= 13) {
            val flags = raw[0].toInt() and 0xFF
            val buf = ByteBuffer.wrap(raw, 1, 12).order(ByteOrder.BIG_ENDIAN)
            val tsUs = buf.long
            val len = buf.int
            if (len > 0 && len == raw.size - 13 && (flags and 0x03) != 0) {
                return ReceivedCastFrame(
                    timestampUs = tsUs,
                    isAudio = (flags and 0x02) != 0,
                    isKeyFrame = (flags and 0x04) != 0,
                    payload = raw.copyOfRange(13, raw.size),
                )
            }
        }
        val kind = raw[0].toInt() and 0xFF
        val keyFlag = raw[1].toInt() and 0xFF
        if (kind != 1 && kind != 2) return null
        return ReceivedCastFrame(
            timestampUs = System.nanoTime() / 1_000L,
            isAudio = kind == 2,
            isKeyFrame = keyFlag == 1,
            payload = raw.copyOfRange(2, raw.size),
        )
    }
}

sealed interface UninstallDecision {
    data object AllowUserUninstall : UninstallDecision
    data class RouteToDisable(val reason: String) : UninstallDecision
    data class Refuse(val reason: String) : UninstallDecision
}

/**
 * Safety Rule 1 enforcement helpers shared by actions and JVM unit tests.
 */
object CompanionSafetyRules {
    fun evaluateUninstall(
        packageName: String,
        isProtected: Boolean,
        isSystemApp: Boolean,
        isSafeDebloatCandidate: Boolean,
    ): UninstallDecision {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || isProtected) {
            return UninstallDecision.Refuse("Protected package cannot be uninstalled or disabled.")
        }
        if (isSystemApp) {
            return if (isSafeDebloatCandidate) {
                UninstallDecision.RouteToDisable("Built-in app: disabling with pm disable-user --user 0 instead of uninstalling.")
            } else {
                UninstallDecision.Refuse("Built-in system apps must never be uninstalled with pm uninstall --user 0.")
            }
        }
        return UninstallDecision.AllowUserUninstall
    }
}

/**
 * Extended Tellyscope-parity Companion actions:
 * - PNG screenshot via loopback ADB (`GET /api/v1/screenshot`)
 * - Per-app CPU / RAM / network summary (`GET /api/v1/app_stats`)
 * - Enriched `GET /api/v1/access` metadata matching `TvAccessManager` SHA-256 format
 */
object TvCompanionExtendedActions {
    private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun isValidPng(bytes: ByteArray): Boolean =
        bytes.size >= PNG_MAGIC.size && PNG_MAGIC.indices.all { bytes[it] == PNG_MAGIC[it] }

    fun isSystemPackage(context: Context, packageName: String): Boolean {
        val ai = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
            ?: return false
        return (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }

    suspend fun captureScreenshotPng(
        adb: LoopbackAdbClient,
        host: String,
        port: Int,
    ): Result<ByteArray> {
        val raw = adb.shell("screencap -p | base64 -w 0", host, port)
            .getOrElse { return Result.failure(it) }
            .trim()
        if (raw.isBlank()) return Result.failure(IllegalStateException("Empty screenshot output"))
        return runCatching {
            val decoded = Base64.decode(raw.replace(Regex("\\s+"), ""), Base64.DEFAULT)
            if (!isValidPng(decoded)) error("Invalid PNG header from screencap")
            decoded
        }
    }

    suspend fun fetchAppStatsJson(
        context: Context,
        adb: LoopbackAdbClient,
        host: String,
        port: Int,
    ): JSONObject {
        val psOut = adb.shell("ps -A -o PID,RSS,PCPU,NAME 2>/dev/null", host, port).getOrDefault("")
        val netOut = adb.shell("cat /proc/net/xt_qtaguid/stats 2>/dev/null || cat /proc/net/dev 2>/dev/null", host, port).getOrDefault("")
        val pm = context.packageManager
        val labels = mutableMapOf<String, String>()
        val stats = parseAppStats(psOut, netOut) { pkg ->
            labels.getOrPut(pkg) {
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(pkg.substringAfterLast('.'))
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("via", if (psOut.isNotBlank()) "adb" else "unavailable")
            .put("apps", stats)
    }

    fun parseAppStats(
        psOutput: String,
        netOutput: String,
        labelResolver: (String) -> String = { it.substringAfterLast('.') },
    ): JSONArray {
        val totalNetBytes = parseTotalNetBytes(netOutput)
        val merged = linkedMapOf<String, Triple<Float, Double, Int>>()
        psOutput.lineSequence().drop(1).forEach { line ->
            val cols = line.trim().split(Regex("\\s+"))
            if (cols.size < 4) return@forEach
            val rssKb = cols[1].toLongOrNull() ?: return@forEach
            val cpu = cols[2].toFloatOrNull() ?: 0f
            val procName = cols[3]
            if (!procName.contains('.') || procName.startsWith("/")) return@forEach
            val pkg = procName.substringBefore(':')
            val prev = merged[pkg]
            val rssMb = rssKb / 1024.0
            merged[pkg] = if (prev == null) {
                Triple(cpu, rssMb, 1)
            } else {
                Triple(prev.first + cpu, prev.second + rssMb, prev.third + 1)
            }
        }
        val arr = JSONArray()
        merged.entries
            .sortedByDescending { it.value.second }
            .take(60)
            .forEach { (pkg, triple) ->
                arr.put(
                    JSONObject()
                        .put("package", pkg)
                        .put("label", labelResolver(pkg))
                        .put("cpu_percent", Math.round(triple.first * 10.0) / 10.0)
                        .put("ram_mb", Math.round(triple.second * 10.0) / 10.0)
                        .put("processes", triple.third)
                        .put("device_net_bytes", totalNetBytes),
                )
            }
        return arr
    }

    fun enrichAccessDevices(devices: JSONArray, nowMs: Long = System.currentTimeMillis()): JSONArray {
        val out = JSONArray()
        for (i in 0 until devices.length()) {
            val d = devices.optJSONObject(i) ?: continue
            val id = d.optString("id")
            val name = d.optString("name")
            val pairedAt = d.optLong("paired_at", 0L)
            val lastSeen = d.optLong("last_seen", 0L)
            val fp = formatSha256Fingerprint("$id:$name:$pairedAt")
            out.put(
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("label", name)
                    .put("ip", d.optString("ip"))
                    .put("paired_at", pairedAt)
                    .put("last_seen", lastSeen)
                    .put("fingerprint_sha256", fp)
                    .put("active", (nowMs - lastSeen) in 0..60_000L),
            )
        }
        return out
    }

    fun formatSha256Fingerprint(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        return digest.joinToString(":") { "%02X".format(it) }
    }

    private fun parseTotalNetBytes(raw: String): Long {
        var total = 0L
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.contains(":") && !trimmed.startsWith("lo:")) {
                val cols = trimmed.substringAfter(":").trim().split(Regex("\\s+"))
                if (cols.size >= 9) total += (cols[0].toLongOrNull() ?: 0L) + (cols[8].toLongOrNull() ?: 0L)
            }
        }
        return total
    }

    fun resolveSafeLogFile(cacheDir: File, name: String): File =
        File(cacheDir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
}
