// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import android.content.Context
import android.os.PowerManager
import android.view.TextureView
import androidx.annotation.OptIn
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.videobridge.VideoInlinePreviewResolver
import de.faserf.videobridge.VideoInlinePreviewSpec
import de.faserf.videobridge.VideoPreviewKind
import kotlinx.coroutines.delay
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Muted inline hover/focus video preview played inside focused Video cards after a settle debounce.
 * Uses a real muted `ExoPlayer` (`volume = 0f`, zero audio focus theft) when a direct preview stream
 * is available, falling back seamlessly to multi-frame storyboard Ken Burns animation on error/OLED.
 */
@OptIn(UnstableApi::class)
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
    val ctx = LocalContext.current
    val powerSaveMode = remember(ctx) {
        (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }
    var previewActive by remember(videoUrlOrId) { mutableStateOf(false) }
    var frameIdx by remember(videoUrlOrId) { mutableIntStateOf(0) }
    var streamFailed by remember(videoUrlOrId) { mutableStateOf(false) }
    var videoReady by remember(videoUrlOrId) { mutableStateOf(false) }

    val spec = remember(videoUrlOrId, thumbnailUrl, proxyPreviewBaseUrl, debounceMs) {
        VideoInlinePreviewResolver.resolve(
            urlOrId = videoUrlOrId,
            thumbnailUrl = thumbnailUrl,
            proxyPreviewBaseUrl = proxyPreviewBaseUrl,
            debounceMs = debounceMs,
        )
    }
    val useExoStream = previewActive &&
        !powerSaveMode &&
        spec?.kind == VideoPreviewKind.DIRECT_STREAM &&
        !streamFailed &&
        tier != FaserfGlassTier.OLED_ZERO_BLUR

    LaunchedEffect(focused, spec?.videoId, powerSaveMode) {
        if (!focused || spec == null || powerSaveMode || tier == FaserfGlassTier.OLED_ZERO_BLUR) {
            previewActive = false
            videoReady = false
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
                if (!videoReady) frameIdx = (frameIdx + 1) % frames.size
            }
        }
    }

    val previewPlayer = remember(useExoStream, spec?.primaryUrl) {
        if (!useExoStream || spec == null) return@remember null
        ExoPlayer.Builder(ctx)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ false,
            )
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(spec.primaryUrl))
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(previewPlayer) {
        val player = previewPlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { videoReady = true }
            override fun onPlayerError(error: PlaybackException) {
                streamFailed = true
                videoReady = false
            }
        }
        player.addListener(listener)
        onDispose {
            videoReady = false
            player.removeListener(listener)
            player.release()
        }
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
            if (!videoReady) {
                val currentUrl = spec.fallbackFrameUrls.getOrElse(frameIdx) { spec.primaryUrl }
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
            }
            if (previewPlayer != null) {
                AndroidView(
                    factory = { context ->
                        TextureView(context).apply { previewPlayer.setVideoTextureView(this) }
                    },
                    onRelease = { view -> previewPlayer.clearVideoTextureView(view) },
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (videoReady) 1f else 0f },
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(FaserfDarkColors.Bg.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (videoReady) "LIVE" else "PREVIEW",
                    color = FaserfDarkColors.Text,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
