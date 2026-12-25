// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lightweight Android 17 QPR3 / 18 `AppFunctionService` host backed by [FaserfAppFunctionsRegistry].
 * Avoids linking against unverified alpha `androidx.appfunctions` Maven coordinates while remaining
 * manifest-compatible with `android.permission.BIND_APP_FUNCTION_SERVICE` and system discovery.
 */
class FaserfLauncherAppFunctionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun service(): FaserfLauncherAppFunctionService = this@FaserfLauncherAppFunctionService
        fun manifestJson(): String = LauncherAppFunctionsBridge.capabilityManifestJson()
        suspend fun execute(
            functionId: String,
            argsJson: String = "{}",
            confirmed: Boolean = false,
        ): Result<String> = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXECUTE_FUNCTION) {
            val functionId = intent.getStringExtra(EXTRA_FUNCTION_ID).orEmpty()
            val argsJson = intent.getStringExtra(EXTRA_ARGS_JSON).orEmpty().ifBlank { "{}" }
            val confirmed = intent.getBooleanExtra(EXTRA_CONFIRMED, false)
            if (functionId.isNotBlank()) {
                serviceScope.launch {
                    val result = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
                    sendBroadcast(
                        Intent(ACTION_FUNCTION_RESULT).apply {
                            setPackage(packageName)
                            putExtra(EXTRA_FUNCTION_ID, functionId)
                            putExtra(EXTRA_OK, result.isSuccess)
                            putExtra(
                                EXTRA_PAYLOAD,
                                result.getOrElse { it.message ?: "AppFunction failed" },
                            )
                        },
                    )
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SERVICE = "android.app.appfunctions.AppFunctionService"
        const val ACTION_EXECUTE_FUNCTION = "de.faserf.pixelai.ACTION_EXECUTE_APP_FUNCTION"
        const val ACTION_FUNCTION_RESULT = "de.faserf.pixelai.ACTION_APP_FUNCTION_RESULT"
        const val EXTRA_FUNCTION_ID = "function_id"
        const val EXTRA_ARGS_JSON = "args_json"
        const val EXTRA_CONFIRMED = "confirmed"
        const val EXTRA_OK = "ok"
        const val EXTRA_PAYLOAD = "payload"

        fun manifestJson(): String = LauncherAppFunctionsBridge.capabilityManifestJson()

        suspend fun executeFromSystem(
            functionId: String,
            argsJson: String = "{}",
            confirmed: Boolean = false,
        ): Result<String> = LauncherAppFunctionsBridge.executeFunction(functionId, argsJson, confirmed)
    }
}
