// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.hermesjarvis.MediaAmbientBackdropRenderer
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.SystemWallpaperTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Zero-setup native Smartphone lockscreen controller using `WallpaperManager.FLAG_LOCK`.
 *
 * - Automatically skips `FLAG_LOCK` writes when [MediaAdaptiveLiveWallpaperService] is active.
 * - Respects opt-out flags, Android battery saver mode, app exclusions, and 3s skip debounce.
 * - Syncs Material You Monet accent seed when enabled and restores original seed/wallpaper
 *   after STOP (15s) or PAUSED (5m) grace periods expire.
 */
object DynamicLockscreenWallpaperController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var collectorJob: Job? = null
    private var graceJob: Job? = null
    private var lastAppliedKey: String? = null
    private var lastWriteMs: Long = 0L
    private var savedMonetSeedArgb: Int? = null
    private var isLockscreenOverridden: Boolean = false

    fun start(context: Context) {
        if (collectorJob?.isActive == true) return
        val appCtx = context.applicationContext
        collectorJob = scope.launch {
            val ecoStore = EcosystemConfigStore.get(appCtx)
            combine(NowPlayingDreamBus.allSources, ecoStore.state) { _, cfg -> cfg }
                .collect { cfg ->
                    val dw = cfg.dynamicWallpaper
                    if (!dw.dynamicMediaWallpaperEnabled || !dw.dynamicMediaLockscreenEnabled) {
                        graceJob?.cancel()
                        if (isLockscreenOverridden) restoreDefaultLockscreen(appCtx)
                        return@collect
                    }
                    if (isLiveWallpaperActive(appCtx)) {
                        graceJob?.cancel()
                        return@collect
                    }
                    val policy = dw.toPolicyConfig()
                    val nowMs = System.currentTimeMillis()
                    val active = NowPlayingDreamBus.resolveActive(policy, nowMs)
                    if (active == null) {
                        graceJob?.cancel()
                        if (isLockscreenOverridden) restoreDefaultLockscreen(appCtx)
                        return@collect
                    }

                    graceJob?.cancel()
                    val remaining = MediaWallpaperPolicy.remainingGraceMs(active.toCandidate(), policy, nowMs)
                    if (remaining in 1 until Long.MAX_VALUE) {
                        graceJob = scope.launch {
                            delay(remaining + 250L)
                            restoreDefaultLockscreen(appCtx)
                        }
                    }

                    val identity = active.toCandidate().identityKey
                    if (identity == lastAppliedKey && isLockscreenOverridden) return@collect
                    if (isBatterySaverActive(appCtx)) return@collect
                    if (MediaWallpaperPolicy.shouldThrottleWrite(lastWriteMs, nowMs, policy.skipDebounceMs)) {
                        delay(policy.skipDebounceMs)
                    }

                    applyForMedia(appCtx, active, cfg.hermesUrl, cfg.hermesToken, dw.dynamicMediaMonetSyncEnabled)
                }
        }
    }

    fun stop() {
        collectorJob?.cancel()
        collectorJob = null
        graceJob?.cancel()
        graceJob = null
    }

    fun isLiveWallpaperActive(context: Context): Boolean = runCatching {
        val info = WallpaperManager.getInstance(context.applicationContext).wallpaperInfo ?: return@runCatching false
        info.packageName == context.packageName &&
            info.serviceName == MediaAdaptiveLiveWallpaperService::class.java.name
    }.getOrDefault(false)

    private fun isBatterySaverActive(context: Context): Boolean = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }.getOrDefault(false)

    private suspend fun applyForMedia(
        context: Context,
        snapshot: DreamNowPlayingSnapshot,
        hermesUrl: String,
        hermesToken: String,
        syncMonet: Boolean,
    ) = withContext(Dispatchers.IO) {
        val dm = context.resources.displayMetrics
        val targetW = dm.widthPixels.coerceIn(540, 1440)
        val targetH = dm.heightPixels.coerceIn(960, 2560)
        val rendered = MediaAmbientBackdropRenderer.resolveAndRender(
            context = context,
            snapshot = snapshot,
            targetWidth = targetW,
            targetHeight = targetH,
            isPortrait = true,
            hermesUrl = hermesUrl,
            hermesToken = hermesToken,
        ) ?: return@withContext

        runCatching {
            val wm = WallpaperManager.getInstance(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                wm.setBitmap(rendered.bitmap, null, true, WallpaperManager.FLAG_LOCK)
            }
            lastWriteMs = System.currentTimeMillis()
            lastAppliedKey = snapshot.toCandidate().identityKey
            isLockscreenOverridden = true
        }.onFailure { err ->
            FaserfLogger.w("DynamicLockscreen", "Failed setting FLAG_LOCK wallpaper", err)
        }

        if (syncMonet) {
            runCatching {
                val monetStore = MaterialYouPrefsStore.get(context)
                if (savedMonetSeedArgb == null) savedMonetSeedArgb = monetStore.current.selectedSeedArgb
                monetStore.setExtractedSeeds(listOf(rendered.accentArgb))
            }.onFailure { err ->
                FaserfLogger.d("DynamicLockscreen", "Monet seed sync skipped: ${err.message}")
            }
        }
    }

    private suspend fun restoreDefaultLockscreen(context: Context) {
        isLockscreenOverridden = false
        lastAppliedKey = null
        savedMonetSeedArgb?.let { original ->
            runCatching { MaterialYouPrefsStore.get(context).setExtractedSeeds(listOf(original)) }
            savedMonetSeedArgb = null
        }
        val restoreUrl = UnifiedWallpaperStore.get(context).currentUrl
        if (restoreUrl.startsWith("http") || restoreUrl.startsWith("content://") || restoreUrl.startsWith("android.resource://")) {
            WallpaperSystemApplier.applySystemWallpaper(context, restoreUrl, SystemWallpaperTarget.LOCK_SCREEN)
        }
    }
}
