// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.android

import android.content.pm.PackageManager
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reflective Shizuku shell runner (`rikka.shizuku.Shizuku.newProcess`).
 * Returns `false` cleanly when Shizuku is unavailable, not running, or lacks permission.
 */
object ShizukuShellRunner {
    private const val TAG = "ShizukuShellRunner"
    private const val SHIZUKU_CLASS = "rikka.shizuku.Shizuku"

    fun isReady(): Boolean = runCatching {
        val clazz = Class.forName(SHIZUKU_CLASS)
        val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        if (!ping) return@runCatching false
        val perm = clazz.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
        perm == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    suspend fun runCommands(commands: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (commands.isEmpty() || !isReady()) return@withContext false
        runCatching {
            val clazz = Class.forName(SHIZUKU_CLASS)
            val newProc = clazz.getMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            for (cmd in commands) {
                val proc = newProc.invoke(null, arrayOf("sh", "-c", cmd), null, null) as? Process
                    ?: return@withContext false
                val exit = proc.waitFor()
                if (exit != 0) {
                    FaserfLogger.w(TAG, "Shizuku command exited with $exit")
                    return@withContext false
                }
            }
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Shizuku execution failed, falling back", err)
        }.getOrDefault(false)
    }
}
