// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import de.faserf.agy.android.AgyAndroidBootstrapPlanner
import de.faserf.agy.android.AgyAndroidLocalClient
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class AvfOnboardingOutcome(
    val ok: Boolean,
    val usedShizuku: Boolean,
    val message: String,
    val guestCommand: String = AgyAndroidLocalClient.GUEST_RUN_COMMAND,
)

/**
 * Native controller for Android 17+ AVF Debian nodes (`com.android.virtualization.terminal`),
 * local `:7681` control API, `com.google.android.apps.antigravity` quick-launch, and
 * 1-click onboarding (Shizuku zero-tap fastpath + SHA-256 verified on-device fallback).
 */
class AvfNodeController(
    private val context: Context,
    private val localClient: AgyAndroidLocalClient = AgyAndroidLocalClient(),
) {
    private val dlClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun isAndroid17OrAvfCapable(): Boolean {
        val sdkInt = Build.VERSION.SDK_INT
        val releaseNum = Build.VERSION.RELEASE.substringBefore('.').toIntOrNull() ?: 0
        return sdkInt >= 36 || releaseNum >= 17 || isPackageInstalled(AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE)
    }

    fun isAntigravityAppInstalled(): Boolean =
        isPackageInstalled(AgyAndroidLocalClient.ANTIGRAVITY_APP_PACKAGE)

    fun isTerminalInstalled(): Boolean =
        isPackageInstalled(AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE)

    fun bootstrapDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, ".agy-bootstrap")

    fun sharedDownloadBootstrapDir(): File = File("/sdcard/Download/.agy-bootstrap")

    fun isBootstrapStaged(): Boolean =
        File(sharedDownloadBootstrapDir(), "run-guest.sh").isFile || File(bootstrapDir(), "run-guest.sh").isFile

    suspend fun queryLocalStatus(): AgyLocalAndroidStatus =
        localClient.fetchStatus(bootstrapStaged = isBootstrapStaged())

    suspend fun triggerCliUpdate(): Result<Boolean> = localClient.triggerCliUpdate()
    suspend fun triggerHeadlessUpdate(): Result<Boolean> = localClient.triggerHeadlessUpdate()

    suspend fun setClusterEnabled(enabled: Boolean): Result<Boolean> =
        localClient.updateSettings(clusterEnabled = enabled)

    fun launchAvfTerminal(): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                component = ComponentName(
                    AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE,
                    AgyAndroidLocalClient.AVF_TERMINAL_ACTIVITY,
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            val fallback = context.packageManager.getLaunchIntentForPackage(AgyAndroidLocalClient.AVF_TERMINAL_PACKAGE)
            if (fallback != null) {
                runCatching {
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallback)
                    true
                }.getOrDefault(false)
            } else {
                FaserfLogger.w(TAG, "Unable to launch AVF Terminal", it)
                false
            }
        }
    }

    fun launchAntigravityApp(): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(AgyAndroidLocalClient.ANTIGRAVITY_APP_PACKAGE)
            ?: return false
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrElse {
            FaserfLogger.w(TAG, "Failed launching Antigravity app", it)
            false
        }
    }

    fun openExternalUrl(url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrElse {
        FaserfLogger.w(TAG, "Failed opening URL $url", it)
        false
    }

    fun copyGuestCommand(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("agy-bootstrap", AgyAndroidLocalClient.GUEST_RUN_COMMAND))
        true
    }.getOrDefault(false)

    /**
     * Stages SHA-256 verified `agy-headless-android.sh`, `bootstrap.env`, and `run-guest.sh`.
     * Uses Shizuku zero-tap host execution if available; otherwise copies the guest command and
     * opens the AVF Debian terminal.
     */
    suspend fun runOneClickOnboarding(
        haUrl: String,
        clusterToken: String,
        nodeId: String = "pixel-node",
        shizukuRunner: (suspend (List<String>) -> Boolean)? = null,
    ): AvfOnboardingOutcome = withContext(Dispatchers.IO) {
        if (haUrl.isBlank() || clusterToken.isBlank()) {
            return@withContext AvfOnboardingOutcome(false, false, "Configure Home Assistant URL and token first.")
        }
        val scriptBytes = runCatching { downloadBytes(AgyAndroidLocalClient.RELEASE_INSTALLER_URL) }
            .getOrElse { err ->
                FaserfLogger.w(TAG, "Failed downloading Android installer", err)
                return@withContext AvfOnboardingOutcome(false, false, "Download failed: ${err.message}")
            }
        val shaText = runCatching { downloadBytes(AgyAndroidLocalClient.RELEASE_SHA256_URL).decodeToString() }
            .getOrElse { err ->
                FaserfLogger.w(TAG, "Failed downloading Android installer SHA-256", err)
                return@withContext AvfOnboardingOutcome(false, false, "Checksum download failed: ${err.message}")
            }
        if (!AgyAndroidBootstrapPlanner.verifySha256(scriptBytes, shaText)) {
            return@withContext AvfOnboardingOutcome(false, false, "SHA-256 verification failed. Aborted safely.")
        }

        val targetDir = sharedDownloadBootstrapDir().takeIf { runCatching { it.mkdirs() || it.isDirectory }.getOrDefault(false) }
            ?: bootstrapDir().apply { mkdirs() }
        File(targetDir, "agy-headless-android.sh").writeBytes(scriptBytes)
        File(targetDir, "agy-headless-android.sh.sha256").writeText(shaText, Charsets.UTF_8)
        File(targetDir, "bootstrap.env").writeText(
            AgyAndroidBootstrapPlanner.buildBootstrapEnv(haUrl, clusterToken, nodeId),
            Charsets.UTF_8,
        )
        File(targetDir, "run-guest.sh").writeText(AgyAndroidBootstrapPlanner.buildRunGuestScript(), Charsets.UTF_8)

        if (shizukuRunner != null) {
            val cmds = AgyAndroidBootstrapPlanner.buildShizukuHostCommands(
                stageDir = targetDir.absolutePath,
                haUrl = haUrl,
                clusterToken = clusterToken,
                nodeId = nodeId,
            )
            val ok = runCatching { shizukuRunner(cmds) }.getOrDefault(false)
            if (ok) {
                return@withContext AvfOnboardingOutcome(
                    ok = true,
                    usedShizuku = true,
                    message = "Zero-tap Shizuku staging complete. Launching AVF Terminal.",
                )
            }
        }

        copyGuestCommand()
        val launched = launchAvfTerminal()
        AvfOnboardingOutcome(
            ok = true,
            usedShizuku = false,
            message = if (launched) {
                "Verified & staged. Command copied — paste in Terminal."
            } else {
                "Verified & staged. Command copied — open Linux Terminal and paste."
            },
        )
    }

    private fun downloadBytes(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        dlClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.bytes() ?: error("Empty response")
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        true
    }.recoverCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(packageName, 0)
        true
    }.getOrDefault(false)

    private companion object {
        const val TAG = "AvfNodeController"
    }
}
