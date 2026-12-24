// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.home.SeerrWallpaperBackdrop
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.designsystem.motion.FaserfMotion

private sealed interface BackdropLayerState {
    data class Dynamic(val item: SeerrWallpaperItem) : BackdropLayerState
    data class Static(val url: String?) : BackdropLayerState
}

/**
 * Hardware-accelerated backdrop host smoothly crossfading between dynamic Seerr/Continue
 * backdrops and full-resolution static wallpapers (`1080x1920` phone / `1920x1080` TV).
 * Reads [backdropProgress] strictly inside draw/layer phases to keep 120Hz drags recomposition-free.
 */
@Composable
internal fun LauncherBackdropHost(
    dynamicBackdrop: SeerrWallpaperItem?,
    staticBgUrl: String?,
    isPhoneMode: Boolean,
    isFocusedContinue: Boolean,
    showHeroMeta: Boolean,
    backdropProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val targetState = remember(dynamicBackdrop, staticBgUrl) {
        if (dynamicBackdrop != null) BackdropLayerState.Dynamic(dynamicBackdrop)
        else BackdropLayerState.Static(staticBgUrl)
    }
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
                        if (p > 0.001f) {
                            val s = 1f + 0.07f * p
                            scaleX = s
                            scaleY = s
                        }
                    }
                },
        ) {
            AnimatedContent(
                targetState = targetState,
                transitionSpec = {
                    fadeIn(FaserfMotion.previewFadeTween()) togetherWith fadeOut(FaserfMotion.fastTween())
                },
                contentKey = { state ->
                    when (state) {
                        is BackdropLayerState.Dynamic -> "dyn:${state.item.id}:${state.item.backdropUrl}"
                        is BackdropLayerState.Static -> "static:${state.url.orEmpty()}"
                    }
                },
                label = "launcher_backdrop_crossfade",
            ) { layer ->
                when (layer) {
                    is BackdropLayerState.Dynamic -> {
                        SeerrWallpaperBackdrop(
                            item = layer.item,
                            isPhone = isPhoneMode,
                            isFocusedContinue = isFocusedContinue,
                            showHeroMeta = showHeroMeta,
                        )
                    }
                    is BackdropLayerState.Static -> {
                        val reqWidth = if (isPhoneMode) 1080 else 1920
                        val reqHeight = if (isPhoneMode) 1920 else 1080
                        val bgReq = remember(layer.url, reqWidth, reqHeight, context) {
                            ImageRequest.Builder(context)
                                .data(layer.url)
                                .size(reqWidth, reqHeight)
                                .crossfade(false)
                                .allowHardware(true)
                                .allowRgb565(true)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .build()
                        }
                        Box(Modifier.fillMaxSize()) {
                            AsyncImage(
                                model = bgReq,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(scrimBrush),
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
