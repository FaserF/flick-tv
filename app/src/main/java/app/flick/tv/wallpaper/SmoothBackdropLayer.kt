// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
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
    tvScrimMode: Int = 0, // 0=none, 1=static scrim+dim, 2=dynamic vertical+horizontal scrim
    dimAmount: Float = 0f,
    fallbackColor: Color = Color(0xFF0A0F18),
    prefetchModels: List<Any> = emptyList(),
) {
    val context = LocalContext.current
    var settledBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var incomingBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var incomingDir by remember { mutableIntStateOf(1) }
    val progress = remember { Animatable(1f) }
    val activeDuration = if (driftEnabled) durationMs else durationMs.coerceAtMost(200)
    val bakeKey = if (tvScrimMode > 0) (tvScrimMode * 1000) + (dimAmount.coerceIn(0f, 0.7f) * 100).toInt() + (if (cornerSpotlight) 10000 else 0) else 0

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

    LaunchedEffect(model, targetSize, bakeKey) {
        if (model == null || (model is String && model.isBlank())) {
            incomingBitmap = null
            settledBitmap = null
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        val req = buildBackdropRequest(context, model, targetSize)
        val decoded = decodeWithRetry(context, req, tvScrimMode, dimAmount, cornerSpotlight, fallbackColor) ?: return@LaunchedEffect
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

    val spotlightHBrush = remember(fallbackColor) {
        Brush.horizontalGradient(
            0.0f to fallbackColor,
            0.28f to fallbackColor,
            0.70f to Color.Transparent,
            1.0f to Color.Transparent,
        )
    }
    val spotlightVBrush = remember(fallbackColor) {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.68f to Color.Transparent,
            0.96f to fallbackColor,
            1.0f to fallbackColor,
        )
    }

    Box(modifier = modifier.fillMaxSize().background(fallbackColor)) {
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
        // Zero-offscreen Corner Spotlight (only when not already pre-baked into the bitmap).
        if (cornerSpotlight && tvScrimMode == 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        drawRect(spotlightHBrush)
                        drawRect(spotlightVBrush)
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

private suspend fun decodeWithRetry(
    context: Context,
    request: ImageRequest,
    tvScrimMode: Int = 0,
    dimAmount: Float = 0f,
    cornerSpotlight: Boolean = false,
    fallbackColor: Color = Color(0xFF0A0F18),
): ImageBitmap? {
    val loader = context.applicationContext.imageLoader
    val effectiveRequest = if (tvScrimMode > 0) request.newBuilder().allowHardware(false).build() else request
    for (attempt in 0..RETRY_DELAYS_MS.size) {
        val decoded = try {
            val result = loader.execute(effectiveRequest) as? SuccessResult
            val bmp = (result?.drawable as? BitmapDrawable)?.bitmap
            if (bmp != null) {
                if (tvScrimMode > 0) {
                    bakeTvBackdropBitmap(bmp, tvScrimMode, dimAmount, cornerSpotlight, fallbackColor).asImageBitmap()
                } else {
                    bmp.asImageBitmap()
                }
            } else null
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

/**
 * Pre-bakes all TV scrims, dim, and optional corner-spotlight into a single opaque RGB_565
 * bitmap off the main thread so Mali-G31 renders the backdrop in 1 pass instead of 6.
 */
private fun bakeTvBackdropBitmap(
    src: Bitmap,
    tvScrimMode: Int,
    dimAmount: Float,
    cornerSpotlight: Boolean,
    fallbackColor: Color,
): Bitmap {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
    val canvas = Canvas(out)
    val fb = android.graphics.Color.rgb(
        (fallbackColor.red * 255).toInt(),
        (fallbackColor.green * 255).toInt(),
        (fallbackColor.blue * 255).toInt(),
    )
    canvas.drawColor(fb)
    canvas.drawBitmap(src, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    val p = Paint(Paint.DITHER_FLAG)
    if (cornerSpotlight) {
        val fbClear = android.graphics.Color.argb(0, (fallbackColor.red * 255).toInt(), (fallbackColor.green * 255).toInt(), (fallbackColor.blue * 255).toInt())
        p.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(fb, fb, fbClear, fbClear), floatArrayOf(0f, 0.28f, 0.70f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(fbClear, fbClear, fb, fb), floatArrayOf(0f, 0.68f, 0.96f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }
    if (tvScrimMode == 2) {
        p.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(0xB0020617.toInt(), 0x22020617, 0x28020617, 0xD4020617.toInt(), 0xFA020617.toInt()),
            floatArrayOf(0f, 0.18f, 0.38f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(0xCC020617.toInt(), 0x44020617, 0x55020617),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    } else {
        p.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(0x99020617.toInt(), 0x44020617, 0xE6020617.toInt()),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        if (dimAmount > 0.01f) {
            p.shader = null
            p.color = android.graphics.Color.argb((dimAmount.coerceIn(0f, 0.7f) * 255).toInt(), 0, 0, 0)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        }
    }
    return out
}
