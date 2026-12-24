package app.flick.tv.wallpaper

import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.ImageLoader
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Hardware-backed wallpaper crossfade host:
 * - Caps decoded frames at 1080p (phone) / 720p (TV)
 * - Uses `allowHardware(true)` with GPU-drawn fallback & contrast shade (no 66 MB software heap spike)
 */
@Composable
fun WallpaperBackground(
    photo: WallpaperPhoto?,
    dimAmount: Float,
    modifier: Modifier = Modifier,
) {
    val dim = dimAmount.takeIf { it.isFinite() }?.coerceIn(0f, .7f) ?: .18f
    val filter = remember(dim) {
        val brightness = 1f - dim
        ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) })
    }
    val config = LocalConfiguration.current
    val isTv = (config.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    BoxWithConstraints(modifier) {
        val target = capWallpaperDecodeSize(constraints.maxWidth, constraints.maxHeight, isTv)
        WallpaperFrames(photo, target, filter)
    }
}

internal fun capWallpaperDecodeSize(widthPx: Int, heightPx: Int, isTv: Boolean): IntSize {
    val maxLong = if (isTv) 1280 else 1920
    val maxShort = if (isTv) 720 else 1080
    val w = widthPx.coerceAtLeast(1)
    val h = heightPx.coerceAtLeast(1)
    val isLandscape = w >= h
    val capW = if (isLandscape) maxLong else maxShort
    val capH = if (isLandscape) maxShort else maxLong
    return IntSize(w.coerceAtMost(capW), h.coerceAtMost(capH))
}

@Composable
private fun WallpaperFrames(photo: WallpaperPhoto?, target: IntSize, filter: ColorFilter) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    var previous by remember { mutableStateOf<ImageBitmap?>(null) }
    val opacity = remember { Animatable(1f) }
    val fallbackBrush = remember {
        Brush.verticalGradient(listOf(Color(0xFF243448), Color(0xFF111720)))
    }
    val shadeBrush = remember {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.78f),
            0.16f to Color.Black.copy(alpha = 0.65f),
            0.46f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.86f),
        )
    }

    LaunchedEffect(photo?.uri, target) {
        opacity.snapTo(1f)
        previous = null
        if (photo == null) {
            shown = null
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context)
            .data(photo.uri)
            .size(target.width, target.height)
            .scale(Scale.FILL)
            .allowHardware(true)
            .allowRgb565(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
        val bitmap = loadWallpaper(context.imageLoader, request) ?: return@LaunchedEffect
        previous = shown
        shown = bitmap
        opacity.snapTo(0f)
        opacity.animateTo(1f, tween(700))
        previous = null
    }

    Box(modifier = Modifier.fillMaxSize().background(fallbackBrush)) {
        listOfNotNull(previous, shown).forEach { frame ->
            key(frame) {
                val incoming = frame === shown
                Image(
                    bitmap = frame,
                    contentDescription = null,
                    colorFilter = filter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = if (incoming) opacity.value else 1f
                    },
                )
            }
        }
        Box(modifier = Modifier.fillMaxSize().drawBehind { drawRect(shadeBrush) })
    }
}

private val wallpaperRetryDelays = listOf(1_000L, 2_000L, 4_000L)

/** Retry briefly when storage or an image server is not ready, keeping the current frame visible. */
private suspend fun loadWallpaper(loader: ImageLoader, request: ImageRequest): ImageBitmap? {
    for (attempt in 0..wallpaperRetryDelays.size) {
        val image = try {
            val result = loader.execute(request) as? SuccessResult
            (result?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (image != null) return image
        delay(wallpaperRetryDelays.getOrNull(attempt) ?: return null)
    }
    return null
}
