// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.videobridge.VideoInlinePreviewResolver
import de.faserf.videobridge.VideoInlinePreviewSpec
import kotlinx.coroutines.delay

/**
 * Lightweight muted inline hover/focus video preview played inside focused YouTube/SmartTube
 * cards after a 650 ms settle debounce. Zero audio focus theft; instant cleanup on unfocus.
 */
@Composable
fun InlineVideoFocusPreview(
    focused: Boolean,
    videoUrlOrId: String,
    thumbnailUrl: String?,
    modifier: Modifier = Modifier,
    proxyPreviewBaseUrl: String? = null,
    debounceMs: Long = VideoInlinePreviewSpec.DEFAULT_FOCUS_DEBOUNCE_MS,
) {
    val tier = LocalFaserfGlassTier.current
    var previewActive by remember(videoUrlOrId) { mutableStateOf(false) }
    var frameIdx by remember(videoUrlOrId) { mutableIntStateOf(0) }

    val spec = remember(videoUrlOrId, thumbnailUrl, proxyPreviewBaseUrl, debounceMs) {
        VideoInlinePreviewResolver.resolve(
            urlOrId = videoUrlOrId,
            thumbnailUrl = thumbnailUrl,
            proxyPreviewBaseUrl = proxyPreviewBaseUrl,
            debounceMs = debounceMs,
        )
    }

    LaunchedEffect(focused, spec?.videoId) {
        if (!focused || spec == null || tier == FaserfGlassTier.OLED_ZERO_BLUR) {
            previewActive = false
            frameIdx = 0
            return@LaunchedEffect
        }
        delay(spec.debounceMs)
        previewActive = true
        val frames = spec.fallbackFrameUrls
        if (frames.size > 1) {
            val startedAt = System.currentTimeMillis()
            while (System.currentTimeMillis() - startedAt < spec.maxDurationMs) {
                delay(1_800L)
                frameIdx = (frameIdx + 1) % frames.size
            }
        }
    }

    DisposableEffect(videoUrlOrId) {
        onDispose { previewActive = false }
    }

    val motion = rememberInfiniteTransition(label = "inline_preview_kb")
    val zoom by motion.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Reverse),
        label = "inline_preview_zoom",
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (previewActive && spec != null) {
            val currentUrl = spec.fallbackFrameUrls.getOrElse(frameIdx) { spec.primaryUrl }
            val ctx = LocalContext.current
            AnimatedContent(
                targetState = currentUrl,
                transitionSpec = { fadeIn(FaserfMotion.previewFadeTween()) togetherWith fadeOut(FaserfMotion.previewFadeTween()) },
                label = "storyboard_frame",
            ) { url ->
                AsyncImage(
                    model = remember(url, ctx) {
                        coil.request.ImageRequest.Builder(ctx)
                            .data(url)
                            .size(480, 270)
                            .allowHardware(true)
                            .crossfade(false)
                            .build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                        },
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB8020617))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "PREVIEW",
                    color = Color(0xFFE2E8F0),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
