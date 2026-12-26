// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.flick.tv.style.WallpaperSystemApplier
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * In-memory LRU tracker of recently launched apps enabling instant
 * horizontal quick-switch gestures along the bottom dock/QSB pill.
 */
object PhoneRecentAppsTracker {
    private const val MAX_HISTORY = 12
    private val lock = Any()
    private val history = ArrayDeque<String>()

    fun recordLaunch(packageName: String) {
        if (packageName.isBlank() || packageName.startsWith("virtual.")) return
        synchronized(lock) {
            history.remove(packageName)
            history.addFirst(packageName)
            while (history.size > MAX_HISTORY) history.removeLast()
        }
    }

    fun recentList(): List<String> = synchronized(lock) { history.toList() }

    fun remove(packageName: String) {
        synchronized(lock) { history.remove(packageName) }
    }

    /** Returns the previous app to switch back to (or most recent if only one recorded). */
    fun previousApp(currentPackage: String? = null): String? = synchronized(lock) {
        if (history.isEmpty()) return null
        if (currentPackage == null) return history.firstOrNull()
        return history.firstOrNull { it != currentPackage } ?: history.firstOrNull()
    }

    /** Returns the next older app for right-swipe cycling. */
    fun nextApp(): String? = synchronized(lock) {
        when {
            history.size >= 2 -> history.elementAt(1)
            else -> history.firstOrNull()
        }
    }
}

/** Respects Android's global animator duration scale / reduced-motion accessibility setting. */
fun isReducedMotionEnabled(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    scale <= 0.01f
}.getOrDefault(false)

@Stable
class HomeReturnSpringState(
    val scale: Animatable<Float, *>,
    val alpha: Animatable<Float, *>,
)

/**
 * Pixel-style return-to-home spring settle triggered on `ON_RESUME` when returning
 * from another app back to the launcher.
 */
@Composable
fun rememberHomeReturnSpring(
    reducedMotion: Boolean,
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
): HomeReturnSpringState {
    val scope = rememberCoroutineScope()
    val scale = remember { Animatable(1f) }
    val alpha = remember { Animatable(1f) }
    val state = remember { HomeReturnSpringState(scale, alpha) }

    DisposableEffect(lifecycleOwner, reducedMotion) {
        var sawStop = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    sawStop = true
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (sawStop) {
                        sawStop = false
                        // On API 34+ (Android 14–17), let SystemUI own the native predictive-home/Recents settle.
                        if (reducedMotion || android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            return@LifecycleEventObserver
                        }
                        scope.launch {
                            scale.snapTo(0.965f)
                            alpha.snapTo(0.94f)
                            launch { scale.animateTo(1f, FaserfMotion.spatialSnappy()) }
                            launch { alpha.animateTo(1f, FaserfMotion.spatialSnappy()) }
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

/**
 * Bottom pill horizontal quick-switch gesture: dragging left/right along the dock/QSB
 * translates smoothly with live API 34+ `SEGMENT_TICK` haptics and switches directly
 * to the previous/next recent app when released past threshold.
 */
@Composable
fun Modifier.bottomPillQuickSwitch(
    enabled: Boolean,
    sensitivity: PhoneGestureSensitivity = PhoneGestureSensitivity.BALANCED,
    onQuickSwitch: (forward: Boolean) -> Unit,
): Modifier {
    if (!enabled) return this
    val view: View = LocalView.current
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    var thresholdCrossed by remember { mutableFloatStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val spec = PhoneGestureArbitrator.specFor(sensitivity)
    val thresholdPx = spec.dockQuickSwitchDp * density
    val maxClampPx = thresholdPx * 1.9f
    val consumePx = 10f * density

    return this
        .graphicsLayer {
            translationX = dragX.value * 0.22f
        }
        .pointerInput(enabled, sensitivity) {
            var totalDx = 0f
            var totalDy = 0f
            var axisRejected = false
            detectHorizontalDragGestures(
                onDragStart = {
                    totalDx = 0f
                    totalDy = 0f
                    axisRejected = false
                    thresholdCrossed = 0f
                    PhoneHaptics.gestureSnap(view)
                },
                onDragCancel = {
                    thresholdCrossed = 0f
                    scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 560f)) }
                },
                onDragEnd = {
                    val delta = dragX.value
                    scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 560f)) }
                    if (!axisRejected && abs(delta) >= thresholdPx) {
                        PhoneHaptics.confirm(view)
                        onQuickSwitch(delta > 0f)
                    } else {
                        PhoneHaptics.gestureEnd(view)
                    }
                    thresholdCrossed = 0f
                },
                onHorizontalDrag = { change, dragAmount ->
                    if (axisRejected) return@detectHorizontalDragGestures
                    totalDx += dragAmount
                    totalDy += change.position.y - change.previousPosition.y
                    if (abs(dragX.value) < consumePx && !PhoneGestureArbitrator.shouldLockDockHorizontal(totalDx, totalDy, spec)) {
                        axisRejected = true
                        return@detectHorizontalDragGestures
                    }
                    val next = (dragX.value + dragAmount).coerceIn(-maxClampPx, maxClampPx)
                    if (abs(next) >= thresholdPx && thresholdCrossed == 0f) {
                        thresholdCrossed = if (next > 0f) 1f else -1f
                        PhoneHaptics.segmentTick(view)
                    } else if (abs(next) < thresholdPx * 0.75f && thresholdCrossed != 0f) {
                        thresholdCrossed = 0f
                    }
                    scope.launch { dragX.snapTo(next) }
                    if (abs(next) > consumePx) change.consume()
                },
            )
        }
}

/** Smoothly relays pager offset changes to Android's system wallpaper engine. */
fun notifySystemWallpaperParallax(context: Context, view: View, pageOffsetNormalized: Float) {
    WallpaperSystemApplier.updateSystemWallpaperOffset(context, view.windowToken, pageOffsetNormalized)
}

/** Binds normalized HorizontalPager scroll fraction to both backdrop parallax and system wallpaper offsets. */
@Composable
fun BindPhonePagerParallax(
    pagerState: androidx.compose.foundation.pager.PagerState,
    totalPages: Int,
    onBindParallaxProvider: (() -> Float) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = LocalView.current
    val parallaxLambda = remember(pagerState, totalPages) {
        {
            val maxIdx = (totalPages - 1).coerceAtLeast(1)
            val raw = (pagerState.currentPage + pagerState.currentPageOffsetFraction) / maxIdx.toFloat()
            (raw * 2f - 1f).coerceIn(-1f, 1f)
        }
    }
    androidx.compose.runtime.LaunchedEffect(parallaxLambda) { onBindParallaxProvider(parallaxLambda) }
    androidx.compose.runtime.LaunchedEffect(pagerState, totalPages, view) {
        val maxIdx = (totalPages - 1).coerceAtLeast(1)
        androidx.compose.runtime.snapshotFlow {
            (pagerState.currentPage + pagerState.currentPageOffsetFraction) / maxIdx.toFloat()
        }.collect { normalized -> notifySystemWallpaperParallax(context, view, normalized) }
    }
}

/** Handles quick-switch gestures on the bottom dock pill using [PhoneRecentAppsTracker]. */
fun triggerDockQuickSwitch(
    context: Context,
    view: View,
    dockRect: androidx.compose.ui.geometry.Rect?,
    forward: Boolean,
) {
    val targetPkg = if (forward) PhoneRecentAppsTracker.previousApp() else PhoneRecentAppsTracker.nextApp()
    if (targetPkg != null) PhoneSystemActions.launchPackageWithReveal(context, view, dockRect, targetPkg)
    else PhoneSystemActions.openRecents()
}
