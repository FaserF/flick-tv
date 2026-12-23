// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    val progress = Animatable(0f)

    fun open(initialVelocity: Float = 0f) {
        scope.launch {
            progress.animateTo(
                targetValue = 1f,
                initialVelocity = initialVelocity,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    fun close(initialVelocity: Float = 0f) {
        scope.launch {
            progress.animateTo(
                targetValue = 0f,
                initialVelocity = initialVelocity,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
    }

    fun snapDrag(deltaY: Float) {
        val h = screenHeightPx().coerceAtLeast(320f)
        val next = (progress.value - deltaY / h).coerceIn(0f, 1f)
        scope.launch { progress.snapTo(next) }
    }

    fun settle(velocityYPxPerSec: Float) {
        val h = screenHeightPx().coerceAtLeast(320f)
        val normalizedVel = -velocityYPxPerSec / h
        val shouldOpen = when {
            normalizedVel > 0.65f -> true
            normalizedVel < -0.65f -> false
            else -> progress.value > 0.42f
        }
        if (shouldOpen) open(normalizedVel) else close(normalizedVel)
    }

    /** Seamless nested scroll: pulling down at top of Drawer drags it closed in one gesture. */
    fun createDrawerNestedScroll(isAtTop: () -> Boolean): NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && progress.value < 0.999f && available.y != 0f) {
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
                if (progress.value in 0.01f..0.99f) {
                    settle(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
}

/** Pure helper checking if a held drag falls inside the Swipe-Up-and-Hold Recents zone. */
fun isRecentsHoldProgress(progress: Float): Boolean = progress in 0.08f..0.62f

/**
 * Edge-safe multi-touch gesture detector for the smartphone home screen:
 * - Excludes left/right system Back-Swipe edges and bottom QuickStep Recents/Home bar
 * - 1-finger vertical swipe up -> 1:1 finger-tracking App Drawer drag
 * - 1-finger swipe up & hold (185ms in mid zone) -> Recent Apps Overview
 * - 1-finger vertical swipe down -> Notification Shade / configured action
 * - 2-finger vertical swipe down -> Quick Settings
 * - 2-finger pinch-in -> Home Edit Overview
 */
fun Modifier.phoneHomeGestures(
    enabled: Boolean,
    scope: CoroutineScope,
    edgeExclusionPx: Float,
    bottomExclusionPx: Float,
    motion: PhoneDrawerMotion,
    onSwipeDown: () -> Unit,
    onTwoFingerSwipeDown: () -> Unit,
    onSwipeUpAndHoldRecents: () -> Unit,
    onPinchIn: () -> Unit,
    onDrawerDragStart: () -> Unit,
): Modifier = if (!enabled) this else this.pointerInput(enabled) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        // Strictly yield system edge Back-Swipe & bottom QuickStep Recents/Home zones to SystemUI!
        if (down.position.x < edgeExclusionPx || down.position.x > w - edgeExclusionPx) return@awaitEachGesture
        if (down.position.y > h - bottomExclusionPx) return@awaitEachGesture

        var totalDy = 0f
        var totalDx = 0f
        var draggingDrawer = false
        var recentsTriggered = false
        var twoFingerFired = false
        var swipeDownFired = false
        var holdJob: Job? = null
        var lastMoveTime = down.uptimeMillis
        var lastDy = 0f
        var velocityY = 0f

        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break

            if (pressed.size >= 2) {
                holdJob?.cancel()
                if (!twoFingerFired) {
                    val zoom = event.calculateZoom()
                    if (zoom < 0.84f) {
                        twoFingerFired = true
                        onPinchIn()
                        pressed.forEach { it.consume() }
                        break
                    }
                    val avgDy = pressed.map { it.positionChange().y }.average().toFloat()
                    totalDy += avgDy
                    if (totalDy > 90f) {
                        twoFingerFired = true
                        onTwoFingerSwipeDown()
                        pressed.forEach { it.consume() }
                        break
                    }
                }
                continue
            }

            if (recentsTriggered) {
                pressed.first().consume()
                continue
            }

            val change = pressed.first()
            val delta = change.positionChange()
            val dt = (change.uptimeMillis - lastMoveTime).coerceAtLeast(1L)
            lastMoveTime = change.uptimeMillis
            totalDx += delta.x
            totalDy += delta.y
            lastDy = delta.y
            velocityY = (lastDy / dt) * 1000f

            if (!draggingDrawer && !swipeDownFired && abs(totalDy) > 26f && abs(totalDy) > abs(totalDx) * 1.25f) {
                if (totalDy < 0f) {
                    draggingDrawer = true
                    onDrawerDragStart()
                } else if (totalDy > 72f) {
                    swipeDownFired = true
                    onSwipeDown()
                    change.consume()
                    break
                }
            }
            if (draggingDrawer) {
                motion.snapDrag(delta.y)
                if (abs(delta.y) > 4f) {
                    holdJob?.cancel()
                    if (isRecentsHoldProgress(motion.progress.value)) {
                        holdJob = scope.launch {
                            delay(185L)
                            if (isRecentsHoldProgress(motion.progress.value)) {
                                recentsTriggered = true
                                motion.close()
                                onSwipeUpAndHoldRecents()
                            }
                        }
                    }
                }
                change.consume()
            }
        }
        holdJob?.cancel()
        if (draggingDrawer && !recentsTriggered) {
            motion.settle(velocityY)
        }
    }
}
