// SPDX-License-Identifier: MIT
package app.flick.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Choreographer
import de.faserf.common.FaserfLogger
import de.faserf.common.SmartMusicRecommendationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Staggered post-first-frame warm-up orchestrator:
 * - Waits until after Frame 1 (`Choreographer` frame callback + `delay(350)`) before opening HA WS
 * - Gates proactive network prefetch (Media/Music/Hermes) on unmetered Wi-Fi/Ethernet
 */
class LauncherPrewarmer(
    private val ecosystem: FaserfEcosystemHost,
    private val context: Context? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + app.flick.tv.platform.TvBackgroundDispatcher.dispatcher)
    @Volatile private var warmupJob: Job? = null

    fun scheduleWarmup(delayMs: Long = POST_FRAME_DELAY_MS) {
        if (warmupJob?.isActive == true) return
        val isTv = BuildConfig.TV_ONLY || (context != null && de.faserf.common.DeviceModeHelper.isTvHardware(context))
        warmupJob = scope.launch {
            runCatching { awaitNextFrame() }
            delay(delayMs.coerceAtLeast(0L))
            app.flick.tv.platform.TvIdlePowerController.awaitActive()
            app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
            val cfg = ecosystem.configStore.current
            launch {
                delay(if (isTv) 1_600L else 0L)
                app.flick.tv.platform.TvIdlePowerController.awaitActive()
                runCatching {
                    ecosystem.haLiveRepo.configure(cfg.haUrl, cfg.haToken)
                    ecosystem.haLiveRepo.setForeground(true)
                }.onFailure { FaserfLogger.w("Prewarmer", "HA warm-up skipped: ${it.message}", it) }
            }
            if (!isUnmeteredNetwork(context)) {
                FaserfLogger.d("Prewarmer", "Metered network detected; skipping proactive media/music prefetch")
                return@launch
            }
            launch {
                delay(if (isTv) 3_600L else 150L)
                app.flick.tv.platform.TvIdlePowerController.awaitActive()
                app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
                runCatching { ecosystem.mediaTabRepo.warmAndRefresh() }
                    .onFailure { FaserfLogger.w("Prewarmer", "Media warm-up skipped: ${it.message}", it) }
            }
            if (isTv) {
                // Keep plugins, automation, music recs, and Hermes strictly on-demand on TV Home.
                return@launch
            }
            launch {
                runCatching { ecosystem.bootstrapBundledPlugins() }
                    .onFailure { FaserfLogger.w("Prewarmer", "Bundled plugin bootstrap skipped: ${it.message}", it) }
            }
            if (context != null) {
                launch {
                    runCatching { de.faserf.hamqtt.AutomationRuntimeBridge.ensureInitialized(context) }
                        .onFailure { FaserfLogger.w("Prewarmer", "Automation bridge lazy init skipped: ${it.message}", it) }
                }
            }
            launch {
                delay(300L)
                if (cfg.mediaHubNativeEnabled && cfg.mediaHubTabEnabled) {
                    runCatching { SmartMusicRecommendationEngine.fetchRecommendations(cfg) }
                        .onFailure { FaserfLogger.w("Prewarmer", "Music warm-up skipped: ${it.message}", it) }
                }
            }
            launch {
                delay(450L)
                if (cfg.hermesConfigured || cfg.hermesHubUrl.isNotBlank()) {
                    runCatching { ecosystem.hermesDomainClient.getCapabilities() }
                        .onFailure { FaserfLogger.w("Prewarmer", "Hermes warm-up skipped: ${it.message}", it) }
                }
            }
        }
    }

    fun onForegroundChanged(isForeground: Boolean) {
        val cfg = ecosystem.configStore.current
        ecosystem.haLiveRepo.configure(cfg.haUrl, cfg.haToken)
        ecosystem.haLiveRepo.setForeground(isForeground)
        if (isForeground) {
            scheduleWarmup(delayMs = POST_FRAME_DELAY_MS)
        }
    }

    companion object {
        internal const val POST_FRAME_DELAY_MS = 350L

        internal suspend fun awaitNextFrame() = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val callback = Choreographer.FrameCallback {
                    if (cont.isActive) cont.resume(Unit)
                }
                Choreographer.getInstance().postFrameCallback(callback)
                cont.invokeOnCancellation { Choreographer.getInstance().removeFrameCallback(callback) }
            }
        }

        internal fun isUnmeteredNetwork(context: Context?): Boolean {
            if (context == null) return true
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }
}
