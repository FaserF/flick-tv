// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.app.ActivityManager
import android.content.Context
import android.media.AudioManager
import android.net.TrafficStats
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.LoopbackAdbClient
import org.json.JSONObject
import java.io.RandomAccessFile

/**
 * Collects live device vitals, media state, and stable identity metadata for
 * [TvCompanionServer] (`/api/v1/info`, `/api/v1/vitals`, and `/ws` vitals push).
 */
internal class TvCompanionVitals(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val auth: CompanionAuthStore,
    private val audio: AudioManager,
) {
    private var lastCpu: Pair<Long, Long>? = null
    private var lastNetStats: Triple<Long, Long, Long>? = null

    fun resolveDeviceId(): String {
        val raw = configStore.current.deviceId.trim()
        if (raw.isNotBlank() && !raw.equals("unknown", ignoreCase = true)) return raw
        val modelSlug = Build.MODEL.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "android" }.take(24)
        val androidId = runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull().orEmpty()
        val suffix = if (androidId.isNotBlank()) androidId.takeLast(6).lowercase() else "local"
        return "${modelSlug}_$suffix"
    }

    fun resolveDeviceName(): String {
        val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
        val raw = configStore.current.deviceName.trim()
        return if (raw.isBlank() || (!isTv && raw.equals("Android TV", ignoreCase = true))) Build.MODEL else raw
    }

    fun getVitalsJson(): JSONObject {
        val out = JSONObject()
        runCatching {
            val stat = StatFs(Environment.getDataDirectory().absolutePath)
            val freePct = if (stat.totalBytes > 0L) Math.round((stat.availableBytes * 100.0) / stat.totalBytes * 10.0) / 10.0 else 0.0
            out.put("storage_free_gb", Math.round((stat.availableBytes / 1_073_741_824.0) * 10.0) / 10.0)
                .put("storage_total_gb", Math.round((stat.totalBytes / 1_073_741_824.0) * 10.0) / 10.0)
                .put("storage_free_percent", freePct)
        }
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val usedPct = if (mi.totalMem > 0) Math.round(((mi.totalMem - mi.availMem) * 100.0) / mi.totalMem) else 0L
            out.put("ram_used_pct", usedPct).put("ram_percent", usedPct).put("ram_total_mb", mi.totalMem / 1_048_576L)
        }
        val (netTotalKbps, netRxKbps, netTxKbps) = sampleNetRatesKbps()
        val fgPkg = LauncherAccessibilityService.foregroundPackage
        val fgName = if (fgPkg.isNotBlank()) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(fgPkg, 0)).toString()
            }.getOrDefault(fgPkg)
        } else {
            ""
        }
        val screenOn = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volLevel = Math.round((audio.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / maxVol) * 100.0) / 100.0
        val isMuted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audio.isStreamMute(AudioManager.STREAM_MUSIC)
        } else {
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        }
        val mediaSnap = LauncherNotificationListenerService.media.value
        val nowPlaying = JSONObject()
            .put("active", mediaSnap.isActive)
            .put("state", mediaSnap.state)
            .put("title", mediaSnap.title)
            .put("artist", mediaSnap.artist)
            .put("package", mediaSnap.packageName)
        val mediaObj = JSONObject()
            .put("state", mediaSnap.state)
            .put("title", mediaSnap.title)
            .put("artist", mediaSnap.artist)
            .put("app_id", mediaSnap.packageName)
            .put("volume_level", volLevel)
            .put("is_volume_muted", isMuted)
        return out
            .put("device_id", resolveDeviceId())
            .put("device_name", resolveDeviceName())
            .put("cpu_percent", sampleCpuPercent())
            .put("net_kbps", netTotalKbps)
            .put("net_rx_kbps", netRxKbps)
            .put("net_tx_kbps", netTxKbps)
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("android_version", Build.VERSION.RELEASE)
            .put("foreground", fgPkg)
            .put("foreground_app", fgPkg)
            .put("foreground_app_name", fgName)
            .put("screen_on", screenOn)
            .put("adb_ready", adb.connected)
            .put("local_adb_ready", adb.connected)
            .put("accessibility_ready", LauncherAccessibilityService.instance != null)
            .put("error_count", 0)
            .put("volume_level", volLevel)
            .put("is_volume_muted", isMuted)
            .put("now_playing", nowPlaying)
            .put("media", mediaObj)
            .put("paired_devices", auth.deviceCount())
    }

    private fun sampleCpuPercent(): Int = runCatching {
        RandomAccessFile("/proc/stat", "r").use { raf ->
            val parts = raf.readLine().trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return@runCatching 0
            val idle = parts[3]
            val total = parts.sum()
            val prev = lastCpu
            lastCpu = idle to total
            if (prev == null || total <= prev.second) return@runCatching 0
            val dt = total - prev.second
            val di = idle - prev.first
            (((dt - di) * 100L) / dt).toInt().coerceIn(0, 100)
        }
    }.getOrDefault(0)

    private fun sampleNetRatesKbps(): Triple<Double, Double, Double> = runCatching {
        val now = System.currentTimeMillis()
        val rx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val tx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val prev = lastNetStats
        lastNetStats = Triple(now, rx, tx)
        if (prev == null || now <= prev.first) return@runCatching Triple(0.0, 0.0, 0.0)
        val dtMs = (now - prev.first).coerceAtLeast(1L)
        val rxKbps = Math.round((((rx - prev.second).coerceAtLeast(0L) * 1000.0 / dtMs) / 1024.0) * 10.0) / 10.0
        val txKbps = Math.round((((tx - prev.third).coerceAtLeast(0L) * 1000.0 / dtMs) / 1024.0) * 10.0) / 10.0
        val totalKbps = Math.round((rxKbps + txKbps) * 10.0) / 10.0
        Triple(totalKbps, rxKbps, txKbps)
    }.getOrDefault(Triple(0.0, 0.0, 0.0))
}
