// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.wallpaper

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Smooth EaseOutCubic curve tuned for zero-jitter 60Hz TV & 120Hz phone backdrop crossfades. */
val SmoothBackdropEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

const val SMOOTH_BACKDROP_DURATION_MS = 450
private const val BACKDROP_DRIFT_FRACTION = 0.025f
private const val BACKDROP_SCALE_BASE = 1.05f

/**
 * Pure helper computing parallax translation fraction during a crossfade (`0 -> 1`).
 * Starts at `±2.5%` matching [browseDirection] and settles smoothly to `0f`.
 */
fun computeBackdropDriftFraction(progress: Float, browseDirection: Int, enabled: Boolean): Float {
    if (!enabled) return 0f
    val clamped = progress.coerceIn(0f, 1f)
    val sign = if (browseDirection < 0) -1f else 1f
    return sign * BACKDROP_DRIFT_FRACTION * (1f - clamped)
}

/**
 * Double-buffered hardware-accelerated backdrop layer:
 * - Keeps the previous frame 100% opaque until the incoming frame finishes decoding AND fading in.
 * - Zero black dip, zero blank flash, zero nested `AnimatedContent` saveLayer stutter.
 * - Subtle directional parallax drift (`2.5%`) automatically disabled on OLED/reduced-motion tiers.
 * - Optional TV Corner Spotlight mask blending artwork smoothly into the top-right corner (`68% × 72%`).
 */
@Composable
fun SmoothBackdropLayer(
    model: Any?,
    targetSize: IntSize,
    modifier: Modifier = Modifier,
    colorFilter: ColorFilter? = null,
    browseDirection: Int = 1,
    driftEnabled: Boolean = true,
    durationMs: Int = SMOOTH_BACKDROP_DURATION_MS,
    cornerSpotlight: Boolean = false,
    fallbackColor: Color = Color(0xFF0A0F18),
    prefetchModels: List<Any> = emptyList(),
) {
    val context = LocalContext.current
    var settledBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var incomingBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var incomingDir by remember { mutableIntStateOf(1) }
    val progress = remember { Animatable(1f) }
    val activeDuration = if (driftEnabled) durationMs else durationMs.coerceAtMost(200)

    LaunchedEffect(prefetchModels, targetSize) {
        if (prefetchModels.isEmpty()) return@LaunchedEffect
        val loader = context.applicationContext.imageLoader
        coroutineScope {
            prefetchModels.take(3).forEach { nextModel ->
                launch {
                    val req = buildBackdropRequest(context, nextModel, targetSize)
                    loader.enqueue(req)
                }
            }
        }
    }

    LaunchedEffect(model, targetSize) {
        if (model == null || (model is String && model.isBlank())) {
            incomingBitmap = null
            settledBitmap = null
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        val req = buildBackdropRequest(context, model, targetSize)
        val decoded = decodeWithRetry(context, req) ?: return@LaunchedEffect
        if (settledBitmap == null) {
            settledBitmap = decoded
            incomingBitmap = null
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        incomingDir = if (browseDirection < 0) -1 else 1
        incomingBitmap = decoded
        progress.snapTo(0f)
        if (activeDuration <= 0) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = activeDuration, easing = SmoothBackdropEasing),
            )
        }
        settledBitmap = decoded
        incomingBitmap = null
    }

    val spotlightModifier = if (cornerSpotlight) {
        Modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        0.28f to Color.Transparent,
                        0.70f to Color.Black,
                        1.0f to Color.Black,
                    ),
                    blendMode = BlendMode.DstIn,
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color.Black,
                        0.68f to Color.Black,
                        0.96f to Color.Transparent,
                        1.0f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
    } else {
        Modifier
    }

    Box(modifier = modifier.fillMaxSize().background(fallbackColor).then(spotlightModifier)) {
        val base = settledBitmap
        val next = incomingBitmap
        if (base != null) {
            Image(
                bitmap = base,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (driftEnabled && next != null) {
                            val outShift = computeBackdropDriftFraction(1f - progress.value, -incomingDir, true)
                            scaleX = BACKDROP_SCALE_BASE
                            scaleY = BACKDROP_SCALE_BASE
                            translationX = outShift * size.width
                        }
                    },
            )
        }
        if (next != null) {
            Image(
                bitmap = next,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = progress.value
                        if (driftEnabled) {
                            val inShift = computeBackdropDriftFraction(progress.value, incomingDir, true)
                            scaleX = BACKDROP_SCALE_BASE
                            scaleY = BACKDROP_SCALE_BASE
                            translationX = inShift * size.width
                        }
                    },
            )
        }
    }
}

private fun buildBackdropRequest(context: Context, model: Any, size: IntSize): ImageRequest =
    ImageRequest.Builder(context.applicationContext)
        .data(model)
        .size(size.width.coerceAtLeast(1), size.height.coerceAtLeast(1))
        .scale(Scale.FILL)
        .crossfade(false)
        .allowHardware(true)
        .allowRgb565(true)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .build()

private val RETRY_DELAYS_MS = listOf(800L, 1_800L)

private suspend fun decodeWithRetry(context: Context, request: ImageRequest): ImageBitmap? {
    val loader = context.applicationContext.imageLoader
    for (attempt in 0..RETRY_DELAYS_MS.size) {
        val decoded = try {
            val result = loader.execute(request) as? SuccessResult
            (result?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            FaserfLogger.d("SmoothBackdrop", "Backdrop decode attempt $attempt failed: ${err.message}")
            null
        }
        if (decoded != null) return decoded
        delay(RETRY_DELAYS_MS.getOrNull(attempt) ?: return null)
    }
    return null
}
