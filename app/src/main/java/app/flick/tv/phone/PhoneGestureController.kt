// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.IBinder
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Pure priority unwinding helper for System Back / Predictive Back (unit-tested). */
enum class PhoneBackTarget {
    POPUP,
    FOLDER,
    SHEET,
    DRAWER_OR_SEARCH,
    EDIT_OR_RESIZE,
    NON_HOME_PAGE,
    NONE,
}

fun resolvePhoneBackTarget(
    hasPopup: Boolean,
    hasFolder: Boolean,
    hasSheet: Boolean,
    isDrawerOpen: Boolean,
    isEditOrResize: Boolean,
    currentPage: Int,
    homePage: Int = 1,
): PhoneBackTarget = when {
    hasPopup -> PhoneBackTarget.POPUP
    hasFolder -> PhoneBackTarget.FOLDER
    hasSheet -> PhoneBackTarget.SHEET
    isDrawerOpen -> PhoneBackTarget.DRAWER_OR_SEARCH
    isEditOrResize -> PhoneBackTarget.EDIT_OR_RESIZE
    currentPage != homePage -> PhoneBackTarget.NON_HOME_PAGE
    else -> PhoneBackTarget.NONE
}

/**
 * 120Hz zero-recomposition gesture state driving `drawerProgress` (0f..1f) strictly
 * in the Compose Draw Phase via `graphicsLayer`.
 */
