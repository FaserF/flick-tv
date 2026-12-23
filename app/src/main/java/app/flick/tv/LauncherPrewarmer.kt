// SPDX-License-Identifier: MIT
package app.flick.tv

import de.faserf.common.FaserfLogger
import de.faserf.common.SmartMusicRecommendationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Staggered post-first-frame warm-up orchestrator:
 * - Hydrates Home Assistant live WebSocket + disk snapshot
 * - Hydrates Media tab SWR snapshot (Jellyfin, Seerr, IPTV)
 * - Hydrates Music AI discovery cache
 * - Hydrates Hermes Virtual Apps capabilities
 *
 * Ensures switching to Home, Media, Music, or Hermes renders instantaneously with zero cold wait.
 */
class LauncherPrewarmer(private val ecosystem: FaserfEcosystemHost) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var warmupJob: Job? = null

    fun scheduleWarmup(delayMs: Long = 300L) {
        if (warmupJob?.isActive == true) return
        warmupJob = scope.launch {
            delay(delayMs)
            val cfg = ecosystem.configStore.current
            launch {
                runCatching {
                    ecosystem.haLiveRepo.configure(cfg.haUrl, cfg.haToken)
                    ecosystem.haLiveRepo.setForeground(true)
                }.onFailure { FaserfLogger.w("Prewarmer", "HA warm-up skipped: ${it.message}", it) }
            }
            launch {
                delay(150L)
                runCatching { ecosystem.mediaTabRepo.warmAndRefresh() }
                    .onFailure { FaserfLogger.w("Prewarmer", "Media warm-up skipped: ${it.message}", it) }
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
            scheduleWarmup(delayMs = 200L)
        }
    }
}
