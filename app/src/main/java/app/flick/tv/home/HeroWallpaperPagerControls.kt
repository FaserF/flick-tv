// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.WallpaperSourceMode
import de.faserf.common.recManualScrollPauseSec
import de.faserf.mediahub.MediaDetailItem
import de.faserf.mediahub.MediaProvider
import kotlinx.coroutines.delay
import de.faserf.common.M3ExpressiveTokens

/** Holds manual hero wallpaper browsing state, slide direction, and auto-rotation pause timer. */
@Stable
class HeroWallpaperBrowseState {
    var index by mutableIntStateOf(0)
        private set
    var direction by mutableIntStateOf(1)
        private set
    var manualBrowseUntilMs by mutableLongStateOf(0L)
        private set
    var lastStepAtMs by mutableLongStateOf(0L)
        private set
    var isHeroFocused by mutableStateOf(false)

    fun step(delta: Int, itemCount: Int, pauseSec: Int) {
        if (itemCount <= 1 || delta == 0) return
        val normalizedDelta = if (delta < 0) -1 else 1
        direction = normalizedDelta
        val next = ((index % itemCount) + itemCount + normalizedDelta) % itemCount
        index = next
        val now = System.currentTimeMillis()
        lastStepAtMs = now
        manualBrowseUntilMs = now + pauseSec.coerceIn(5, 120) * 1000L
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
fun rememberHeroWallpaperBrowseState(): HeroWallpaperBrowseState = remember { HeroWallpaperBrowseState() }

/** Returns a contiguous visible dot range capped at [maxVisible] (default 7). */
internal fun visibleDotRange(count: Int, activeIndex: Int, maxVisible: Int = 7): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val safeCount = count.coerceAtLeast(1)
    val safeMax = maxVisible.coerceAtLeast(1)
    if (safeCount <= safeMax) return 0 until safeCount
    val clamped = activeIndex.coerceIn(0, safeCount - 1)
    val half = safeMax / 2
    var start = (clamped - half).coerceAtLeast(0)
    val end = (start + safeMax - 1).coerceAtMost(safeCount - 1)
    if (end - start + 1 < safeMax) {
        start = (end - safeMax + 1).coerceAtLeast(0)
    }
    return start..end
}

/**
 * Ultra-subtle translucent `‹ • • ● • • ›` indicator for recommendation hero wallpapers.
 * Brightens softly when focused or stepped and fades out cleanly when [visible] is false.
 */
@Composable
fun HeroWallpaperIndicator(
    count: Int,
    activeIndex: Int,
    highlighted: Boolean,
    visible: Boolean,
    onStep: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (count <= 1) return
    val targetAlpha = when {
        !visible -> 0f
        highlighted -> 0.92f
        else -> 0.34f
    }
    val alpha by animateFloatAsState(targetAlpha, tween(200), label = "heroIndicatorAlpha")
    if (alpha <= 0.01f) return
    val dotRange = remember(count, activeIndex) { visibleDotRange(count, activeIndex, maxVisible = 7) }
    val safeActive = activeIndex.coerceIn(0, count - 1)

    Row(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(999.dp))
            .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = if (highlighted) 0.48f else 0.22f))
            .border(
                width = 0.5.dp,
                color = Color.White.copy(alpha = if (highlighted) 0.30f else 0.12f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            modifier = if (onStep != null) Modifier.clickable { onStep(-1) }.padding(horizontal = 2.dp) else Modifier,
        )
        for (idx in dotRange) {
            val isActive = idx == safeActive
            val width by animateDpAsState(if (isActive) 13.dp else 4.dp, tween(160), label = "heroDotW")
            Box(
                modifier = Modifier
                    .height(4.dp)
                    .width(width)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (isActive) 0.95f else 0.38f)),
            )
        }
        Text(
            text = "›",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            modifier = if (onStep != null) Modifier.clickable { onStep(1) }.padding(horizontal = 2.dp) else Modifier,
        )
    }
}

/**
 * Subtle focusable TV Hero Browse Zone above the top launcher row:
 * D-Pad Left/Right steps recommendations, OK/Center opens Media Detail / Request.
 */
