package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import android.content.Context
import android.os.PowerManager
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
import androidx.compose.material3.MaterialTheme as M3Theme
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
    bodyModifier: (Int, SmartFeedCard) -> Modifier,
    miniModifier: (Int, SmartFeedCard) -> Modifier = { _, _ -> Modifier },
    onPrimaryClick: (SmartFeedCard) -> Unit,
    onLongPressQr: (SmartFeedCard) -> Unit,
    onQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit,
    isIdle: Boolean = false,
    isRowProminent: Boolean = true,
    startPad: Dp = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeCardId by remember { mutableStateOf(cards.first().id) }
    var displayedCards by remember { mutableStateOf(cards) }
    var displayedIds by remember { mutableStateOf(cards.map { it.id }) }
    LaunchedEffect(cards, rowFocused) {
        val next = stabilizeSmartFeedOrder(
            currentDisplayedIds = displayedIds,
            incoming = cards,
            freezeOrder = rowFocused,
            idOf = { it.id },
        )
        displayedCards = next
        displayedIds = next.map { it.id }
    }
    val renderCards = if (displayedCards.isNotEmpty()) displayedCards else cards
    val safeIndex = resolveActiveSmartFeedIndex(renderCards.map { it.id }, activeCardId)
    val activeCard = renderCards[safeIndex]
    val progressAnim = remember { Animatable(0f) }
    val rowState = rememberLazyListState()
    val powerSave = remember(context) {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }

    // Pre-warm upcoming inline QR bitmaps off the UI thread so card switches feel instantaneous.
    LaunchedEffect(renderCards, inlineQrEnabled) {
        if (!inlineQrEnabled) return@LaunchedEffect
        renderCards.take(5).forEach { c ->
            if (c.qrUrl.isNotBlank() && QrBitmap.peek(c.qrUrl) == null) {
                QrBitmap.generateAsync(c.qrUrl)
            }
        }
    }

    val shouldRotate = rotateSeconds > 0 && renderCards.size > 1 && !rowFocused && !isIdle && !powerSave && isRowProminent
    LaunchedEffect(lifecycleOwner, shouldRotate, activeCard.id, rotateSeconds, renderCards.size) {
        progressAnim.snapTo(0f)
        if (!shouldRotate) return@LaunchedEffect
        val dwellMultiplier = if (activeCard.id == "ha_alert" || activeCard.iconKey == "alert" || activeCard.dwellMultiplier > 1f) 2 else 1
        val durationMs = rotateSeconds.coerceIn(5, 120) * 1_000 * dwellMultiplier
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
            )
            activeCardId = renderCards[(safeIndex + 1) % renderCards.size].id
        }
    }

    // Do NOT call rowState.animateScrollToItem(safeIndex) while rowFocused is true:
    // Compose's LazyRow brings the focused item into view naturally, and forcing
    // animateScrollToItem snaps every focused card to index 0, causing wild jumping.

    // Calm fixed-width editorial telemetry rail powered by centralized FaserfSmartChannelKit.
    val displayItems = remember(renderCards) {
        renderCards.map { card ->
            val accent = runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }
                .getOrDefault(M3ExpressiveTokens.AccentPrimary)
            val badgeParts = card.badge.split("·").map { it.trim() }
            val eyebrow = badgeParts.firstOrNull().orEmpty().ifBlank { card.badge }
            val metricBadge = when {
                badgeParts.size > 1 -> badgeParts.last()
                card.liveProgressPercent != null -> "${card.liveProgressPercent}%"
                card.liveEtaLabel.isNotBlank() -> card.liveEtaLabel
                else -> ""
            }
            val primaryAction = card.quickActions.firstOrNull()?.label.orEmpty()
            val secondaryAction = card.quickActions.getOrNull(1)?.label.orEmpty()
            de.faserf.designsystem.channels.SmartChannelDisplayItem(
                id = card.id,
                eyebrow = eyebrow,
                title = card.title,
                subtitle = card.subtitle,
                metricBadge = metricBadge,
                accentColor = accent,
                actionLabel = primaryAction,
                secondaryActionLabel = secondaryAction,
            )
        }
    }
    val cardsById = remember(renderCards) { renderCards.associateBy { it.id } }
    de.faserf.designsystem.channels.SmartChannelRail(
        items = displayItems,
        enabled = enabled,
        startPad = startPad,
        endPad = TvLayout.SafeHorizontal,
        listState = rowState,
        modifier = modifier.horizontalFadingEdges(rowState, startFade = 48.dp, endFade = 36.dp),
        itemModifier = { index, item ->
            val card = cardsById[item.id]
            if (card != null) {
                bodyModifier(index, card).onFocusChanged { fs ->
                    if (fs.isFocused) {
                        val nextId = resolveSmartFeedFocus(activeCardId, card.id)
                        if (nextId != activeCardId) activeCardId = nextId
                    }
                }
            } else Modifier
        },
        leadingThumbnail = { item, size ->
            val card = cardsById[item.id]
            val url = card?.imageUrl.orEmpty()
            if (url.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(url)
                        .size(120, 120)
                        .crossfade(false)
                        .build(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size),
                )
            }
        },
        onItemClick = { item ->
            cardsById[item.id]?.let(onPrimaryClick)
        },
        onSecondaryAction = { item ->
            val card = cardsById[item.id] ?: return@SmartChannelRail
            val action = card.quickActions.getOrNull(1)
            if (action != null) onQuickAction(card, action)
            else onLongPressQr(card)
        },
    )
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
            .background(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.84f))
            .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(18.dp))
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
                containerColor = M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.27f),
                focusedContainerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.53f),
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
                        val scrimColor = M3Theme.colorScheme.scrim
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.horizontalGradient(listOf(scrimColor.copy(alpha = 0.91f), scrimColor.copy(alpha = 0.67f), scrimColor.copy(alpha = 0.27f))),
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CarouselDotsAndProgress(
                                    count = allCount,
                                    activeIndex = activeIndex,
                                    highlighted = showProgress,
                                    visible = allCount > 1,
                                    accentColor = curAccent,
                                    progressProvider = if (showProgress) progressProvider else null,
                                )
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
                            containerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.33f),
                            contentColor = M3Theme.colorScheme.onSurface,
                            focusedContainerColor = accent,
                            focusedContentColor = M3Theme.colorScheme.onPrimary,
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
        colors = ClickableSurfaceDefaults.colors(containerColor = if (isActive) M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.48f) else M3ExpressiveTokens.GlassFill, focusedContainerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.60f)),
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
