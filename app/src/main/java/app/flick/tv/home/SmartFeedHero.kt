package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import android.content.Context
import android.os.PowerManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.theme.TvLayout
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.M3ExpressiveTokens

/**
 * Google-TV-inspired interactive Smart Feed row:
 *  - Featured Hero card with artwork/logo/icon, badge, title, subtitle, quick-action chips,
 *    optional inline scannable QR code, dot indicator, and progress bar
 *  - Auto-rotates every [rotateSeconds] with 400ms crossfade while the row is NOT focused
 *  - Alert cards dwell 2× longer; focusing a mini card immediately previews it in the Hero
 */
@Composable
fun SmartFeedHeroRow(
    cards: List<SmartFeedCard>,
    rotateSeconds: Int,
    inlineQrEnabled: Boolean,
    enabled: Boolean,
    rowFocused: Boolean,
    bodyModifier: (SmartFeedCard) -> Modifier,
    miniModifier: (Int, SmartFeedCard) -> Modifier = { _, _ -> Modifier },
    onPrimaryClick: (SmartFeedCard) -> Unit,
    onLongPressQr: (SmartFeedCard) -> Unit,
    onQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit,
    isIdle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeCardId by remember { mutableStateOf(cards.first().id) }
    var focusedMiniCardId by remember { mutableStateOf<String?>(null) }
    var focusExpandedHeroToken by remember { mutableStateOf(0) }
    val heroFocusRequester = remember { FocusRequester() }
    val safeIndex = resolveActiveSmartFeedIndex(cards.map { it.id }, activeCardId)
    val activeCard = cards[safeIndex]
    val progressAnim = remember { Animatable(0f) }
    val rowState = rememberLazyListState()
    val powerSave = remember(context) {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }
    LaunchedEffect(focusExpandedHeroToken) {
        if (focusExpandedHeroToken > 0) {
            withFrameNanos { }
            runCatching { heroFocusRequester.requestFocus() }
        }
    }

    // Pre-warm upcoming inline QR bitmaps off the UI thread so card switches feel instantaneous.
    LaunchedEffect(cards, inlineQrEnabled) {
        if (!inlineQrEnabled) return@LaunchedEffect
        cards.take(5).forEach { c ->
            if (c.qrUrl.isNotBlank() && QrBitmap.peek(c.qrUrl) == null) {
                QrBitmap.generateAsync(c.qrUrl)
            }
        }
    }

    val shouldRotate = rotateSeconds > 0 && cards.size > 1 && !rowFocused && !isIdle && !powerSave
    LaunchedEffect(lifecycleOwner, shouldRotate, activeCard.id, rotateSeconds, cards.size) {
        progressAnim.snapTo(0f)
        if (!shouldRotate) return@LaunchedEffect
        val dwellMultiplier = if (activeCard.id == "ha_alert" || activeCard.iconKey == "alert") 2 else 1
        val durationMs = rotateSeconds.coerceIn(5, 120) * 1_000 * dwellMultiplier
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
            )
            activeCardId = cards[(safeIndex + 1) % cards.size].id
        }
    }

    LaunchedEffect(activeCardId, rowFocused, cards.size) {
        if (rowFocused && safeIndex >= 0 && cards.size > 1) {
            rowState.animateScrollToItem(safeIndex)
        }
    }

    val startPad = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding
    LazyRow(
        state = rowState,
        modifier = modifier
            .fillMaxWidth()
            .horizontalFadingEdges(rowState, startFade = 56.dp, endFade = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 4.dp, bottom = 6.dp),
    ) {
        itemsIndexed(cards, key = { _, c -> c.id }) { index, card ->
            val isExpanded = card.id == activeCard.id
            val cardWidth = if (isExpanded) 580.dp else 124.dp
            Box(modifier = Modifier.width(cardWidth)) {
                if (isExpanded) {
                    SmartFeedHeroCard(
                        card = card,
                        allCount = cards.size,
                        activeIndex = index,
                        showProgress = shouldRotate,
                        progressProvider = { progressAnim.value },
                        inlineQrEnabled = inlineQrEnabled,
                        enabled = enabled,
                        cardWidth = cardWidth,
                        bodyModifier = bodyModifier(card).focusRequester(heroFocusRequester),
                        onPrimaryClick = { onPrimaryClick(card) },
                        onLongPressQr = { onLongPressQr(card) },
                        onQuickAction = { action -> onQuickAction(card, action) },
                    )
                } else {
                    SmartFeedMiniCard(
                        card = card,
                        isActive = card.id == focusedMiniCardId,
                        enabled = enabled,
                        cardWidth = cardWidth,
                        modifier = miniModifier(index, card),
                        onFocusChanged = { hasFocus ->
                            if (hasFocus) focusedMiniCardId = card.id
                            else if (focusedMiniCardId == card.id) focusedMiniCardId = null
                        },
                        onClick = {
                            when (val result = resolveSmartFeedClick(activeCard.id, card.id)) {
                                is SmartFeedClickResult.Expand -> {
                                    activeCardId = result.cardId
                                    focusExpandedHeroToken++
                                }
                                is SmartFeedClickResult.Open -> onPrimaryClick(card)
                            }
                        },
                        onLongClick = { onLongPressQr(card) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartFeedHeroCard(
    card: SmartFeedCard,
    allCount: Int,
    activeIndex: Int,
    showProgress: Boolean,
    progressProvider: () -> Float,
    inlineQrEnabled: Boolean,
    enabled: Boolean,
    cardWidth: Dp,
    bodyModifier: Modifier,
    onPrimaryClick: () -> Unit,
    onLongPressQr: () -> Unit,
    onQuickAction: (SmartFeedAction) -> Unit,
) {
    val accent = remember(card.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary)
    }
    var qrBitmap by remember(card.qrUrl, inlineQrEnabled) {
        mutableStateOf(if (inlineQrEnabled) QrBitmap.peek(card.qrUrl) else null)
    }
    LaunchedEffect(card.qrUrl, inlineQrEnabled) {
        qrBitmap = if (inlineQrEnabled && card.qrUrl.isNotBlank()) QrBitmap.generateAsync(card.qrUrl) else null
    }
    Row(
        modifier = Modifier
            .width(cardWidth)
            .height(142.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xCC0B1221))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onPrimaryClick,
            onLongClick = onLongPressQr,
            enabled = enabled,
            modifier = bodyModifier.weight(1f).fillMaxHeight(),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0x440F172A),
                focusedContainerColor = Color(0x881E293B),
            ),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(14.dp)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        ) {
            AnimatedContent(
                targetState = card,
                transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(260)) },
                label = "SmartFeedHeroFade",
                modifier = Modifier.fillMaxSize(),
            ) { current ->
                val curAccent = remember(current.accentHex) {
                    runCatching { Color(android.graphics.Color.parseColor(current.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary)
                }
                Box(Modifier.fillMaxSize()) {
                    if (current.imageUrl.isNotBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(current.imageUrl)
                                .size(640, 260)
                                .crossfade(false)
                                .allowHardware(true)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alpha = 0.34f,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.horizontalGradient(listOf(Color(0xE80B1221), Color(0xAA0B1221), Color(0x440B1221))),
                            ),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FeedVisualBadge(current, curAccent, sizeDp = 56)
                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    current.badge,
                                    color = curAccent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                Text(
                                    current.title,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    current.subtitle,
                                    color = M3ExpressiveTokens.OnSurfaceMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    repeat(allCount.coerceAtMost(8)) { idx ->
                                        Box(
                                            Modifier
                                                .size(if (idx == activeIndex % 8) 10.dp else 5.dp, 5.dp)
                                                .clip(CircleShape)
                                                .background(if (idx == activeIndex % 8) curAccent else Color(0x55FFFFFF)),
                                        )
                                    }
                                }
                                if (showProgress) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(3.dp)
                                            .drawBehind {
                                                val p = progressProvider().coerceIn(0f, 1f)
                                                val r = CornerRadius(size.height / 2f, size.height / 2f)
                                                drawRoundRect(color = M3ExpressiveTokens.GlassHairline, cornerRadius = r)
                                                val fillW = (size.width * p).coerceAtLeast(0f)
                                                if (fillW > 1f) {
                                                    drawRoundRect(
                                                        brush = Brush.horizontalGradient(
                                                            colors = listOf(curAccent.copy(alpha = 0.65f), curAccent, Color.White.copy(alpha = 0.92f)),
                                                            startX = 0f,
                                                            endX = fillW,
                                                        ),
                                                        size = Size(fillW, size.height),
                                                        cornerRadius = r,
                                                    )
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier.width(86.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            if (card.quickActions.isNotEmpty()) {
                card.quickActions.take(2).forEach { action ->
                    Surface(
                        onClick = { onQuickAction(action) },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color(0x551E293B),
                            contentColor = Color.White,
                            focusedContainerColor = accent,
                            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.3f)), shape = RoundedCornerShape(10.dp)),
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                    ) {
                        Box(Modifier.fillMaxSize().padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            Text(action.label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Fixed right QR/visual slot so the Hero card never jumps width when rotating.
        Box(
            modifier = Modifier.width(90.dp).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            val activeQr = qrBitmap
            if (activeQr != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Image(
                        bitmap = activeQr.asImageBitmap(),
                        contentDescription = "QR code for ${card.title}",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier
                            .size(86.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(6.dp),
                    )
                    Text(de.faserf.common.DeviceCopy.qrActionLabel(isPhone = false), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 8.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    FeedVisualBadge(card, accent, sizeDp = 44)
                }
            }
        }
    }
}

@Composable
private fun SmartFeedMiniCard(
    card: SmartFeedCard,
    isActive: Boolean,
    enabled: Boolean,
    cardWidth: Dp,
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val accent = remember(card.accentHex) { runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary) }
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.size(cardWidth, 142.dp).onFocusChanged { onFocusChanged(it.isFocused) },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (isActive) Color(0x7A1E293B) else M3ExpressiveTokens.GlassFill, focusedContainerColor = Color(0x991E293B)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(if (isActive) 1.5.dp else 1.dp, accent.copy(alpha = if (isActive) 0.75f else 0.25f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
            FeedVisualBadge(card, accent, sizeDp = 40)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.badge, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.title, color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun FeedVisualBadge(card: SmartFeedCard, accent: Color, sizeDp: Int) {
    val ctx = LocalContext.current
    val appDrawable = remember(card.iconKey, ctx) {
        if (card.iconKey.startsWith("app:")) {
            val pkg = card.iconKey.removePrefix("app:")
            runCatching { ctx.packageManager.getApplicationBanner(pkg) ?: ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()
        } else null
    }
    Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.18f)).border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        when {
            card.imageUrl.isNotBlank() && sizeDp <= 44 -> AsyncImage(ImageRequest.Builder(ctx).data(card.imageUrl).size(128, 128).crossfade(false).build(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            appDrawable != null -> AsyncImage(appDrawable, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
            else -> Icon(feedIcon(card.iconKey), null, tint = accent, modifier = Modifier.size((sizeDp * 0.56f).dp))
        }
    }
}