@Stable
class PhoneDrawerMotion(
    private val scope: CoroutineScope,
    private val screenHeightPx: () -> Float,
) {
    private var dragOverride = mutableFloatStateOf(-1f)
    val progress = Animatable(0f)
    var isDragging by mutableStateOf(false)
        private set
    val isSettledOpen: Boolean by derivedStateOf { !isDragging && currentFraction() >= 0.96f }

    /** Zero-allocation read of drawer progress (0f..1f) during 120Hz drags & settles. */
    fun currentFraction(): Float {
        val raw = dragOverride.floatValue
        return if (raw >= 0f) raw else progress.value
    }

    fun open(initialVelocity: Float = 0f) {
        val start = currentFraction()
        isDragging = false
        dragOverride.floatValue = -1f
        val clampedVel = initialVelocity.coerceIn(-6f, 8f)
        scope.launch {
            if (start != progress.value) progress.snapTo(start)
            progress.animateTo(
                targetValue = 1f,
                initialVelocity = clampedVel,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 300f),
            )
        }
    }

    fun close(initialVelocity: Float = 0f) {
        val start = currentFraction()
        isDragging = false
        dragOverride.floatValue = -1f
        val clampedVel = initialVelocity.coerceIn(-8f, 6f)
        scope.launch {
            if (start != progress.value) progress.snapTo(start)
            progress.animateTo(
                targetValue = 0f,
                initialVelocity = clampedVel,
                animationSpec = spring(dampingRatio = 0.92f, stiffness = 330f),
            )
        }
    }

    /** Smoothly settles residual swipe state without overshoot while SystemUI opens Recents. */
    fun pauseForRecents() {
        val start = currentFraction()
        isDragging = false
        dragOverride.floatValue = -1f
        if (start <= 0.001f) {
            scope.launch { progress.snapTo(0f) }
            return
        }
        scope.launch {
            if (start != progress.value) progress.snapTo(start)
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            )
        }
    }

    /** Snaps drawer state back to closed immediately (used on lifecycle stop/resume cleanup). */
    fun resetImmediate() {
        isDragging = false
        dragOverride.floatValue = -1f
        scope.launch { progress.snapTo(0f) }
    }

    /** Resets only a partial/aborted drag so a fully settled open drawer is preserved. */
    fun resetIfPartial() {
        if (!isSettledOpen && currentFraction() > 0f) {
            resetImmediate()
        }
    }

    /** Zero coroutine allocation per 120Hz pointer frame; cancels any running settle spring on grab. */
    fun snapDrag(deltaY: Float) {
        if (!isDragging) {
            isDragging = true
            if (progress.isRunning) {
                scope.launch { progress.stop() }
            }
        }
        val shiftRangePx = (screenHeightPx() * 0.66f).coerceAtLeast(340f)
        val cur = currentFraction()
        dragOverride.floatValue = (cur - deltaY / shiftRangePx).coerceIn(0f, 1f)
    }

    fun settle(velocityYPxPerSec: Float, flickThresholdPxPerSec: Float = 720f) {
        val shiftRangePx = (screenHeightPx() * 0.66f).coerceAtLeast(340f)
        val normalizedVel = -velocityYPxPerSec / shiftRangePx
        val shouldOpen = shouldSettleDrawerOpen(currentFraction(), velocityYPxPerSec, flickThresholdPxPerSec)
        if (shouldOpen) open(normalizedVel) else close(normalizedVel)
    }

    /** Seamless nested scroll: pulling down at top of Drawer drags it closed in one gesture. */
    fun createDrawerNestedScroll(isAtTop: () -> Boolean): NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && currentFraction() < 0.999f && available.y != 0f) {
                    snapDrag(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && isAtTop()) {
                    snapDrag(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (currentFraction() in 0.01f..0.99f) {
                    settle(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
}

/** Pure helper checking if a held drag falls inside the Swipe-Up-and-Hold Recents zone. */
fun isRecentsHoldProgress(progress: Float): Boolean = progress in 0.08f..0.62f

/** Pure helper requiring both mid-swipe progress and settled finger velocity for Recents. */
fun isRecentsHoldEligible(
    progress: Float,
    velocityYPxPerSec: Float,
    maxHoldVelocityPxPerSec: Float = 220f,
): Boolean = isRecentsHoldProgress(progress) && abs(velocityYPxPerSec) < maxHoldVelocityPxPerSec

/** Pure settle decision matching Pixel Launcher flick & threshold feel. */
fun shouldSettleDrawerOpen(
    fraction: Float,
    velocityYPxPerSec: Float,
    flickThresholdPxPerSec: Float = 720f,
): Boolean = when {
    -velocityYPxPerSec > flickThresholdPxPerSec -> true
    velocityYPxPerSec > flickThresholdPxPerSec -> false
    else -> fraction > 0.34f
}

/**
 * Edge-safe multi-touch gesture detector permanently mounted (`pointerInput(Unit)`) so
 * `isSettledOpen` / state updates never cancel an in-flight 120Hz swipe.
 */
fun Modifier.phoneHomeGestures(
    canStartGesture: () -> Boolean,
    scope: CoroutineScope,
    edgeExclusionPx: Float,
    bottomExclusionPx: Float,
    motion: PhoneDrawerMotion,
    onSwipeDown: () -> Unit,
    onTwoFingerSwipeDown: () -> Unit,
    onSwipeUpAndHoldRecents: () -> Unit,
    onPinchIn: () -> Unit,
    onDrawerDragStart: () -> Unit,
    canTriggerRecentsHold: () -> Boolean = { true },
    sensitivity: PhoneGestureSensitivity = PhoneGestureSensitivity.BALANCED,
    allowSwipeDown: () -> Boolean = { true },
): Modifier = this.pointerInput(sensitivity) {
    val spec = PhoneGestureArbitrator.specFor(sensitivity)
    val densityPx = density
    val slopPx = maxOf(viewConfiguration.touchSlop, spec.minSlopDp * densityPx)
    val flickThresholdPx = spec.drawerFlickDpPerSec * densityPx
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!canStartGesture()) return@awaitEachGesture
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        if (down.position.x < edgeExclusionPx || down.position.x > w - edgeExclusionPx) return@awaitEachGesture
        if (down.position.y > h - bottomExclusionPx) return@awaitEachGesture

        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var totalDy = 0f
        var totalDx = 0f
        var axisLock = GestureAxisLock.UNDECIDED
        var draggingDrawer = false
        var recentsTriggered = false
        var twoFingerFired = false
        var swipeDownFired = false
        var holdJob: Job? = null

        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break

            if (pressed.size >= 2) {
                holdJob?.cancel()
                holdJob = null
                if (!twoFingerFired) {
                    val zoom = event.calculateZoom()
                    if (zoom < 0.84f) {
                        twoFingerFired = true; onPinchIn(); pressed.forEach { it.consume() }; break
                    }
                    totalDy += pressed.map { it.positionChange().y }.average().toFloat()
                    if (PhoneGestureArbitrator.shouldFireTwoFingerDown(totalDy, spec, densityPx)) {
                        twoFingerFired = true; onTwoFingerSwipeDown(); pressed.forEach { it.consume() }; break
                    }
                }
                continue
            }

            if (recentsTriggered) { pressed.first().consume(); continue }

            val change = pressed.first()
            tracker.addPosition(change.uptimeMillis, change.position)
            val delta = change.positionChange()
            totalDx += delta.x
            totalDy += delta.y

            if (axisLock == GestureAxisLock.UNDECIDED) {
                axisLock = PhoneGestureArbitrator.resolveAxisLock(totalDx, totalDy, slopPx, spec)
                when (axisLock) {
                    GestureAxisLock.HORIZONTAL -> break
                    GestureAxisLock.VERTICAL_UP -> {
                        draggingDrawer = true
                        onDrawerDragStart()
                    }
                    GestureAxisLock.VERTICAL_DOWN -> if (!allowSwipeDown()) break
                    GestureAxisLock.UNDECIDED -> Unit
                }
            }

            if (axisLock == GestureAxisLock.VERTICAL_DOWN && !swipeDownFired) {
                val curVelY = tracker.calculateVelocity().y
                if (PhoneGestureArbitrator.shouldFireSwipeDown(totalDy, curVelY, spec, densityPx)) {
                    swipeDownFired = true
                    onSwipeDown()
                    change.consume()
                    break
                }
                continue
            }

            if (draggingDrawer) {
                motion.snapDrag(delta.y)
                val curVelY = tracker.calculateVelocity().y
                if (abs(delta.y) > 4f || !isRecentsHoldEligible(motion.currentFraction(), curVelY)) {
                    holdJob?.cancel()
                    holdJob = null
                }
                if (holdJob == null && canTriggerRecentsHold() && isRecentsHoldEligible(motion.currentFraction(), curVelY)) {
                    holdJob = scope.launch {
                        delay(220L)
                        if (canTriggerRecentsHold() && isRecentsHoldEligible(motion.currentFraction(), tracker.calculateVelocity().y)) {
                            recentsTriggered = true
                            motion.pauseForRecents()
                            onSwipeUpAndHoldRecents()
                        }
                    }
                }
                change.consume()
            }
        }
        holdJob?.cancel()
        if (axisLock == GestureAxisLock.VERTICAL_DOWN && !swipeDownFired && allowSwipeDown()) {
            val endVelY = tracker.calculateVelocity().y
            if (PhoneGestureArbitrator.shouldFireSwipeDown(totalDy, endVelY, spec, densityPx)) {
                onSwipeDown()
            }
        }
        if (draggingDrawer && !recentsTriggered) {
            motion.settle(tracker.calculateVelocity().y, flickThresholdPx)
        }
    }
}

/** Drives Android OS WallpaperManager zoom-out quantized to 0.02f steps (API 30+, reflection for hidden SystemApi). */
@Composable
fun HomeWallpaperZoomEffect(context: Context, view: View, motion: PhoneDrawerMotion) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    LaunchedEffect(motion, view) {
        var lastQ = -1f
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return@LaunchedEffect
        val zoomMethod = runCatching {
            WallpaperManager::class.java.getMethod("setWallpaperZoomOut", IBinder::class.java, Float::class.javaPrimitiveType)
        }.getOrNull() ?: return@LaunchedEffect
        snapshotFlow { (motion.currentFraction() * 50f).toInt() / 50f }.distinctUntilChanged().collect { q ->
            val token = view.windowToken
            if (q != lastQ && token != null) {
                lastQ = q
                runCatching { zoomMethod.invoke(wm, token, q.coerceIn(0f, 1f)) }
            }
        }
    }
}

