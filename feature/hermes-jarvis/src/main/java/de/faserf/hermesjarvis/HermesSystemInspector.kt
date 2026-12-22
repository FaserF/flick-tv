package de.faserf.hermesjarvis

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Ported from Jarvis `HermesTvSystemInspector.kt` & `HermesTvFileAndSideloadManager.kt`
 * providing native hardware vitals and download/APK inspection for the Hermes tab.
 */
object HermesSystemInspector {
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
            out.put("ram_used_pct", usedPct).put("ram_total_mb", mi.totalMem / 1_048_576L)
        }
        out.put("manufacturer", Build.MANUFACTURER)
        out.put("model", Build.MODEL)
        out.put("android_version", Build.VERSION.RELEASE)
        out.put("sdk", Build.VERSION.SDK_INT)
        return out
    }

    fun listDownloads(): JSONArray {
        val arr = JSONArray()
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.isDirectory) return arr
        dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(40)
            ?.forEach { f ->
                arr.put(
                    JSONObject()
                        .put("name", f.name)
                        .put("size_mb", Math.round((f.length() / 1_048_576.0) * 10.0) / 10.0)
                        .put("is_apk", f.name.endsWith(".apk", ignoreCase = true)),
                )
            }
        return arr
    }

    fun inspectApk(context: Context, file: File): JSONObject {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: return JSONObject().put("ok", false).put("error", "Invalid APK")
        return JSONObject()
            .put("ok", true)
            .put("package", info.packageName)
            .put("version_name", info.versionName ?: "")
    }
}
