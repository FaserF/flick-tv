// SPDX-License-Identifier: MIT
package de.faserf.appstore

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LoopbackAdbClient
import de.faserf.updater.SessionInstaller
import de.faserf.updater.UpdateResultReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Downloads single APKs, multi-URL split APK sets, or split-APK bundles (`.apkm`, `.xapk`, `.apks`)
 * with zip-slip protection and optional SHA-256 verification. Installs via tiered escalation:
 * Shizuku (`pm install-create/write/commit`) -> Root -> Loopback ADB (single APK) ->
 * Android `PackageInstaller.Session` (multi-APK aware).
 */
class StorePackageInstallerBridge(
    private val context: Context,
    private val adbClient: LoopbackAdbClient = LoopbackAdbClient(File(context.filesDir, "adb_keys")),
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun downloadAndInstall(
        request: InstallRequest,
        downloadUrl: String,
    ): InstallStatus = downloadAndInstallAll(request, listOf(downloadUrl))

    suspend fun downloadAndInstallAll(
        request: InstallRequest,
        downloadUrls: List<String>,
    ): InstallStatus = withContext(Dispatchers.IO) {
        val urls = downloadUrls.map { it.trim() }.filter { it.isNotEmpty() }
        if (urls.isEmpty()) {
            return@withContext InstallStatus(request.appId, request.backend, InstallState.FAILED, "No download URLs provided.")
        }
        if (urls.any { !it.startsWith("https://") }) {
            return@withContext InstallStatus(request.appId, request.backend, InstallState.FAILED, "Refusing insecure non-HTTPS download URL.")
        }
        val safeName = request.appId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val stageDir = File(context.cacheDir, "appstore_${safeName}_${System.currentTimeMillis()}").apply { mkdirs() }
        val extractDir = File(stageDir, "extracted")
        try {
            val downloadedFiles = mutableListOf<File>()
            urls.forEachIndexed { idx, url ->
                val ext = guessExtension(url)
                val fileName = if (urls.size == 1) "base.$ext" else "split_$idx.$ext"
                val dest = File(stageDir, fileName)
                val dl = downloadFile(url, dest)
                if (dl.isFailure) {
                    return@withContext InstallStatus(
                        appId = request.appId,
                        backend = request.backend,
                        state = InstallState.FAILED,
                        message = "Download failed for split $idx: ${dl.exceptionOrNull()?.message}",
                    )
                }
                downloadedFiles.add(dest)
            }
            if (!request.expectedSha256.isNullOrBlank()) {
                val expectedList = request.expectedSha256!!.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val matches = if (downloadedFiles.size == 1) {
                    sha256Hex(downloadedFiles.first()).equals(expectedList.first(), ignoreCase = true)
                } else {
                    expectedList.size == downloadedFiles.size &&
                        downloadedFiles.zip(expectedList).all { (f, exp) -> sha256Hex(f).equals(exp, ignoreCase = true) }
                }
                if (!matches) {
                    return@withContext InstallStatus(
                        appId = request.appId,
                        backend = request.backend,
                        state = InstallState.FAILED,
                        message = "SHA-256 checksum mismatch for ${request.appId}.",
                    )
                }
            }
            val apkFiles = downloadedFiles.flatMap { file ->
                if (isSplitBundleFile(file)) {
                    safeExtractBundle(file, File(extractDir, file.nameWithoutExtension))
                } else {
                    listOf(file)
                }
            }
            installSplitFiles(apkFiles, request)
        } catch (err: SecurityException) {
            FaserfLogger.w(TAG, "Blocked unsafe APK bundle for ${request.appId}: ${err.message}", err)
            InstallStatus(request.appId, request.backend, InstallState.FAILED, err.message ?: "Unsafe APK bundle rejected.")
        } finally {
            runCatching { if (stageDir.exists()) stageDir.deleteRecursively() }
                .onFailure { err -> FaserfLogger.d(TAG, "Temp APK cleanup warning: ${err.message}") }
        }
    }

    suspend fun installLocalFile(apkFile: File, request: InstallRequest): InstallStatus {
        val workDir = File(context.cacheDir, "appstore_local_${System.nanoTime()}")
        return try {
            val apks = if (isSplitBundleFile(apkFile)) safeExtractBundle(apkFile, workDir) else listOf(apkFile)
            installSplitFiles(apks, request)
        } catch (err: SecurityException) {
            FaserfLogger.w(TAG, "Blocked unsafe local APK bundle ${apkFile.name}: ${err.message}", err)
            InstallStatus(request.appId, request.backend, InstallState.FAILED, err.message ?: "Unsafe APK bundle rejected.")
        } finally {
            runCatching { if (workDir.exists()) workDir.deleteRecursively() }
                .onFailure { err -> FaserfLogger.d(TAG, "Local extract cleanup warning: ${err.message}") }
        }
    }

    suspend fun installSplitFiles(apks: List<File>, request: InstallRequest): InstallStatus {
        if (apks.isEmpty()) {
            return InstallStatus(request.appId, request.backend, InstallState.FAILED, "No APK files to install.")
        }
        val methods = installEscalationOrder(request.preferSilent)
        for (method in methods) {
            val res = when (method) {
                "shizuku" -> installViaShizuku(apks)
                "root" -> installViaRoot(apks)
                "loopback_adb" -> {
                    if (apks.size == 1) adbClient.installApk(apks.first(), replace = true).map { }
                    else adbClient.installMultipleApks(apks, replace = true).map { }
                }
                else -> installViaPackageInstallerSession(apks, request.appId)
            }
            if (res.isSuccess) {
                return InstallStatus(
                    appId = request.appId,
                    backend = request.backend,
                    state = InstallState.COMPLETED,
                    message = "Installed ${apks.size} APK(s) via $method",
                    progressPct = 100,
                    methodUsed = method,
                )
            }
            FaserfLogger.d(TAG, "Install method '$method' failed for ${request.appId}: ${res.exceptionOrNull()?.message}")
        }
        return InstallStatus(request.appId, request.backend, InstallState.FAILED, "All install methods failed for ${request.appId}.")
    }

    private fun installViaShizuku(apks: List<File>): Result<Unit> = runCatching {
        val clazz = Class.forName("rikka.shizuku.Shizuku")
        val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        check(ping) { "Shizuku binder not running" }
        val newProc = clazz.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
            .apply { isAccessible = true }
        val total = apks.sumOf { it.length() }
        val create = newProc.invoke(null, arrayOf("pm", "install-create", "-r", "-S", total.toString()), null, null) as Process
        val errThread = Thread { create.errorStream.bufferedReader().use { it.readText() } }.apply { isDaemon = true; start() }
        val out = create.inputStream.bufferedReader().readText()
        errThread.join(2_000L)
        check(create.waitFor() == 0) { "pm install-create failed" }
        val sid = Regex("""\[(\d+)]""").find(out)?.groupValues?.get(1) ?: error("No session ID in: $out")
        apks.forEachIndexed { idx, file ->
            val w = newProc.invoke(
                null,
                arrayOf("pm", "install-write", "-S", file.length().toString(), sid, "split_$idx.apk", file.absolutePath),
                null,
                null,
            ) as Process
            check(w.waitFor() == 0) { "pm install-write failed for ${file.name}" }
        }
        val commit = newProc.invoke(null, arrayOf("pm", "install-commit", sid), null, null) as Process
        check(commit.waitFor() == 0) { "pm install-commit failed" }
    }

    private fun installViaRoot(apks: List<File>): Result<Unit> = runCatching {
        val total = apks.sumOf { it.length() }
        val writes = apks.mapIndexed { idx, file ->
            val escaped = file.absolutePath.replace("'", "'\\''")
            "cat '$escaped' | pm install-write -S ${file.length()} \$sid split_$idx.apk -"
        }.joinToString(" && ")
        val cmd = "sid=$(pm install-create -r -S $total | grep -oE '[0-9]+' | head -n1) && test -n \"\$sid\" && $writes && pm install-commit \$sid"
        val proc = ProcessBuilder("su", "-c", cmd).start()
        check(proc.waitFor() == 0) { "Root multi-APK pm install failed" }
    }

    private fun installViaPackageInstallerSession(apks: List<File>, targetPackageName: String?): Result<Unit> = runCatching {
        val totalSize = apks.sumOf { it.length() }
        val pi = context.packageManager.packageInstaller
        val token = UUID.randomUUID().toString()
        context.getSharedPreferences(SessionInstaller.PREFS, Context.MODE_PRIVATE).edit()
            .putString(SessionInstaller.KEY_TOKEN, token)
            .apply()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (!targetPackageName.isNullOrBlank()) setAppPackageName(targetPackageName)
            setSize(totalSize)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
            }
        }
        val sessionId = pi.createSession(params)
        pi.openSession(sessionId).use { session ->
            apks.forEachIndexed { idx, file ->
                val splitName = if (apks.size == 1) "base.apk" else "split_${idx}_${file.name}"
                session.openWrite(splitName, 0, file.length()).use { out ->
                    file.inputStream().use { input -> input.copyTo(out) }
                    session.fsync(out)
                }
            }
            val intent = Intent(context, UpdateResultReceiver::class.java).putExtra(SessionInstaller.EXTRA_TOKEN, token)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    private fun downloadFile(url: String, destFile: File): Result<Unit> = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP ${resp.code}" }
            val body = checkNotNull(resp.body) { "Empty response body" }
            body.byteStream().use { input -> destFile.outputStream().use { output -> input.copyTo(output) } }
        }
    }

    private fun guessExtension(url: String): String {
        val low = url.substringBefore('?').lowercase()
        return when {
            low.endsWith(".apkm") -> "apkm"
            low.endsWith(".xapk") -> "xapk"
            low.endsWith(".apks") -> "apks"
            else -> "apk"
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "StoreInstallerBridge"
        private const val USER_AGENT = "SmartHomeLauncher-AppStore/1.0"
        private const val MAX_BUNDLE_ENTRIES = 64
        private const val MAX_BUNDLE_BYTES = 512L * 1024L * 1024L
        private val BUNDLE_EXTENSIONS = setOf("apkm", "xapk", "apks", "zip")

        internal fun installEscalationOrder(preferSilent: Boolean): List<String> =
            if (preferSilent) listOf("shizuku", "root", "loopback_adb", "session_installer")
            else listOf("session_installer")

        internal fun isSplitBundleFile(file: File): Boolean = file.extension.lowercase() in BUNDLE_EXTENSIONS

        /**
         * Safely extracts `.apk` entries from `.apks`/`.xapk`/`.apkm` archives while rejecting
         * any zip-slip path traversal (`../`, leading `/`, or escaping canonical root).
         */
        internal fun safeExtractBundle(bundleFile: File, workDir: File): List<File> {
            require(bundleFile.isFile) { "Bundle file does not exist: ${bundleFile.name}" }
            if (workDir.exists()) workDir.deleteRecursively()
            if (!workDir.mkdirs()) error("Unable to create split staging dir")
            val canonicalRoot = workDir.canonicalPath + File.separator
            val extracted = mutableListOf<File>()
            var totalBytes = 0L
            var entryCount = 0
            val buf = ByteArray(8192)
            ZipFile(bundleFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val normalized = entry.name.replace('\\', '/')
                    if (normalized.startsWith("/") || normalized.split('/').any { it == ".." }) {
                        throw SecurityException("Blocked zip-slip entry: $normalized")
                    }
                    if (!normalized.lowercase().endsWith(".apk")) continue
                    entryCount++
                    if (entryCount > MAX_BUNDLE_ENTRIES) {
                        throw SecurityException("Bundle exceeds max APK entry count ($MAX_BUNDLE_ENTRIES)")
                    }
                    val outFile = File(workDir, "${entryCount - 1}_split.apk")
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Blocked path traversal: $normalized")
                    }
                    zip.getInputStream(entry).use { input ->
                        outFile.outputStream().buffered().use { output ->
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > MAX_BUNDLE_BYTES) {
                                    throw SecurityException("Bundle exceeds max extracted size")
                                }
                                output.write(buf, 0, n)
                            }
                        }
                    }
                    extracted.add(outFile)
                }
            }
            require(extracted.isNotEmpty()) { "No APK files found in bundle ${bundleFile.name}" }
            return extracted.sortedBy { it.name }
        }
    }
}
