// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortPlaybackMode
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import de.faserf.shortshub.ShortsPlayerPool
import de.faserf.wellbeing.WellbeingGateDecision
import kotlinx.coroutines.delay

/** Fullscreen 9:16 VerticalPager feed with 3-slot ExoPlayer pre-buffering, gestures & dopamine dimming. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ShortsVerticalFeedScreen(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onOpenInMedia: ((String) -> Unit)?,
    onOpenInMusic: ((String, String, String) -> Unit)?,
    onRequestProviderLogin: (de.faserf.shorts.ShortProvider) -> Unit,
) {
    val context = LocalContext.current
    val playerPool = remember(context) { ShortsPlayerPool(context) }
    val pagerState = rememberPagerState(initialPage = state.activeIndex.coerceIn(0, (state.feed.size - 1).coerceAtLeast(0)), pageCount = { state.feed.size.coerceAtLeast(1) })
    val gateAllowed = state.gateDecision is WellbeingGateDecision.Allowed
    val saturation = (state.gateDecision as? WellbeingGateDecision.Allowed)?.dopamineSaturation ?: 1f

    var cleanMode by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var speed2x by remember { mutableStateOf(false) }
    var showHeart by remember { mutableStateOf(false) }
    var lastPageMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(playerPool) { onDispose { playerPool.release() } }

    LaunchedEffect(pagerState.currentPage, state.feed, gateAllowed, state.policy.disableAutoLoop, state.settings.mutedByDefault) {
        if (state.feed.isNotEmpty()) {
            val elapsed = (System.currentTimeMillis() - lastPageMs).coerceAtLeast(0L)
            if (pagerState.currentPage != state.activeIndex) {
                controller.onPageChanged(pagerState.currentPage, elapsed)
                lastPageMs = System.currentTimeMillis()
            }
            playerPool.prepareWindow(
                items = state.feed,
                currentIndex = pagerState.currentPage,
                autoLoop = !state.policy.disableAutoLoop,
                playCurrent = gateAllowed && !isPaused,
                muted = state.settings.mutedByDefault,
                onRewatch = { item -> controller.recordSignal(de.faserf.shorts.ShortEngagementEvent(item = item, rewatchCount = 1)) },
            )
        }
    }

    LaunchedEffect(gateAllowed, isPaused) { playerPool.setPlaying(gateAllowed && !isPaused) }
    LaunchedEffect(speed2x) { playerPool.setSpeed(if (speed2x) 2.0f else 1.0f) }
    LaunchedEffect(showHeart) { if (showHeart) { delay(650L); showHeart = false } }

    LaunchedEffect(gateAllowed, isPaused) {
        while (gateAllowed && !isPaused) {
            delay(1000L)
            controller.onWatchTick(1L)
        }
    }

    val grayscalePaint = remember(saturation) {
        if (saturation >= 0.99f) null else Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) })
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (state.feed.isEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (state.isLoadingFeed) "Loading Shorts…" else "No shorts available", color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        } else {
            VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                val item = state.feed[page]
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(item.itemKey) {
                            detectTapGestures(
                                onTap = { isPaused = !playerPool.togglePlayPause() },
                                onDoubleTap = {
                                    controller.toggleLike(item)
                                    showHeart = true
                                },
                                onLongPress = { speed2x = !speed2x },
                            )
                        },
                ) {
                    ShortMediaSurface(item = item, playerPool = playerPool, pageIndex = page, grayscalePaint = grayscalePaint, onLoginClick = { onRequestProviderLogin(item.provider) })

                    if (!cleanMode) {
                        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.78f))))
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 84.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.provider.displayName.uppercase(), color = Color(0xFFF43F5E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                if (item.creatorName.isNotBlank()) {
                                    Text("@${item.creatorName}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(item.title, color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (item.audioTrackTitle.isNotBlank()) {
                                Text("♪ ${item.audioTrackTitle}", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        ShortsActionRail(
                            item = item,
                            isLiked = item.itemKey in state.likedIds,
                            isDisliked = item.itemKey in state.dislikedIds,
                            isSaved = item.itemKey in state.savedIds,
                            hideCounts = state.policy.hideLikeAndViewCounts,
                            hideComments = state.policy.hideComments,
                            onLike = { controller.toggleLike(item) },
                            onDislike = { controller.toggleDislike(item) },
                            onComments = { controller.loadComments(item) },
                            onSave = { controller.toggleSave(item) },
                            onShare = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.canonicalUrl)
                                context.startActivity(Intent.createChooser(send, "Share Short"))
                            },
                            onOpenInMedia = onOpenInMedia?.let { fn -> { fn(item.externalId) } },
                            onOpenInMusic = onOpenInMusic?.let { fn -> { fn(item.externalId, item.title, item.streamUrl) } },
                            onLessLikeThis = { controller.markLessLikeThis(item) },
                            onBlockCreator = { controller.blockCreator(item) },
                            onBlockTopic = { tag -> controller.blockTopic(item, tag) },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 24.dp),
                        )
                    }
                }
            }
        }

        // Top provider filter bar + subtle Wellbeing remaining indicator.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShortFeedFilter.entries.forEach { f ->
                val labelRes = when (f) {
                    ShortFeedFilter.MIX -> R.string.shorts_filter_mix
                    ShortFeedFilter.YOUTUBE -> R.string.shorts_filter_youtube
                    ShortFeedFilter.INSTAGRAM -> R.string.shorts_filter_instagram
                    ShortFeedFilter.TIKTOK -> R.string.shorts_filter_tiktok
                }
                FilterChip(selected = state.filter == f, onClick = { controller.setFilter(f) }, label = { Text(stringResource(labelRes)) })
            }
            (state.gateDecision as? WellbeingGateDecision.Allowed)?.remainingDailySec?.let { rem ->
                Text(
                    text = "${rem / 60}m left",
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (speed2x) {
                Text("2×", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold, modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }

        AnimatedVisibility(visible = showHeart, enter = scaleIn() + fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFF43F5E), modifier = Modifier.size(92.dp))
        }
        AnimatedVisibility(visible = isPaused && !showHeart, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Icon(Icons.Rounded.Pause, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(64.dp))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ShortMediaSurface(
    item: ShortItem,
    playerPool: ShortsPlayerPool,
    pageIndex: Int,
    grayscalePaint: Paint?,
    onLoginClick: () -> Unit,
) {
    when {
        item.playbackMode == ShortPlaybackMode.AUTH_REQUIRED -> {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${item.provider.displayName} requires sign-in", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(item.statusReason.ifBlank { "No anti-bot bypass is performed." }, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                Button(onClick = onLoginClick) { Text("Sign in") }
            }
        }
        item.playbackMode == ShortPlaybackMode.EMBEDDED_WEBVIEW && item.webFallbackUrl.isNotBlank() -> {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        webViewClient = WebViewClient()
                        loadUrl(item.webFallbackUrl)
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
            )
        }
        else -> {
            val player = playerPool.playerForPage(pageIndex)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        this.player = player
                        if (grayscalePaint != null) setLayerType(android.view.View.LAYER_TYPE_HARDWARE, grayscalePaint)
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.setLayerType(
                        if (grayscalePaint != null) android.view.View.LAYER_TYPE_HARDWARE else android.view.View.LAYER_TYPE_NONE,
                        grayscalePaint,
                    )
                },
            )
        }
    }
}
