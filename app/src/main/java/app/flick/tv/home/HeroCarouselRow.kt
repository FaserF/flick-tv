// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

/**
 * First-class focusable TV Hero Carousel row displaying AI / Jellyfin / Seerr
 * recommendations (with ambient wallpapers as fallback).
 *
 * Reachable 3-control bottom bar (`◀` | `▶ Play/Details` | `▶`):
 * - Entering the row focuses the primary Play/Details button first (`OK` opens directly).
 * - D-Pad Left/Right navigates smoothly between Prev (`◀`), Primary (`Play/Details`), and Next (`▶`).
 * - Hardware Media Next/Prev & Channel Up/Down keys step slides from any control.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HeroCarouselRow(
    items: List<SeerrWallpaperItem>,
    activeIndex: Int,
    direction: Int,
    enabled: Boolean,
    cardHeight: Dp = 186.dp,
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
    val primaryDetailRequester = remember { FocusRequester() }
    val prevRequester = remember { FocusRequester() }
    val nextRequester = remember { FocusRequester() }

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.015f else 1.0f,
        animationSpec = tween(160),
        label = "heroCardScale",
    )
    val borderColor = if (isFocused) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.14f)
    val borderWidth = if (isFocused) 2.dp else 1.dp
    val accent = remember(activeItem.source) { heroSourceAccent(activeItem.source) }

    val horizontalScrim = remember {
        Brush.horizontalGradient(
            0.0f to Color(0xEC070C18),
            0.52f to Color(0xB8070C18),
            0.85f to Color(0x40070C18),
            1.0f to Color(0x28070C18),
        )
    }
    val verticalScrim = remember {
        Brush.verticalGradient(
            0.0f to Color(0x24070C18),
            0.55f to Color(0x18070C18),
            1.0f to Color(0xD8070C18),
        )
    }
    val slideSign = if (direction < 0) -1 else 1
    val shape = RoundedCornerShape(20.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
            .let { m -> if (scale > 1.001f) m.graphicsLayer { scaleX = scale; scaleY = scale } else m }
            .clip(shape)
            .background(Color(0xFF0A101E))
            .border(BorderStroke(borderWidth, borderColor), shape)
            .onFocusChanged { fs ->
                isFocused = fs.hasFocus
                onHeroFocusChanged(fs.hasFocus)
            }
            .onPreviewKeyEvent { ev ->
                if (!enabled || !isFocused || ev.type != KeyEventType.KeyDown || items.size <= 1) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
                    -> { onStep(-1); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                    android.view.KeyEvent.KEYCODE_CHANNEL_UP,
                    -> { onStep(1); true }
                    else -> false
                }
            }
            .focusRestorer { primaryDetailRequester }
            .focusGroup(),
    ) {
        AnimatedContent(
            targetState = activeItem,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { slideSign * (it / 24) }) togetherWith
                    (fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -slideSign * (it / 24) })
            },
            contentKey = { "${it.id}:${it.backdropUrl}" },
            label = "HeroCarouselCardFade",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            val req = remember(current.backdropUrl, context) {
                ImageRequest.Builder(context)
                    .data(current.backdropUrl)
                    .size(960, 420)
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
                    modifier = Modifier.fillMaxSize(),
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
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 640.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                                HeroChip("★ ${current.rating}", Color(0xEEF5C518), Color(0xFF070C18))
                            }
                            if (current.year.isNotBlank()) {
                                HeroChip(current.year, Color(0x881E293B), Color.White)
                            }
                            current.genres.take(2).forEach { g ->
                                HeroChip(g, Color(0x660F172A), Color(0xFFE2E8F0))
                            }
                        }
                        Text(
                            text = current.title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val bodyText = current.reason.ifBlank { current.overview }
                        if (bodyText.isNotBlank()) {
                            Text(
                                text = bodyText,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xD8CBD5E1),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (items.size > 1) {
                                CarouselDotsAndProgress(
                                    count = items.size,
                                    activeIndex = safeIndex,
                                    highlighted = isFocused || true,
                                    visible = true,
                                    accentColor = accent,
                                )
                            }
                        }
                        // Controls stay outside AnimatedContent below for stable D-Pad focus.
                        Spacer(Modifier.height(34.dp))
                    }
                }
            }
        }
        // Stable, focus-preserving control bar (D-Pad Left/Right moves between Prev, Play/Details, Next).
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
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (items.size > 1) {
                HeroChevronButton(
                    left = true,
                    enabled = enabled,
                    modifier = Modifier.focusRequester(prevRequester),
                    onClick = { onStep(-1) },
                )
            }
            Surface(
                onClick = {
                    if (activeItem.source.equals("ambient", true)) onStep(1)
                    else onOpenDetail(activeItem)
                },
                enabled = enabled,
                modifier = Modifier.focusRequester(primaryDetailRequester),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color(0x880F172A),
                    contentColor = Color.White,
                    focusedContainerColor = accent,
                    focusedContentColor = Color(0xFF070C18),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            if (items.size > 1) {
                HeroChevronButton(
                    left = false,
                    enabled = enabled,
                    modifier = Modifier.focusRequester(nextRequester),
                    onClick = { onStep(1) },
                )
            }
        }
        if (isFocused) {
            Spacer(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(accent.copy(alpha = 0.85f)),
            )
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
            .padding(horizontal = 8.dp, vertical = 2.dp),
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
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun HeroChevronButton(
    left: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(32.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x660F172A),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF070C18),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                contentDescription = if (left) "Previous" else "Next",
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

internal fun heroSourceBadgeLabel(
    item: SeerrWallpaperItem,
    badgeMappingSpec: String = JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
): String = when {
    item.source.equals("streamhub", true) || item.source.equals("ai", true) -> "AI PICK"
    item.source.equals("jellyfin", true) || item.source.equals("local", true) || item.jellyfinItemId.isNotBlank() ->
        JellyfinLibraryBadgeMapper.resolveJellyfinBadge(item.libraryName, badgeMappingSpec).uppercase()
    item.source.equals("seerr", true) -> "SEERR"
    item.source.equals("ambient", true) -> "4K AMBIENT"
    else -> "FOR ${item.recommendedFor.uppercase().ifBlank { "YOU" }}"
}

private fun heroSourceAccent(source: String): Color = when (source.lowercase()) {
    "streamhub", "ai" -> Color(0xFF7DD3FC)
    "jellyfin", "local" -> Color(0xFFA78BFA)
    "seerr" -> Color(0xFF34D399)
    else -> M3ExpressiveTokens.AccentPrimary
}
