// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageManager
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class PrivilegeMode {
    AUTO,
    SHIZUKU,
    ADB,
    ROOT,
}

data class PrivilegeResult(
    val succeeded: Boolean,
    val output: String,
    val usedMode: PrivilegeMode,
)

/**
 * Unified elevated shell command executor with automatic fallback cascade:
 * **Shizuku -> Loopback ADB -> Root (`su -c`)**.
 */
object PrivilegeCommandExecutor {
    private const val TAG = "PrivilegeExec"

    fun isShizukuAvailable(context: Context): Boolean = runCatching {
        val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
        val pingOk = shizukuCls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        if (!pingOk) return false
        val checkPerm = shizukuCls.getMethod("checkSelfPermission").invoke(null) as? Int
        checkPerm == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun isRootAvailable(): Boolean = runCatching {
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su").any { File(it).exists() }
    }.getOrDefault(false)

    suspend fun execute(
        context: Context,
        command: String,
        preferredMode: PrivilegeMode = PrivilegeMode.AUTO,
        adbClient: LoopbackAdbClient? = null,
        adbHost: String = "127.0.0.1",
        adbPort: Int = 5555,
    ): PrivilegeResult = withContext(Dispatchers.IO) {
        val order = when (preferredMode) {
            PrivilegeMode.AUTO -> listOf(PrivilegeMode.SHIZUKU, PrivilegeMode.ADB, PrivilegeMode.ROOT)
            else -> listOf(preferredMode)
        }
        var lastError = "No privileged backend available"
        for (mode in order) {
            val res = when (mode) {
                PrivilegeMode.SHIZUKU -> runShizuku(context, command)
                PrivilegeMode.ADB -> runAdb(adbClient, command, adbHost, adbPort)
                PrivilegeMode.ROOT -> runRoot(command)
                PrivilegeMode.AUTO -> Result.failure(IllegalStateException("Unexpected AUTO"))
            }
            if (res.isSuccess) {
                FaserfLogger.i(TAG, "Executed via $mode: ${command.take(80)}")
                return@withContext PrivilegeResult(true, res.getOrDefault(""), mode)
            }
            lastError = res.exceptionOrNull()?.message ?: lastError
        }
        FaserfLogger.w(TAG, "Command failed across $order: $lastError")
        PrivilegeResult(false, lastError, preferredMode)
    }

    private fun runShizuku(context: Context, command: String): Result<String> = runCatching {
        if (!isShizukuAvailable(context)) error("Shizuku unavailable or permission denied")
        val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
        val method = shizukuCls.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val err = proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) error(err.ifBlank { "Shizuku exit $exit" })
        out.trim()
    }

    private suspend fun runAdb(adb: LoopbackAdbClient?, command: String, host: String, port: Int): Result<String> {
        if (adb == null) return Result.failure(IllegalStateException("Loopback ADB client unavailable"))
        return adb.shell(command, host, port)
    }

    private fun runRoot(command: String): Result<String> = runCatching {
        if (!isRootAvailable()) error("su binary not found")
        val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) error(out.ifBlank { "su exit $exit" })
        out.trim()
    }
}
