package de.faserf.hermesjarvis

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.hardware.input.InputManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * Full-parity Jarvis TV system inspector: storage, RAM, CPU %, network throughput,
 * connected peripherals, installed app list, downloads browser, and APK metadata inspection.
 */
object HermesSystemInspector {
    private var lastCpuSample: Pair<Long, Long>? = null
    private var lastNetSample: Pair<Long, Long>? = null

    fun getVitals(context: Context): JSONObject {
        val out = JSONObject()
        runCatching {
            val stat = StatFs(Environment.getDataDirectory().absolutePath)
            val totalGb = Math.round((stat.totalBytes / 1_073_741_824.0) * 10.0) / 10.0
            val freeGb = Math.round((stat.availableBytes / 1_073_741_824.0) * 10.0) / 10.0
            out.put("storage_free_gb", freeGb).put("storage_total_gb", totalGb)
        }
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val usedPct = if (mi.totalMem > 0) Math.round(((mi.totalMem - mi.availMem) * 100.0) / mi.totalMem) else 0
            out.put("ram_used_pct", usedPct).put("ram_total_mb", mi.totalMem / 1_048_576L).put("low_memory", mi.lowMemory)
        }
        out.put("cpu_percent", sampleCpuPercent())
        out.put("net_kbps", Math.round((sampleNetBytesPerSec() / 1024.0) * 10.0) / 10.0)
        out.put("peripherals", getConnectedPeripherals(context))
        out.put("manufacturer", Build.MANUFACTURER)
        out.put("model", Build.MODEL)
        out.put("android_version", Build.VERSION.RELEASE)
        out.put("sdk", Build.VERSION.SDK_INT)
        return out
    }

    private fun sampleCpuPercent(): Int = runCatching {
        RandomAccessFile("/proc/stat", "r").use { raf ->
            val parts = raf.readLine().trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return@runCatching 0
            val idle = parts[3]
            val total = parts.sum()
            val prev = lastCpuSample
            lastCpuSample = idle to total
            if (prev == null || total <= prev.second) return@runCatching 0
            val dt = total - prev.second
            val di = idle - prev.first
            (((dt - di) * 100L) / dt).toInt().coerceIn(0, 100)
        }
    }.getOrDefault(0)

    private fun sampleNetBytesPerSec(): Long = runCatching {
        val now = System.currentTimeMillis()
        var total = 0L
        File("/proc/net/dev").forEachLine { line ->
            if (!line.contains(":") || line.trimStart().startsWith("lo:")) return@forEachLine
            val cols = line.substringAfter(":").trim().split(Regex("\\s+"))
            if (cols.size >= 9) total += (cols[0].toLongOrNull() ?: 0L) + (cols[8].toLongOrNull() ?: 0L)
        }
        val prev = lastNetSample
        lastNetSample = now to total
        if (prev == null || now <= prev.first) return@runCatching 0L
        ((total - prev.second) * 1000L) / (now - prev.first)
    }.getOrDefault(0L)

    fun getConnectedPeripherals(context: Context): JSONArray {
        val arr = JSONArray()
        runCatching {
            val im = context.getSystemService(Context.INPUT_SERVICE) as InputManager
            im.inputDeviceIds.forEach { id ->
                im.getInputDevice(id)?.let { dev ->
                    if (!dev.isVirtual) arr.put(JSONObject().put("name", dev.name).put("id", dev.id))
                }
            }
        }
        return arr
    }

    fun listInstalledApps(context: Context): JSONArray {
        val arr = JSONArray()
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        pm.queryIntentActivities(intent, 0).distinctBy { it.activityInfo.packageName }.forEach { ri ->
            val ai = ri.activityInfo.applicationInfo
            val system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            arr.put(JSONObject().put("package", ai.packageName).put("label", ri.loadLabel(pm).toString()).put("system", system))
        }
        return arr
    }

    fun listDownloads(): JSONArray {
        val arr = JSONArray()
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.isDirectory) return arr
        dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedByDescending { it.lastModified() }?.take(40)?.forEach { f ->
            arr.put(JSONObject().put("name", f.name).put("size_mb", Math.round((f.length() / 1_048_576.0) * 10.0) / 10.0).put("is_apk", f.name.endsWith(".apk", true)))
        }
        return arr
    }

    fun inspectApk(context: Context, file: File): JSONObject {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: return JSONObject().put("ok", false).put("error", "Invalid APK")
        return JSONObject().put("ok", true).put("package", info.packageName).put("version_name", info.versionName ?: "")
    }
}
