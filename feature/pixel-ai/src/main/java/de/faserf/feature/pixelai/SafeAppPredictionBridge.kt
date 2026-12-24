// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.content.Context
import android.os.Build
import android.os.Bundle
import de.faserf.common.FaserfLogger
import de.faserf.pixelai.AppPredictionBridge
import de.faserf.pixelai.AppPredictionSource
import de.faserf.pixelai.PredictedApp
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.Consumer

/**
 * Leak-safe AppPredictionManager bridge matching `de.faserf.pixelai.AppPredictionBridge`:
 * reuses a single lazy [ExecutorService] across calls and shuts it down cleanly in [release].
 * (Upstream fix should also be synced to `repo-template`'s `pixel-ai-core` AAR.)
 */
internal class SafeAppPredictionBridge(context: Context) {
    private val app = context.applicationContext
    private val fallbackDelegate = AppPredictionBridge(app)
    private var predictor: Any? = null
    private var callbackProxy: Any? = null

    @Volatile
    private var released = false

    private val executor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PixelAppPrediction").apply { isDaemon = true }
        }
    }

    @Volatile
    private var pendingHandler: ((List<Any>) -> Unit)? = null

    fun fetchSuggestions(
        uiSurface: String = "home",
        maxCount: Int = 6,
        excludedPackages: Set<String> = emptySet(),
        onResult: (List<PredictedApp>) -> Unit,
    ) {
        if (released) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPixelPredictor(uiSurface, maxCount, excludedPackages, onResult)
        ) {
            return
        }
        onResult(fallbackDelegate.fallbackUsageSuggestions(maxCount, excludedPackages))
    }

    private fun tryPixelPredictor(
        uiSurface: String,
        maxCount: Int,
        excludedPackages: Set<String>,
        onResult: (List<PredictedApp>) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val mgrClass = Class.forName("android.app.prediction.AppPredictionManager")
            val mgr = app.getSystemService(mgrClass) ?: return@runCatching false
            val predClass = Class.forName("android.app.prediction.AppPredictor")

            val pred = predictor ?: run {
                val builderClass = Class.forName("android.app.prediction.AppPredictionContext\$Builder")
                val builder = builderClass
                    .getConstructor(Context::class.java, String::class.java)
                    .newInstance(app, uiSurface)
                builderClass.getMethod("setPredictedTargetCount", Int::class.javaPrimitiveType)
                    .invoke(builder, maxCount + excludedPackages.size)
                builderClass.getMethod("setExtras", Bundle::class.java)
                    .invoke(builder, Bundle())
                val ctx = builderClass.getMethod("build").invoke(builder)
                val ctxClass = Class.forName("android.app.prediction.AppPredictionContext")
                mgrClass.getMethod("createAppPredictionSession", ctxClass)
                    .invoke(mgr, ctx)
                    ?.also { predictor = it }
                    ?: return@runCatching false
            }

            pendingHandler = { targets ->
                val mapped = targets.mapNotNull { target ->
                    runCatching {
                        target.javaClass.getMethod("getPackageName").invoke(target) as? String
                    }.getOrNull()
                }
                    .distinct()
                    .filter { it.isNotBlank() && it !in excludedPackages && it != app.packageName }
                    .take(maxCount)
                    .mapIndexed { idx, pkg ->
                        PredictedApp(
                            packageName = pkg,
                            score = 1f - (idx * 0.08f).coerceAtMost(0.8f),
                            source = AppPredictionSource.PIXEL_APP_PREDICTION_MANAGER,
                        )
                    }
                if (mapped.isNotEmpty()) {
                    onResult(mapped)
                } else {
                    onResult(fallbackDelegate.fallbackUsageSuggestions(maxCount, excludedPackages))
                }
            }

            if (callbackProxy == null) {
                val callbackClass = Class.forName("android.app.prediction.AppPredictor\$Callback")
                val consumer = Consumer<List<Any>> { targets ->
                    if (!released) pendingHandler?.invoke(targets)
                }
                val proxy = java.lang.reflect.Proxy.newProxyInstance(
                    callbackClass.classLoader,
                    arrayOf(callbackClass),
                ) { _, method, args ->
                    if (method.name == "onTargetsAvailable" && args != null && args.isNotEmpty()) {
                        @Suppress("UNCHECKED_CAST")
                        consumer.accept(args[0] as? List<Any> ?: emptyList())
                    }
                    null
                }
                predClass.getMethod("registerPredictionUpdates", Executor::class.java, callbackClass)
                    .invoke(pred, executor, proxy)
                callbackProxy = proxy
            }

            predClass.getMethod("requestPredictionUpdate").invoke(pred)
            true
        }.onFailure { err ->
            FaserfLogger.d(TAG, "AppPredictionManager unavailable, using fallback: ${err.message}")
        }.getOrDefault(false)
    }

    fun release() {
        released = true
        pendingHandler = null
        runCatching {
            val pred = predictor
            val proxy = callbackProxy
            if (pred != null) {
                if (proxy != null) {
                    val callbackClass = Class.forName("android.app.prediction.AppPredictor\$Callback")
                    runCatching {
                        pred.javaClass.getMethod("unregisterPredictionUpdates", callbackClass).invoke(pred, proxy)
                    }
                }
                pred.javaClass.getMethod("destroy").invoke(pred)
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Error releasing AppPredictor: ${err.message}", err)
        }
        predictor = null
        callbackProxy = null
        fallbackDelegate.release()
        runCatching { executor.shutdownNow() }
    }

    companion object {
        private const val TAG = "SafeAppPredictionBridge"
    }
}
