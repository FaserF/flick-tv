// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens
import kotlinx.coroutines.delay

/**
 * Shared modern carousel foundation for both Wallpaper Carousel and Smart Feed:
 *  - [CarouselBrowseState]: manual stepping, wrap-around, pause cooldown
 *  - [CarouselAutoRotateEffect]: lifecycle-aware rotation paused when highlighted/idle/power-save
 *  - [CarouselDotsAndProgress]: unified pill dots + optional step arrows & GPU progress track
 */
@Stable
class CarouselBrowseState {
    var index by mutableIntStateOf(0)
        private set
    var manualBrowseUntilMs by mutableLongStateOf(0L)
        private set
    var lastStepAtMs by mutableLongStateOf(0L)
        private set

    fun step(delta: Int, itemCount: Int, pauseSec: Int, nowMs: Long = System.currentTimeMillis()) {
        if (itemCount <= 0) return
        index = ((index + delta) % itemCount + itemCount) % itemCount
        lastStepAtMs = nowMs
        if (pauseSec > 0) {
            manualBrowseUntilMs = nowMs + pauseSec * 1_000L
        }
    }

    fun clampTo(itemCount: Int) {
        if (itemCount <= 0) {
            index = 0
        } else if (index >= itemCount) {
            index = index % itemCount
        }
    }

    fun remainingPauseMs(nowMs: Long = System.currentTimeMillis()): Long =
        (manualBrowseUntilMs - nowMs).coerceAtLeast(0L)
}

@Composable
fun rememberCarouselBrowseState(): CarouselBrowseState = remember { CarouselBrowseState() }

fun visibleCarouselDotRange(count: Int, activeIndex: Int, maxVisible: Int = 7): IntRange {
    if (count <= 0) return IntRange.EMPTY
    if (count <= maxVisible) return 0 until count
    val safeActive = activeIndex.coerceIn(0, count - 1)
    val half = maxVisible / 2
    val start = (safeActive - half).coerceIn(0, count - maxVisible)
    return start until (start + maxVisible)
}

@Composable
fun CarouselAutoRotateEffect(
    enabled: Boolean,
    itemCount: Int,
    intervalSeconds: Int,
    isHighlighted: Boolean,
    remainingPauseMs: () -> Long,
    onAdvance: () -> Unit,
    durationMultiplier: Float = 1f,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, enabled, itemCount, intervalSeconds, isHighlighted, durationMultiplier) {
        if (!enabled || itemCount <= 1) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val pauseMs = remainingPauseMs()
                if (pauseMs > 0L) delay(pauseMs)
                val waitMs = (intervalSeconds.coerceIn(5, 900) * 1_000L * durationMultiplier.coerceAtLeast(0.5f)).toLong()
                delay(waitMs)
                if (isHighlighted || remainingPauseMs() > 0L) continue
                onAdvance()
            }
        }
    }
}

@Composable
fun CarouselDotsAndProgress(
    count: Int,
    activeIndex: Int,
    highlighted: Boolean,
    visible: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = Color.White,
    progressProvider: (() -> Float)? = null,
    onStep: ((Int) -> Unit)? = null,
) {
    if (count <= 1) return
    val targetAlpha = when {
        !visible -> 0f
        highlighted -> 0.94f
        else -> 0.34f
    }
    val alpha by animateFloatAsState(targetAlpha, tween(200), label = "carouselDotAlpha")
    if (alpha <= 0.01f) return
    val dotRange = remember(count, activeIndex) { visibleCarouselDotRange(count, activeIndex, maxVisible = 7) }
    val safeActive = activeIndex.coerceIn(0, count - 1)

    Row(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(999.dp))
            .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = if (highlighted) 0.50f else 0.24f))
            .border(
                width = 0.5.dp,
                color = Color.White.copy(alpha = if (highlighted) 0.32f else 0.14f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onStep != null) {
            Text(
                text = "‹",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                modifier = Modifier.clickable { onStep(-1) }.padding(horizontal = 2.dp),
            )
        }
        for (idx in dotRange) {
            val isActive = idx == safeActive
            val width by animateDpAsState(if (isActive) 14.dp else 4.dp, tween(160), label = "carouselDotW")
            Box(
                modifier = Modifier
                    .height(4.dp)
                    .width(width)
                    .clip(CircleShape)
                    .background(
                        if (isActive) accentColor.copy(alpha = 0.95f)
                        else Color.White.copy(alpha = 0.36f),
                    )
                    .then(
                        if (isActive && progressProvider != null) {
                            Modifier.drawBehind {
                                val p = progressProvider().coerceIn(0f, 1f)
                                drawRoundRect(
                                    color = accentColor,
                                    size = Size(size.width * p, size.height),
                                    cornerRadius = CornerRadius(size.height / 2f),
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        if (onStep != null) {
            Text(
                text = "›",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                modifier = Modifier.clickable { onStep(1) }.padding(horizontal = 2.dp),
            )
        }
    }
}
