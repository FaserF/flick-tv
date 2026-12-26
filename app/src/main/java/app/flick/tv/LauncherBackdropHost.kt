// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.flick.tv.home.SeerrWallpaperMetadataOverlay
import app.flick.tv.style.MaterialYouPrefsStore
import app.flick.tv.style.WallpaperPaletteExtractor
import app.flick.tv.wallpaper.SMOOTH_BACKDROP_DURATION_MS
import app.flick.tv.wallpaper.SmoothBackdropLayer
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import kotlinx.coroutines.delay

/**
 * Single-layer double-buffered backdrop host unifying static wallpapers and dynamic
 * Seerr/Continue artwork through [SmoothBackdropLayer] (zero nested `AnimatedContent`,
 * zero black dips, 450 ms EaseOutCubic crossfade with subtle 2.5% parallax drift).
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
    cornerSpotlight: Boolean = false,
    prefetchUrls: List<String> = emptyList(),
    suppressHeroMetaOverlay: Boolean = false,
    activeNowPlayingArtworkUrl: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val glassTier = LocalFaserfGlassTier.current
    val isOledZeroBlur = glassTier == FaserfGlassTier.OLED_ZERO_BLUR

    LaunchedEffect(staticBgUrl, isPhoneMode) {
        if (isPhoneMode && !staticBgUrl.isNullOrBlank()) {
            delay(500L)
            val seeds = WallpaperPaletteExtractor.extractSeeds(context, staticBgUrl)
            if (seeds.isNotEmpty()) MaterialYouPrefsStore.get(context).setExtractedSeeds(seeds)
        }
    }

    var debouncedDynamic by remember { mutableStateOf(dynamicBackdrop) }
    LaunchedEffect(dynamicBackdrop) {
        if (dynamicBackdrop == null) {
            debouncedDynamic = null
        } else {
            delay(BACKDROP_FOCUS_DEBOUNCE_MS)
            debouncedDynamic = dynamicBackdrop
        }
    }

    val activeUrl = debouncedDynamic?.backdropUrl?.takeIf { it.isNotBlank() }
        ?: activeNowPlayingArtworkUrl?.takeIf { it.isNotBlank() }
        ?: staticBgUrl
    val isLowRamTv = remember(isPhoneMode, context) {
        !isPhoneMode && (context.applicationContext as? FlickApplication)?.isLowRamDevice == true
    }
    val targetSize = remember(isPhoneMode, isLowRamTv) {
        when {
            isPhoneMode -> IntSize(1080, 1920)
            isLowRamTv -> IntSize(960, 540)
            else -> IntSize(1280, 720)
        }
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
    val tvVerticalScrim = remember {
        Brush.verticalGradient(
            0.0f to Color(0xB0020617),
            0.18f to Color(0x22020617),
            0.38f to Color(0x28020617),
            0.58f to Color(0xD4020617),
            1.0f to Color(0xFA020617),
        )
    }
    val tvHorizontalScrim = remember {
        Brush.horizontalGradient(
            0.0f to Color(0xCC020617),
            0.45f to Color(0x44020617),
            1.0f to Color(0x55020617),
        )
    }
    val leaveTransparent = isPhoneMode && activeUrl.isNullOrBlank()
    val blurModifier = if (!isPhoneMode && debouncedDynamic == null && blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur((blurAmount.coerceIn(0f, 1f) * 24f).dp)
    } else if (isPhoneMode && blurAmount > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur((blurAmount.coerceIn(0f, 1f) * 24f).dp)
    } else {
        Modifier
    }

    Box(modifier = modifier.fillMaxSize().clipToBounds()) {
        if (!leaveTransparent) {
            SmoothBackdropLayer(
                model = activeUrl,
                targetSize = targetSize,
                browseDirection = browseDirection,
                driftEnabled = !isOledZeroBlur,
                durationMs = if (isOledZeroBlur) 0 else SMOOTH_BACKDROP_DURATION_MS,
                cornerSpotlight = !isPhoneMode && cornerSpotlight && debouncedDynamic != null,
                tvScrimMode = if (!isPhoneMode) (if (debouncedDynamic != null) 2 else 1) else 0,
                dimAmount = if (!isPhoneMode) dimAmount else 0f,
                fallbackColor = if (isPhoneMode) Color.Transparent else Color(0xFF0A0F18),
                prefetchModels = prefetchUrls,
                modifier = Modifier
                    .fillMaxSize()
                    .let { base ->
                        if (isPhoneMode) base.graphicsLayer {
                            val p = backdropProgress().coerceIn(0f, 1f)
                            val px = parallaxFraction().coerceIn(0f, 1f)
                            val s = 1.08f + 0.06f * p
                            val maxShift = ((s - 1f) * size.width * 0.48f).coerceAtLeast(0f)
                            val centered = (px - 0.5f) * 2f
                            scaleX = s
                            scaleY = s
                            translationX = (-centered * 14.dp.toPx()).coerceIn(-maxShift, maxShift)
                        } else base
                    }
                    .then(blurModifier),
            )
            // On TV, scrims + dim are pre-baked directly into the backdrop bitmap (1 pass instead of 6).
            if (isPhoneMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(scrimBrush) },
                )
                if (dimAmount > 0.01f && debouncedDynamic == null) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dimAmount.coerceIn(0f, 0.7f))))
                }
            }
        }

        AnimatedVisibility(
            visible = !isPhoneMode && debouncedDynamic != null && showHeroMeta && (!suppressHeroMetaOverlay || isFocusedContinue),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            debouncedDynamic?.let { item ->
                SeerrWallpaperMetadataOverlay(
                    item = item,
                    isFocusedContinue = isFocusedContinue,
                )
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

private const val BACKDROP_FOCUS_DEBOUNCE_MS = 350L
