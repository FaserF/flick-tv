// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.Coil
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

/**
 * Next-gen Cinematic Full-Bleed Editorial Hero Stage (248.dp default):
 * - Clearlogo title art (fallback bold editorial display typography)
 * - Subtle ambient Ken Burns backdrop zoom + neighbor slide Coil prefetch
 * - Unified library/plugin badge via centralized `JellyfinLibraryBadgeResolver`
 * - Single focusable TV Surface: D-Pad LEFT/RIGHT switches slides, OK opens Play/Details
 */
@Composable
fun HeroCarouselRow(
    items: List<SeerrWallpaperItem>,
    activeIndex: Int,
    direction: Int,
    enabled: Boolean,
    cardHeight: Dp = 248.dp,
    onStep: (Int) -> Unit,
    onOpenDetail: (SeerrWallpaperItem) -> Unit,
    onHeroFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val safeIndex = ((activeIndex % items.size) + items.size) % items.size
    val activeItem = items[safeIndex]
    val context = LocalContext.current
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsState()
    val badgeSpec = ecoCfg.jellyfinLibraryBadgeMappings
    var isFocused by remember { mutableStateOf(false) }

    // Zero-jank prefetch of adjacent slides into Coil memory/disk cache.
    LaunchedEffect(safeIndex, items) {
        if (items.size <= 1) return@LaunchedEffect
        val loader = Coil.imageLoader(context)
        listOf((safeIndex + 1) % items.size, (safeIndex - 1 + items.size) % items.size).distinct().forEach { idx ->
            val url = items[idx].backdropUrl
            if (url.isNotBlank()) {
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(1280, 560)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build(),
                )
            }
        }
    }

    val focusScale by animateFloatAsState(
        targetValue = if (isFocused) 1.012f else 1.0f,
        animationSpec = tween(180),
        label = "heroStageScale",
    )
    val kenBurns = rememberInfiniteTransition(label = "heroKenBurns")
    val ambientZoom by kenBurns.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.045f,
        animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "heroAmbientZoom",
    )
    val accent = heroSourceAccent(activeItem.source)
    val scrimColor = M3Theme.colorScheme.scrim
    val horizontalScrim = remember(scrimColor) {
        Brush.horizontalGradient(
            0.0f to scrimColor.copy(alpha = 0.95f),
            0.46f to scrimColor.copy(alpha = 0.76f),
            0.80f to scrimColor.copy(alpha = 0.27f),
            1.0f to scrimColor.copy(alpha = 0.12f),
        )
    }
    val verticalScrim = remember(scrimColor) {
        Brush.verticalGradient(
            0.0f to scrimColor.copy(alpha = 0.16f),
            0.50f to scrimColor.copy(alpha = 0.09f),
            1.0f to scrimColor.copy(alpha = 0.91f),
        )
    }
    val slideSign = if (direction < 0) -1 else 1
    val shape = RoundedCornerShape(22.dp)
    val borderColor = if (isFocused) Color.White.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.14f)

    Surface(
        onClick = {
            if (activeItem.source.equals("ambient", true)) onStep(1) else onOpenDetail(activeItem)
        },
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3Theme.colorScheme.surfaceContainerLowest, focusedContainerColor = M3Theme.colorScheme.surfaceContainerLowest),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
            .let { m -> if (focusScale > 1.001f) m.graphicsLayer { scaleX = focusScale; scaleY = focusScale } else m }
            .clip(shape)
            .border(BorderStroke(if (isFocused) 2.dp else 1.dp, borderColor), shape)
            .onFocusChanged { fs ->
                val focused = fs.isFocused || fs.hasFocus
                isFocused = focused
                onHeroFocusChanged(focused)
            }
            .onPreviewKeyEvent { ev ->
                if (!enabled || ev.type != KeyEventType.KeyDown || items.size <= 1) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
                    -> { onStep(-1); true }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                    android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                    android.view.KeyEvent.KEYCODE_CHANNEL_UP,
                    -> { onStep(1); true }
                    else -> false
                }
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = activeItem,
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInHorizontally(tween(260)) { slideSign * (it / 22) }) togetherWith
                        (fadeOut(tween(200)) + slideOutHorizontally(tween(200)) { -slideSign * (it / 22) })
                },
                contentKey = { "${it.id}:${it.backdropUrl}" },
                label = "HeroStageTransition",
                modifier = Modifier.fillMaxSize(),
            ) { current ->
                val req = remember(current.backdropUrl, context) {
                    ImageRequest.Builder(context)
                        .data(current.backdropUrl)
                        .size(1280, 560)
                        .crossfade(false)
                        .allowHardware(true)
                        .allowRgb565(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                }
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = req,
                        contentDescription = current.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { scaleX = ambientZoom; scaleY = ambientZoom },
                    )
                    Box(
                        Modifier.fillMaxSize().drawBehind {
                            drawRect(horizontalScrim)
                            drawRect(verticalScrim)
                        },
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.widthIn(max = 680.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HeroSourcePill(
                                    label = heroSourceBadgeLabel(current, badgeSpec),
                                    accent = heroSourceAccent(current.source),
                                    isAi = current.source.equals("streamhub", true) || current.source.equals("ai", true),
                                )
                                if (current.rating.isNotBlank()) {
                                    HeroChip("★ ${current.rating}", Color(0xF0F5C518), Color.Black)
                                }
                                if (current.year.isNotBlank()) {
                                    HeroChip(current.year, M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.60f), M3Theme.colorScheme.onSurface)
                                }
                                current.genres.take(3).forEach { g ->
                                    HeroChip(g, M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.40f), M3Theme.colorScheme.onSurface)
                                }
                            }
                            if (current.logoUrl.isNotBlank()) {
                                AsyncImage(
                                    model = current.logoUrl,
                                    contentDescription = current.title,
                                    contentScale = ContentScale.Fit,
                                    alignment = Alignment.CenterStart,
                                    modifier = Modifier.heightIn(max = 58.dp).widthIn(max = 360.dp),
                                )
                            } else {
                                Text(
                                    text = current.title,
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val bodyText = current.reason.ifBlank { current.overview }
                            if (bodyText.isNotBlank()) {
                                Text(
                                    text = bodyText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.87f),
                                    maxLines = 2,
                                    lineHeight = 19.sp,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.height(34.dp))
                    }
                }
            }

            // Bottom telemetry + slide indicators
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 28.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (items.size > 1) {
                    Text(
                        text = "${safeIndex + 1} / ${items.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.80f),
                        fontWeight = FontWeight.SemiBold,
                    )
                    CarouselDotsAndProgress(
                        count = items.size,
                        activeIndex = safeIndex,
                        highlighted = isFocused,
                        visible = true,
                        accentColor = accent,
                    )
                }
            }

            // Non-focusable visual cue bar + primary CTA
            val isLocal = activeItem.jellyfinItemId.isNotBlank() ||
                activeItem.source.equals("jellyfin", true) ||
                activeItem.source.equals("local", true)
            val primaryLabel = when {
                activeItem.source.equals("ambient", true) -> "Next"
                isLocal -> "Play · Details"
                else -> "Details"
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 28.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (items.size > 1) {
                    HeroChevronIndicator(left = true, enabled = enabled, onClick = { onStep(-1) })
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isFocused) accent else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.72f))
                        .border(0.8.dp, if (isFocused) accent else Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (isFocused) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.onSurface,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isFocused) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (items.size > 1) {
                    HeroChevronIndicator(left = false, enabled = enabled, onClick = { onStep(1) })
                }
            }
            if (isFocused) {
                Spacer(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(accent.copy(alpha = 0.9f)),
                )
            }
        }
    }
}

@Composable
private fun HeroSourcePill(label: String, accent: Color, isAi: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.22f))
            .border(0.8.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isAi) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = accent, modifier = Modifier.size(11.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun HeroChip(label: String, bg: Color, fg: Color) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun HeroChevronIndicator(
    left: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.53f))
            .border(0.6.dp, Color.White.copy(alpha = 0.20f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
            contentDescription = if (left) "Previous" else "Next",
            tint = M3Theme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

internal fun heroSourceBadgeLabel(
    item: SeerrWallpaperItem,
    badgeMappingSpec: String = JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
): String = HeroCarouselPluginBridge.resolveSourceBadge(item, badgeMappingSpec).uppercase()

@Composable
private fun heroSourceAccent(source: String): Color = when (source.lowercase()) {
    "streamhub", "ai" -> M3Theme.colorScheme.primary
    "jellyfin", "local" -> Color(0xFFA78BFA)
    "seerr" -> Color(0xFF34D399)
    else -> M3ExpressiveTokens.AccentPrimary
}
