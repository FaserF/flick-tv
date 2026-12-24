// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.flick.tv.home.SeerrWallpaperBackdrop
import app.flick.tv.style.MaterialYouPrefsStore
import app.flick.tv.style.WallpaperPaletteExtractor
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.delay

/**
 * Hardware-accelerated backdrop host smoothly crossfading between dynamic Seerr/Continue
 * backdrops and full-resolution static wallpapers (`1080x1920` phone / `1920x1080` TV).
 * Debounces focus backdrop updates by 150ms and keys outer AnimatedContent strictly on
 * mode boolean to prevent double nested AnimatedContent + Crossfade animations.
 */
@Composable
internal fun LauncherBackdropHost(
    dynamicBackdrop: SeerrWallpaperItem?,
    staticBgUrl: String?,
    isPhoneMode: Boolean,
    isFocusedContinue: Boolean,
    showHeroMeta: Boolean,
    backdropProgress: () -> Float,
    browseDirection: Int = 1,
    dimAmount: Float = 0.18f,
    blurAmount: Float = 0f,
    parallaxFraction: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(staticBgUrl) {
        if (!staticBgUrl.isNullOrBlank()) {
            val seeds = WallpaperPaletteExtractor.extractSeeds(context, staticBgUrl)
            if (seeds.isNotEmpty()) MaterialYouPrefsStore.get(context).setExtractedSeeds(seeds)
        }
    }
    var debouncedDynamic by remember { mutableStateOf(dynamicBackdrop) }
    var retainedDynamic by remember { mutableStateOf(dynamicBackdrop) }
    LaunchedEffect(dynamicBackdrop) {
        if (dynamicBackdrop == null) {
            debouncedDynamic = null
        } else {
            delay(BACKDROP_FOCUS_DEBOUNCE_MS)
            debouncedDynamic = dynamicBackdrop
            retainedDynamic = dynamicBackdrop
        }
    }
    val isDynamicMode = debouncedDynamic != null
    val scrimBrush = remember {
        Brush.verticalGradient(
            listOf(
                M3ExpressiveTokens.ScrimTop,
                M3ExpressiveTokens.ScrimMid,
                M3ExpressiveTokens.ScrimBottom,
            ),
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (isPhoneMode) {
                        val p = backdropProgress().coerceIn(0f, 1f)
                        val px = parallaxFraction().coerceIn(-1f, 1f)
                        val s = 1.04f + 0.07f * p
                        scaleX = s
                        scaleY = s
                        translationX = -px * 28.dp.toPx()
                    }
                },
        ) {
            AnimatedContent(
                targetState = isDynamicMode,
                transitionSpec = {
                    fadeIn(FaserfMotion.previewFadeTween()) togetherWith fadeOut(FaserfMotion.fastTween())
                },
                contentKey = { dynamic -> dynamic },
                label = "launcher_backdrop_mode",
            ) { dynamic ->
                val activeDynamic = debouncedDynamic ?: retainedDynamic
                if (dynamic && activeDynamic != null) {
                    SeerrWallpaperBackdrop(
                        item = activeDynamic,
                        isPhone = isPhoneMode,
                        isFocusedContinue = isFocusedContinue,
                        showHeroMeta = showHeroMeta,
                        browseDirection = browseDirection,
                    )
                } else if (isPhoneMode && staticBgUrl.isNullOrBlank()) {
                    // Leave transparent so the OS system wallpaper shows through cleanly.
                } else {
                    val reqWidth = if (isPhoneMode) 720 else 960
                    val reqHeight = if (isPhoneMode) 1280 else 540
                    val bgReq = remember(staticBgUrl, reqWidth, reqHeight, context) {
                        ImageRequest.Builder(context)
                            .data(staticBgUrl)
                            .size(reqWidth, reqHeight)
                            .crossfade(false)
                            .allowHardware(true)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    }
                    Box(Modifier.fillMaxSize()) {
                        val blurModifier = if (blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur((blurAmount.coerceIn(0f, 1f) * 24f).dp)
                        } else {
                            Modifier
                        }
                        AsyncImage(
                            model = bgReq,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().then(blurModifier),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(scrimBrush),
                        )
                        if (dimAmount > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = dimAmount.coerceIn(0f, 0.7f))),
                            )
                        }
                    }
                }
            }
        }
        if (isPhoneMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = backdropProgress().coerceIn(0f, 1f)
                        if (p > 0.001f) {
                            drawRect(Color(0xFF020617).copy(alpha = (p * 0.45f).coerceIn(0f, 0.45f)))
                        }
                    },
            )
        }
    }
}

private const val BACKDROP_FOCUS_DEBOUNCE_MS = 150L