/** Pixel-staged Home layer transform (ModulateAlpha during active 120Hz transition only). */
fun Modifier.pixelHomeLayer(
    motion: PhoneDrawerMotion,
    screenHeightPx: Float,
    scaleProvider: () -> Float,
    reachOffsetPx: () -> Float,
    alphaProvider: () -> Float = { 1f },
): Modifier = graphicsLayer {
    val p = motion.currentFraction()
    val a = alphaProvider().coerceIn(0f, 1f)
    val s = scaleProvider() * (1f - p * 0.05f)
    scaleX = s; scaleY = s
    alpha = a * (1f - (p / 0.42f)).coerceIn(0f, 1f)
    translationY = reachOffsetPx() - (p * screenHeightPx * 0.07f)
    compositingStrategy = if (p in 0.002f..0.998f || a < 0.998f) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto
}

/** Pixel-staged Drawer scrim skipping GPU draw completely when closed. */
fun Modifier.pixelDrawerScrim(motion: PhoneDrawerMotion): Modifier =
    drawWithContent { if (motion.currentFraction() > 0.002f) drawContent() }
        .graphicsLayer { alpha = (motion.currentFraction() / 0.55f).coerceIn(0f, 0.95f) }

/** Pixel-staged Drawer sheet skipping GPU draw completely when closed. */
fun Modifier.pixelDrawerSheet(
    motion: PhoneDrawerMotion,
    screenHeightPx: Float,
    isBackTarget: () -> Boolean,
    backProgress: () -> Float,
): Modifier = drawWithContent { if (motion.currentFraction() > 0.002f) drawContent() }
    .graphicsLayer {
        val p = motion.currentFraction()
        if (p <= 0.002f) {
            translationY = screenHeightPx; alpha = 0f
        } else {
            val bp = if (isBackTarget()) backProgress() else 0f
            val backScale = 1f - bp * 0.08f
            translationY = (1f - p) * (screenHeightPx * 0.24f) + bp * 90f
            scaleX = backScale; scaleY = backScale
            alpha = ((p - 0.12f) / 0.56f).coerceIn(0f, 1f)
        }
    }
