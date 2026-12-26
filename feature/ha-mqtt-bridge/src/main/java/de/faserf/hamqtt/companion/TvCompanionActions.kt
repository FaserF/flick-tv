package de.faserf.hamqtt.companion

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Environment
import android.view.KeyEvent
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.LoopbackAdbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Hybrid TV Companion action engine combining fast native Android APIs (< 5ms)
 * with internal loopback ADB (`127.0.0.1:5555`) for privileged actions:
 * force-stop, silent APK/split-APK install, debloat/undo, tweaks, and shell.
 */
class TvCompanionActions(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val auth: CompanionAuthStore,
) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vitals = TvCompanionVitals(context, configStore, adb, auth, audio)
    val tclTv = TclTvLocalController(context, adb, ::adbHost, ::adbPort)
    val tclOptimizer = TclTvOptimizer(context, adb, ::adbHost, ::adbPort)

    fun resolveDeviceId(): String = vitals.resolveDeviceId()
    fun resolveDeviceName(): String = vitals.resolveDeviceName()

    private fun adbHost(): String = configStore.current.localAdbHost.ifBlank { "127.0.0.1" }
    private fun adbPort(): Int = configStore.current.localAdbPort.takeIf { it > 0 } ?: 5555

    suspend fun sendKey(keyName: String): JSONObject {
        val k = keyName.trim().uppercase()
        if (!VolumeInputDebouncer.shouldAllow(k)) {
            return JSONObject().put("ok", true).put("via", "debounced").put("key", k)
        }
        val nativeOk = when (k) {
            "VOLUME_UP" -> { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); true }
            "VOLUME_DOWN" -> { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); true }
            "MUTE", "VOLUME_MUTE" -> { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI); true }
            "BACK" -> LauncherAccessibilityService.instance?.performGlobalKey("back") == true
            "HOME" -> LauncherAccessibilityService.instance?.performGlobalKey("home") == true
            "MEDIA_PLAY_PAUSE", "PLAY_PAUSE" -> { LauncherNotificationListenerService.sendTransportCommand(context, "play_pause"); true }
            "MEDIA_NEXT", "NEXT" -> { LauncherNotificationListenerService.sendTransportCommand(context, "next"); true }
            "MEDIA_PREVIOUS", "PREV" -> { LauncherNotificationListenerService.sendTransportCommand(context, "prev"); true }
            else -> false
        }
        if (nativeOk) return JSONObject().put("ok", true).put("via", "native").put("key", k)
        val code = keyCodeMap[k] ?: return JSONObject().put("ok", false).put("error", "Unknown key '$k'")
        val res = adb.sendKeyEvent(code, adbHost(), adbPort())
        return if (res.isSuccess) JSONObject().put("ok", true).put("via", "adb").put("key", k)
        else JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Key failed")
    }

    suspend fun sendText(text: String): JSONObject {
        if (text.isEmpty()) return JSONObject().put("ok", false).put("error", "Empty text")
        if (LauncherAccessibilityService.instance?.injectText(text) == true) {
            return JSONObject().put("ok", true).put("via", "accessibility")
        }
        val res = adb.inputText(text, adbHost(), adbPort())
        return if (res.isSuccess) JSONObject().put("ok", true).put("via", "adb")
        else JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Text input failed")
    }

    suspend fun sendPointer(xPct: Float, yPct: Float, dx: Int = 0, dy: Int = 0, click: Boolean = false): JSONObject {
        if (click && LauncherAccessibilityService.instance?.performTap(xPct, yPct) == true) {
            return JSONObject().put("ok", true).put("via", "accessibility")
        }
        val dm = context.resources.displayMetrics
        val cmd = if (click) {
            val px = (xPct.coerceIn(0f, 1f) * dm.widthPixels).toInt()
            val py = (yPct.coerceIn(0f, 1f) * dm.heightPixels).toInt()
            "input tap $px $py"
        } else {
            val cx = dm.widthPixels / 2
            val cy = dm.heightPixels / 2
            val tx = (cx + dx * 6).coerceIn(0, dm.widthPixels)
            val ty = (cy + dy * 6).coerceIn(0, dm.heightPixels)
            "input swipe $cx $cy $tx $ty 120"
        }
        val res = adb.shell(cmd, adbHost(), adbPort())
        return if (res.isSuccess) JSONObject().put("ok", true).put("via", "adb")
        else JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Pointer failed")
    }

    fun getVitalsJson(): JSONObject = vitals.getVitalsJson()

    fun listAppsJson(): JSONObject {
        val pm = context.packageManager
        val arr = JSONArray()
        val intents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        )
        val seen = mutableSetOf<String>()
        intents.forEach { intent ->
            pm.queryIntentActivities(intent, 0).forEach { ri ->
                val pkg = ri.activityInfo.packageName
                if (!seen.add(pkg)) return@forEach
                val ai = ri.activityInfo.applicationInfo
                val system = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                val ver = runCatching { pm.getPackageInfo(pkg, 0).versionName.orEmpty() }.getOrDefault("")
                arr.put(JSONObject().put("package", pkg).put("label", ri.loadLabel(pm).toString()).put("system", system).put("version", ver))
            }
        }
        return JSONObject().put("ok", true).put("apps", arr)
    }

    fun launchApp(pkg: String): JSONObject {
        val cleanPkg = pkg.trim()
        if (!PACKAGE_NAME_RE.matches(cleanPkg)) return JSONObject().put("ok", false).put("error", "Invalid package name")
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(cleanPkg) ?: pm.getLaunchIntentForPackage(cleanPkg)
            ?: return JSONObject().put("ok", false).put("error", "App not launchable")
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            JSONObject().put("ok", true).put("package", cleanPkg)
        }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Launch failed") }
    }

    suspend fun uninstallApp(pkg: String): JSONObject {
        val cleanPkg = pkg.trim()
        if (!PACKAGE_NAME_RE.matches(cleanPkg)) {
            return JSONObject().put("ok", false).put("error", "Invalid package name").put("blocked", true)
        }
        val isProtected = cleanPkg == context.packageName || cleanPkg in TvDebloatCatalog.protectedPackages
        val isSystem = TvCompanionExtendedActions.isSystemPackage(context, cleanPkg)
        val isSafeDebloat = TvDebloatCatalog.isSafeToDisable(cleanPkg)
        return when (val decision = CompanionSafetyRules.evaluateUninstall(cleanPkg, isProtected, isSystem, isSafeDebloat)) {
            is UninstallDecision.Refuse -> JSONObject().put("ok", false).put("error", decision.reason).put("blocked", true)
            is UninstallDecision.RouteToDisable -> {
                val disableRes = adb.shell("pm disable-user --user 0 $cleanPkg", adbHost(), adbPort())
                val ok = disableRes.isSuccess && !disableRes.getOrDefault("").contains("Exception", true)
                if (ok) TvDebloatCatalog.recordDisabled(context, cleanPkg)
                JSONObject()
                    .put("ok", ok)
                    .put("via", "disable-user")
                    .put("package", cleanPkg)
                    .put("message", decision.reason)
            }
            UninstallDecision.AllowUserUninstall -> {
                val res = adb.shell("pm uninstall $cleanPkg", adbHost(), adbPort())
                if (res.isSuccess && res.getOrDefault("").contains("Success", true)) {
                    return JSONObject().put("ok", true).put("via", "adb").put("package", cleanPkg)
                }
                runCatching {
                    val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$cleanPkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    JSONObject().put("ok", true).put("via", "intent").put("package", cleanPkg)
                }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Uninstall failed") }
            }
        }
    }

    suspend fun captureScreenshotPng(): Result<ByteArray> =
        TvCompanionExtendedActions.captureScreenshotPng(adb, adbHost(), adbPort())

    suspend fun listAppStatsJson(): JSONObject =
        TvCompanionExtendedActions.fetchAppStatsJson(context, adb, adbHost(), adbPort())

    suspend fun listProcessesJson(): JSONObject = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val labelCache = mutableMapOf<String, String>()
        fun labelFor(pkg: String): String = labelCache.getOrPut(pkg) {
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg.substringAfterLast('.'))
        }
        val rows = mutableListOf<JSONObject>()
        val ps = adb.shell("ps -A -o PID,RSS,NAME", adbHost(), adbPort())
        if (ps.isSuccess) {
            ps.getOrDefault("").lineSequence().drop(1).forEach { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size < 3) return@forEach
                val pid = parts[0].toIntOrNull() ?: return@forEach
                val rssKb = parts[1].toLongOrNull() ?: return@forEach
                val name = parts[2]
                if (!name.contains('.') || name.startsWith("/")) return@forEach
                val pkg = name.substringBefore(':')
                rows.add(JSONObject().put("pid", pid).put("package", pkg).put("process", name).put("label", labelFor(pkg)).put("rss_mb", Math.round((rssKb / 1024.0) * 10.0) / 10.0))
            }
        } else {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.runningAppProcesses?.forEach { proc ->
                val pkg = proc.pkgList.firstOrNull() ?: proc.processName.substringBefore(':')
                rows.add(JSONObject().put("pid", proc.pid).put("package", pkg).put("process", proc.processName).put("label", labelFor(pkg)).put("rss_mb", 0))
            }
        }
        val sorted = rows.sortedByDescending { it.optDouble("rss_mb", 0.0) }.take(80)
        JSONObject().put("ok", true).put("via", if (ps.isSuccess) "adb" else "am").put("processes", JSONArray().apply { sorted.forEach(::put) })
    }

    suspend fun stopProcess(pkg: String): JSONObject {
        val cleanPkg = pkg.trim()
        if (!PACKAGE_NAME_RE.matches(cleanPkg)) {
            return JSONObject().put("ok", false).put("error", "Invalid package name")
        }
        if (cleanPkg == context.packageName || cleanPkg in TvDebloatCatalog.protectedPackages) {
            return JSONObject().put("ok", false).put("error", "Cannot stop protected package")
        }
        val res = adb.shell("am force-stop $cleanPkg", adbHost(), adbPort())
        if (res.isSuccess) return JSONObject().put("ok", true).put("via", "force-stop").put("package", cleanPkg)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        runCatching { am.killBackgroundProcesses(cleanPkg) }
        return JSONObject().put("ok", true).put("via", "kill-background").put("package", cleanPkg)
    }

    suspend fun installUploadedFile(file: File, filename: String): JSONObject = withContext(Dispatchers.IO) {
        val lower = filename.lowercase()
        val isSplit = lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm")
        if (!isSplit) {
            val res = adb.installApk(file, replace = true, host = adbHost(), port = adbPort())
            if (res.isSuccess) return@withContext JSONObject().put("ok", true).put("via", "adb-silent").put("output", res.getOrDefault("").trim())
            return@withContext JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Install failed (enable local ADB on 127.0.0.1:5555)")
        }
        val tempDir = File(context.cacheDir, "split_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val apkFiles = mutableListOf<File>()
            var totalBytes = 0L
            var entryCount = 0
            val buf = ByteArray(8192)
            ZipInputStream(file.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val norm = entry.name.replace('\\', '/')
                    if (norm.startsWith("/") || norm.split('/').any { it == ".." }) {
                        return@withContext JSONObject().put("ok", false).put("error", "Blocked unsafe archive entry")
                    }
                    if (!entry.isDirectory && norm.endsWith(".apk", true)) {
                        entryCount++
                        if (entryCount > MAX_SPLIT_ENTRIES) {
                            return@withContext JSONObject().put("ok", false).put("error", "Bundle exceeds entry limit")
                        }
                        val dest = File(tempDir, "${entryCount - 1}_split.apk")
                        dest.outputStream().buffered().use { out ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > MAX_SPLIT_BYTES) {
                                    return@withContext JSONObject().put("ok", false).put("error", "Bundle exceeds extracted size limit")
                                }
                                out.write(buf, 0, n)
                            }
                        }
                        apkFiles.add(dest)
                    }
                    entry = zis.nextEntry
                }
            }
            if (apkFiles.isEmpty()) return@withContext JSONObject().put("ok", false).put("error", "No APK entries found in bundle")
            val create = adb.shell("pm install-create -r -d", adbHost(), adbPort()).getOrElse {
                return@withContext JSONObject().put("ok", false).put("error", it.message ?: "install-create failed")
            }
            val sessionId = Regex("""\[(\d+)\]""").find(create)?.groupValues?.get(1)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Could not parse session id: $create")
            val remoteList = mutableListOf<String>()
            try {
                for ((idx, apk) in apkFiles.withIndex()) {
                    val remote = "/data/local/tmp/split_${sessionId}_$idx.apk"
                    val pushed = adb.pushFile(apk, remote, adbHost(), adbPort())
                    if (pushed.isFailure) return@withContext JSONObject().put("ok", false).put("error", "ADB push failed for split ${apk.name}")
                    remoteList.add(remote)
                    adb.shell("pm install-write -S ${apk.length()} $sessionId ${idx}_split.apk '$remote'", adbHost(), adbPort())
                }
                val commit = adb.shell("pm install-commit $sessionId", adbHost(), adbPort()).getOrDefault("")
                JSONObject().put("ok", commit.contains("Success", true)).put("via", "adb-split").put("output", commit.trim())
            } finally {
                if (remoteList.isNotEmpty()) {
                    adb.shell("rm -f ${remoteList.joinToString(" ") { "'$it'" }}", adbHost(), adbPort())
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    fun resolveSafePath(relPath: String): File? {
        val clean = relPath.trim().trimStart('/').replace('\\', '/')
        if (clean.startsWith("app/", ignoreCase = true) || clean.equals("app", ignoreCase = true)) {
            val dropsRoot = File(context.filesDir, "companion_drops").canonicalFile
            val sub = clean.removePrefix("app").removePrefix("APP").trimStart('/')
            val candidate = if (sub.isBlank()) dropsRoot else File(dropsRoot, sub).canonicalFile
            return if (candidate.path == dropsRoot.path || candidate.path.startsWith(dropsRoot.path + File.separator)) candidate else null
        }
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val candidate = if (clean.isBlank()) root else File(root, clean).canonicalFile
        return if (candidate.path == root.path || candidate.path.startsWith(root.path + File.separator)) candidate else null
    }

    fun listFilesJson(relPath: String): JSONObject {
        val dir = resolveSafePath(relPath) ?: return JSONObject().put("ok", false).put("error", "Invalid path")
        if (!dir.exists() || !dir.isDirectory) return JSONObject().put("ok", false).put("error", "Directory not found")
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val arr = JSONArray()
        dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))?.take(120)?.forEach { f ->
            val rel = f.canonicalPath.removePrefix(root.path).trimStart('/')
            arr.put(
                JSONObject()
                    .put("name", f.name)
                    .put("path", rel)
                    .put("dir", f.isDirectory)
                    .put("size", f.length())
                    .put("modified", f.lastModified())
                    .put("is_apk", !f.isDirectory && f.name.lowercase().let { it.endsWith(".apk") || it.endsWith(".xapk") || it.endsWith(".apks") }),
            )
        }
        return JSONObject().put("ok", true).put("path", dir.canonicalPath.removePrefix(root.path).trimStart('/')).put("files", arr)
    }

    fun saveUploadedFile(relDir: String, fileName: String, input: InputStream): JSONObject {
        val dir = resolveSafePath(relDir) ?: return JSONObject().put("ok", false).put("error", "Invalid path")
        if (!dir.exists()) dir.mkdirs()
        val safeName = File(fileName).name.ifBlank { "upload_${System.currentTimeMillis()}" }
        val target = File(dir, safeName)
        val bytes = target.outputStream().buffered().use { out -> input.copyTo(out) }
        return JSONObject().put("ok", true).put("name", safeName).put("bytes", bytes)
    }

    fun deleteFile(relPath: String): JSONObject {
        val target = resolveSafePath(relPath) ?: return JSONObject().put("ok", false).put("error", "Invalid path")
        val extRoot = Environment.getExternalStorageDirectory().canonicalFile
        val dropsRoot = File(context.filesDir, "companion_drops").canonicalFile
        if (target.path == extRoot.path || target.path == dropsRoot.path || !target.exists()) {
            return JSONObject().put("ok", false).put("error", "Cannot delete path")
        }
        val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
        return JSONObject().put("ok", ok)
    }

    fun listDebloatJson(): JSONObject {
        val installed = context.packageManager.getInstalledPackages(0).mapTo(mutableSetOf()) { it.packageName }
        return TvDebloatCatalog.toJson(installed, TvDebloatCatalog.getDisabledHistory(context)).put("ok", true)
    }

    suspend fun applyDebloat(packages: List<String>): JSONObject {
        val results = JSONArray()
        packages.forEach { raw ->
            val pkg = raw.trim()
            if (!PACKAGE_NAME_RE.matches(pkg) || !TvDebloatCatalog.isSafeToDisable(pkg)) {
                results.put(JSONObject().put("package", pkg).put("ok", false).put("error", "Not in safe debloat catalog"))
                return@forEach
            }
            val res = adb.shell("pm disable-user --user 0 $pkg", adbHost(), adbPort())
            val ok = res.isSuccess && !res.getOrDefault("").contains("Exception", true)
            if (ok) TvDebloatCatalog.recordDisabled(context, pkg)
            results.put(JSONObject().put("package", pkg).put("ok", ok).put("output", res.getOrDefault("").trim()))
        }
        return JSONObject().put("ok", true).put("results", results)
    }

    suspend fun undoDebloat(packages: List<String>): JSONObject {
        val history = TvDebloatCatalog.getDisabledHistory(context)
        val results = JSONArray()
        packages.forEach { raw ->
            val pkg = raw.trim()
            if (!PACKAGE_NAME_RE.matches(pkg) || (!TvDebloatCatalog.isSafeToDisable(pkg) && pkg !in history)) {
                results.put(JSONObject().put("package", pkg).put("ok", false).put("error", "Package not in safe catalog or disabled history"))
                return@forEach
            }
            val res = adb.shell("pm enable $pkg", adbHost(), adbPort())
            val ok = res.isSuccess && !res.getOrDefault("").contains("Exception", true)
            if (ok) TvDebloatCatalog.recordRestored(context, pkg)
            results.put(JSONObject().put("package", pkg).put("ok", ok).put("output", res.getOrDefault("").trim()))
        }
        return JSONObject().put("ok", true).put("results", results)
    }

    suspend fun getTweaksJson(): JSONObject {
        val dnsMode = adb.shell("settings get global private_dns_mode", adbHost(), adbPort()).getOrDefault("off").trim()
        val dnsHost = adb.shell("settings get global private_dns_specifier", adbHost(), adbPort()).getOrDefault("").trim()
        val anim = adb.shell("settings get global animator_duration_scale", adbHost(), adbPort()).getOrDefault("1.0").trim()
        val out = JSONObject()
            .put("ok", true)
            .put("private_dns_mode", dnsMode)
            .put("private_dns_host", dnsHost)
            .put("animation_scale", anim)
        if (tclTv.isTclTv()) {
            val tclState = tclTv.getStateJson()
            out.put("tcl_audio_only", tclState.optBoolean("audio_only", false))
            out.put("tcl_audio_output", tclState.opt("audio_output"))
        }
        return out
    }

    suspend fun getTclTvStateJson(): JSONObject = tclTv.getStateJson()

    suspend fun setTclAudioOnly(enabled: Boolean?): JSONObject = tclTv.setAudioOnly(enabled)

    suspend fun setTclAudioOutput(output: String): JSONObject = tclTv.setAudioOutput(output)

    fun openTclTvSettings(section: String = "main"): JSONObject = tclTv.openSettings(section)

    suspend fun getTclTvAuditJson(): JSONObject = tclOptimizer.runAuditJson()

    suspend fun applyTclOptimization(id: String = "all"): JSONObject = tclOptimizer.applyOptimization(id)

    suspend fun applyTweak(key: String, value: String): JSONObject {
        when (key.lowercase()) {
            "tcl_audio_only" -> {
                val parsed = when (value.trim().lowercase()) {
                    "true", "1", "on", "yes" -> true
                    "false", "0", "off", "no" -> false
                    else -> null
                }
                return tclTv.setAudioOnly(parsed)
            }
            "tcl_audio_output" -> return tclTv.setAudioOutput(value)
        }
        val cmd = when (key.lowercase()) {
            "private_dns" -> if (value.isBlank() || value.equals("off", true)) {
                "settings put global private_dns_mode off"
            } else {
                val safeHost = value.trim().replace(Regex("[^a-zA-Z0-9.-]"), "")
                "settings put global private_dns_mode hostname && settings put global private_dns_specifier $safeHost"
            }
            "animation_scale" -> {
                val safe = value.toFloatOrNull()?.coerceIn(0f, 2f)?.toString() ?: "1.0"
                "settings put global window_animation_scale $safe && settings put global transition_animation_scale $safe && settings put global animator_duration_scale $safe"
            }
            "clear_caches" -> "pm trim-caches 999999999999"
            else -> return JSONObject().put("ok", false).put("error", "Unknown tweak '$key'")
        }
        val res = adb.shell(cmd, adbHost(), adbPort())
        return JSONObject().put("ok", res.isSuccess).put("output", res.getOrDefault("").trim())
    }

    suspend fun learnSendEvent(durationSeconds: Int = 15): JSONObject = withContext(Dispatchers.IO) {
        val clamped = durationSeconds.coerceIn(1, 15)
        val res = adb.shell("timeout $clamped getevent -lt 2>&1 || true", adbHost(), adbPort())
        adb.close()
        if (res.isFailure) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", res.exceptionOrNull()?.message ?: "getevent capture failed")
        }
        val events = JSONArray()
        res.getOrDefault("").lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("[") || it.contains("EV_") }
            .take(200)
            .forEach { events.put(it) }
        JSONObject()
            .put("ok", true)
            .put("duration_s", clamped)
            .put("count", events.length())
            .put("events", events)
    }

    suspend fun runShell(command: String): JSONObject {
        val clean = command.trim()
        if (clean.isBlank()) return JSONObject().put("ok", false).put("error", "Empty command")
        val res = adb.shell(clean, adbHost(), adbPort())
        return if (res.isSuccess) JSONObject().put("ok", true).put("output", res.getOrDefault("").take(32_768))
        else JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Shell failed")
    }

    companion object {
        private val PACKAGE_NAME_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
        private const val MAX_SPLIT_ENTRIES = 64
        private const val MAX_SPLIT_BYTES = 512L * 1024L * 1024L
        private val keyCodeMap = mapOf(
            "DPAD_UP" to KeyEvent.KEYCODE_DPAD_UP,
            "DPAD_DOWN" to KeyEvent.KEYCODE_DPAD_DOWN,
            "DPAD_LEFT" to KeyEvent.KEYCODE_DPAD_LEFT,
            "DPAD_RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "DPAD_CENTER" to KeyEvent.KEYCODE_DPAD_CENTER,
            "ENTER" to KeyEvent.KEYCODE_ENTER,
            "OK" to KeyEvent.KEYCODE_DPAD_CENTER,
            "BACK" to KeyEvent.KEYCODE_BACK,
            "HOME" to KeyEvent.KEYCODE_HOME,
            "MENU" to KeyEvent.KEYCODE_MENU,
            "SETTINGS" to KeyEvent.KEYCODE_SETTINGS,
            "POWER" to KeyEvent.KEYCODE_POWER,
            "SLEEP" to KeyEvent.KEYCODE_SLEEP,
            "WAKEUP" to KeyEvent.KEYCODE_WAKEUP,
            "VOLUME_UP" to KeyEvent.KEYCODE_VOLUME_UP,
            "VOLUME_DOWN" to KeyEvent.KEYCODE_VOLUME_DOWN,
            "MUTE" to KeyEvent.KEYCODE_VOLUME_MUTE,
            "MEDIA_PLAY_PAUSE" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "MEDIA_NEXT" to KeyEvent.KEYCODE_MEDIA_NEXT,
            "MEDIA_PREVIOUS" to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
    }
}
