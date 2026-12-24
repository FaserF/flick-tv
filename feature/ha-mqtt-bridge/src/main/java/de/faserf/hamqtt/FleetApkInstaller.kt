// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.SessionInstaller
import de.faserf.updater.SplitApkInstaller
import de.faserf.updater.UpdateTargetKind
import de.faserf.updater.root.RootInstaller
import de.faserf.updater.shizuku.ShizukuInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Downloads single APKs or split bundles (`.apkm`/`.xapk`/`.apks`) and installs via
 * tiered privilege escalation: Loopback ADB -> Shizuku -> Root -> SessionInstaller.
 */
internal class FleetApkInstaller(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val http: OkHttpClient,
    private val onProgress: (ManagedUpdateItem) -> Unit,
) {
    suspend fun downloadAndInstall(item: ManagedUpdateItem): Unit = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val ext = if (item.isSplitBundle) "apkm" else "apk"
        val outDir = File(context.cacheDir, "fleet_updates").apply { mkdirs() }
        val file = File(outDir, "${item.id}.$ext")
        onProgress(item.copy(phase = InstallPhase.DOWNLOADING, progressPct = 0, subtitle = "Downloading package...", error = ""))

        val ok = runCatching {
            val req = Request.Builder().url(item.downloadUrl).apply {
                if (item.kind == UpdateTargetKind.MORPHE_APP && cfg.morphePortalToken.isNotBlank()) {
                    header("X-Feed-Token", cfg.morphePortalToken)
                }
            }.build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty body")
                val total = body.contentLength()
                var readTotal = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    file.outputStream().use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readTotal += n
                            if (total > 0) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 99)
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress(item.copy(phase = InstallPhase.DOWNLOADING, progressPct = pct, subtitle = "Downloading ($pct%)..."))
                                }
                            }
                        }
                    }
                }
            }
            true
        }.getOrElse { err ->
            val errMsg = err.message.orEmpty().ifBlank { "download failed" }
            onProgress(item.copy(phase = InstallPhase.FAILED, progressPct = null, subtitle = "Download failed", error = "[download] $errMsg"))
            false
        }
        if (!ok) return@withContext

        val expectedSha = item.sha256.trim().removePrefix("sha256:").lowercase()
        if (expectedSha.length == 64) {
            val actualSha = computeSha256(file)
            if (actualSha != expectedSha) {
                file.delete()
                onProgress(
                    item.copy(
                        phase = InstallPhase.FAILED,
                        progressPct = null,
                        subtitle = "SHA-256 mismatch",
                        error = "[integrity] Expected $expectedSha, got $actualSha",
                    ),
                )
                return@withContext
            }
        }

        val method = resolveInstallMethod(cfg)
        onProgress(item.copy(phase = InstallPhase.INSTALLING, progressPct = 95, subtitle = "Installing via $method...", error = ""))
        val installRes = if (cfg.localAdbEnabled) {
            val splitDir = File(outDir, "splits_${item.id}")
            val splits = runCatching {
                SplitApkInstaller.extractSplits(file, splitDir, Build.SUPPORTED_ABIS.toList())
            }.getOrDefault(listOf(file))
            adb.installMultipleApks(splits, replace = true, cfg.localAdbHost, cfg.localAdbPort)
                .also { if (SplitApkInstaller.isSplitBundle(file)) splitDir.deleteRecursively() }
                .map { Unit }
        } else {
            val session = SessionInstaller()
            val root = RootInstaller(enabled = cfg.updateRootEnabled, fallback = session)
            val shizuku = ShizukuInstaller(enabled = cfg.updateShizukuEnabled, fallback = root)
            shizuku.install(context, file, item.packageName.ifBlank { null })
        }
        file.delete()

        if (installRes.isSuccess) {
            onProgress(
                item.copy(
                    installedVersion = item.latestVersion,
                    hasUpdate = false,
                    phase = InstallPhase.DONE,
                    progressPct = 100,
                    subtitle = "Installed via $method",
                    error = "",
                ),
            )
        } else {
            val errMsg = installRes.exceptionOrNull()?.message?.ifBlank { null } ?: "install failed"
            onProgress(
                item.copy(
                    phase = InstallPhase.FAILED,
                    progressPct = null,
                    subtitle = "Install failed via $method",
                    error = "[$method] $errMsg",
                ),
            )
        }
    }

    companion object {
        fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun resolveInstallMethod(cfg: de.faserf.common.FaserfRuntimeConfig): String = when {
            cfg.localAdbEnabled -> "adb"
            cfg.updateShizukuEnabled -> "shizuku"
            cfg.updateRootEnabled -> "root"
            else -> "session"
        }
    }
}