@Composable
fun TvHeroBrowseZone(
    item: SeerrWallpaperItem,
    count: Int,
    activeIndex: Int,
    lastStepAtMs: Long,
    visible: Boolean,
    onStep: (Int) -> Unit,
    onOpenDetail: (SeerrWallpaperItem) -> Unit,
    onHeroFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    var userInteracted by remember { mutableStateOf(false) }
    var focusAcquiredAtMs by remember { mutableLongStateOf(0L) }
    var recentlyStepped by remember { mutableStateOf(false) }
    LaunchedEffect(lastStepAtMs) {
        if (lastStepAtMs > 0L) {
            recentlyStepped = true
            delay(3_000L)
            recentlyStepped = false
        }
    }
    val showHighlight = (isFocused && userInteracted) || recentlyStepped
    val highlighted = showHighlight
    Box(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(16.dp))
            .background(if (showHighlight) Color.White.copy(alpha = 0.09f) else Color.Transparent)
            .border(
                width = if (showHighlight) 1.5.dp else 0.dp,
                color = if (showHighlight) Color.White.copy(alpha = 0.55f) else Color.Transparent,
                shape = RoundedCornerShape(16.dp),
            )
            .onFocusChanged { fs ->
                if (fs.isFocused && !isFocused) {
                    focusAcquiredAtMs = System.currentTimeMillis()
                }
                if (!fs.isFocused) userInteracted = false
                isFocused = fs.isFocused
                onHeroFocusChanged(fs.isFocused && userInteracted)
            }
            .onPreviewKeyEvent { ev ->
                if (!isFocused || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (!userInteracted) {
                    userInteracted = true
                    onHeroFocusChanged(true)
                }
                val justFocused = (System.currentTimeMillis() - focusAcquiredAtMs) < 180L
                when (ev.key) {
                    Key.DirectionLeft -> {
                        onStep(-1)
                        true
                    }
                    Key.DirectionRight -> {
                        onStep(1)
                        true
                    }
                    Key.DirectionUp -> {
                        if (justFocused || ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        if (onMoveUp != null) { onMoveUp(); true } else false
                    }
                    Key.DirectionDown -> {
                        if (justFocused || ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                        if (onMoveDown != null) { onMoveDown(); true } else false
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        onOpenDetail(item)
                        true
                    }
                    else -> when (ev.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_BUTTON_A,
                        android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
                        -> {
                            onOpenDetail(item)
                            true
                        }
                        else -> false
                    }
                }
            }
            .focusable(),
        contentAlignment = Alignment.BottomStart,
    ) {
        HeroWallpaperIndicator(
            count = count,
            activeIndex = activeIndex,
            highlighted = highlighted,
            visible = visible,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 0.dp),
        )
    }
}

fun applyHeroWallpaperGlobalKeys(
    modifier: Modifier,
    enabled: Boolean,
    onStep: (Int) -> Unit,
): Modifier = modifier.heroWallpaperGlobalKeys(enabled, onStep)

/**
 * Global TV remote shortcuts to step hero wallpapers from anywhere on Home without leaving the row.
 */
fun Modifier.heroWallpaperGlobalKeys(
    enabled: Boolean,
    onStep: (Int) -> Unit,
): Modifier = onPreviewKeyEvent { ev ->
    if (!enabled || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when {
        ev.key == Key.ChannelUp || ev.key == Key.PageUp ||
            ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BUTTON_R1 -> {
            onStep(1)
            true
        }
        ev.key == Key.ChannelDown || ev.key == Key.PageDown ||
            ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BUTTON_L1 -> {
            onStep(-1)
            true
        }
        else -> false
    }
}

/**
 * Subtle horizontal swipe gesture for stepping recommendation hero wallpapers on Phone header.
 */
@Composable
fun Modifier.heroWallpaperHorizontalSwipe(
    enabled: Boolean,
    onStep: (Int) -> Unit,
): Modifier {
    if (!enabled) return this
    val thresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
    return pointerInput(enabled, thresholdPx) {
        var totalDrag = 0f
        var consumed = false
        detectHorizontalDragGestures(
            onDragStart = { totalDrag = 0f; consumed = false },
            onDragEnd = { totalDrag = 0f; consumed = false },
            onDragCancel = { totalDrag = 0f; consumed = false },
            onHorizontalDrag = { _, dragAmount ->
                if (!consumed) {
                    totalDrag += dragAmount
                    if (totalDrag <= -thresholdPx) {
                        consumed = true
                        onStep(1)
                    } else if (totalDrag >= thresholdPx) {
                        consumed = true
                        onStep(-1)
                    }
                }
            },
        )
    }
}

/** Maps a [SeerrWallpaperItem] into [MediaDetailItem] so OK opens the shared detail/play/request overlay. */
fun seerrWallpaperToMediaDetail(item: SeerrWallpaperItem): MediaDetailItem {
    val isLocal = item.source.equals("local", ignoreCase = true) || item.source.equals("jellyfin", ignoreCase = true)
    val providers = buildList {
        if (isLocal) add(MediaProvider.JELLYFIN)
        if (item.source.equals("seerr", ignoreCase = true) || item.tmdbId != null) add(MediaProvider.SEERR)
    }.ifEmpty { listOf(MediaProvider.SEERR) }
    return MediaDetailItem(
        id = item.id,
        title = item.title,
        overview = item.overview,
        mediaType = item.mediaType.ifBlank { "movie" },
        year = item.year,
        tmdb = item.rating,
        genres = item.genres,
        backdropUrl = item.backdropUrl,
        posterUrl = item.backdropUrl,
        seerrId = item.tmdbId,
        seerrStatus = if (isLocal) 5 else 0,
        providers = providers,
        source = if (isLocal) "jellyfin" else "seerr",
        subtitle = item.reason,
        jellyfinItemId = if (isLocal) item.id else "",
    )
}

/**
 * Self-contained controller coordinating recommendation fetching, auto-rotation pause timer,
 * manual L/R stepping, and TV/Phone host UI overlays without bloating shell composables.
 */
@Stable
class HeroWallpaperController(
    val browse: HeroWallpaperBrowseState,
    private val pauseSecProvider: () -> Int,
) {
    var items by mutableStateOf<List<SeerrWallpaperItem>>(SeerrWallpaperEngine.peekCached())
    var isFocusedContinue by mutableStateOf(false)
    var isHeroHighlighted by mutableStateOf(false)
    var sourceActive by mutableStateOf(false)
    val focusRequester = FocusRequester()

    val count: Int get() = if (sourceActive) items.size else 0
    val activeItem: SeerrWallpaperItem?
        get() = if (sourceActive && items.isNotEmpty()) items[browse.index % items.size] else null
    val canFocusTvHero: Boolean get() = activeItem != null && !isFocusedContinue && items.isNotEmpty()

    fun step(delta: Int) = browse.step(delta, items.size, pauseSecProvider())

    @Composable
    fun TvHost(
        visible: Boolean,
        onUserActivity: () -> Unit,
        onMoveUp: (() -> Unit)? = null,
        onMoveDown: (() -> Unit)? = null,
        onOpenDetail: (SeerrWallpaperItem) -> Unit,
    ) {
        val current = activeItem ?: return
        if (!visible || isFocusedContinue || items.isEmpty()) return
        TvHeroBrowseZone(
            item = current,
            count = items.size,
            activeIndex = browse.index,
            lastStepAtMs = browse.lastStepAtMs,
            visible = true,
            onStep = ::step,
            onOpenDetail = onOpenDetail,
            onHeroFocusChanged = { focused ->
                isHeroHighlighted = focused
                if (focused) onUserActivity()
            },
            focusRequester = focusRequester,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            modifier = Modifier.padding(start = 42.dp, top = 104.dp).width(560.dp).height(132.dp),
        )
    }

    @Composable
    fun PhoneHeader(
        enabled: Boolean,
        headerContent: @Composable () -> Unit,
    ) {
        var steppedRecently by remember { mutableStateOf(false) }
        LaunchedEffect(browse.lastStepAtMs) {
            if (browse.lastStepAtMs > 0L) { steppedRecently = true; delay(3_000L); steppedRecently = false }
        }
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.heroWallpaperHorizontalSwipe(enabled && count > 1) { step(it) },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            headerContent()
            HeroWallpaperIndicator(
                count = count,
                activeIndex = browse.index,
                highlighted = steppedRecently,
                visible = enabled && count > 1,
                onStep = ::step,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
fun rememberHeroWallpaperController(
    ecoCfg: FaserfRuntimeConfig,
    sourceMode: WallpaperSourceMode,
    intervalSeconds: Int,
    onFallbackAdvance: () -> Unit,
): HeroWallpaperController {
    val browse = rememberHeroWallpaperBrowseState()
    val controller = remember(browse) { HeroWallpaperController(browse) { ecoCfg.recManualScrollPauseSec } }
    val recAvailable = ecoCfg.seerrConnected || (ecoCfg.jellyfinUrl.isNotBlank() && ecoCfg.jellyfinApiKey.isNotBlank())
    controller.sourceActive = sourceMode == WallpaperSourceMode.Seerr && recAvailable
    var lastRecKey by remember { mutableStateOf<Any?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(sourceMode, recAvailable, ecoCfg.seerrUserOverride, ecoCfg.recommendation) {
        if (sourceMode == WallpaperSourceMode.Seerr && recAvailable) {
            val nextKey = Triple(ecoCfg.seerrUrl, ecoCfg.seerrUserOverride, ecoCfg.recommendation)
            val force = lastRecKey != null && lastRecKey != nextKey
            lastRecKey = nextKey
            controller.items = SeerrWallpaperEngine.fetchRecommendations(ecoCfg, forceRefresh = force)
            browse.clampTo(controller.items.size)
        }
    }
    LaunchedEffect(lifecycleOwner, intervalSeconds, sourceMode, controller.items.size, browse.manualBrowseUntilMs, controller.isHeroHighlighted) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val pauseMs = browse.remainingPauseMs()
                if (pauseMs > 0L) delay(pauseMs)
                delay(intervalSeconds.coerceIn(15, 900) * 1000L)
                if (controller.isHeroHighlighted || browse.remainingPauseMs() > 0L) continue
                if (sourceMode == WallpaperSourceMode.Seerr && controller.items.isNotEmpty()) {
                    browse.step(1, controller.items.size, 0)
                } else onFallbackAdvance()
            }
        }
    }
    return controller
}
