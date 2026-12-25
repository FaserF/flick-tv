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
import androidx.compose.foundation.focusable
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

/**
 * First-class focusable TV Hero Carousel row displaying AI / Jellyfin / Seerr
 * recommendations (with ambient wallpapers as fallback).
 *
 * - D-Pad Left / Right immediately steps items with wrap-around (no focus delay).
 * - OK / Center opens detail / play / request (or advances ambient slides).
 * - D-Pad Up / Down propagates naturally to adjacent rows / header / gutter.
 */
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
    var isFocused by remember { mutableStateOf(false) }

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
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Color(0xFF0A101E))
            .border(BorderStroke(borderWidth, borderColor), shape)
            .onFocusChanged { fs ->
                isFocused = fs.isFocused
                onHeroFocusChanged(fs.isFocused)
            }
            .onPreviewKeyEvent { ev ->
                if (!enabled || !isFocused || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> {
                        if (items.size > 1) {
                            onStep(-1)
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionRight -> {
                        if (items.size > 1) {
                            onStep(1)
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        onOpenDetail(activeItem)
                        true
                    }
                    else -> when (ev.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_BUTTON_A,
                        android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
                        -> {
                            onOpenDetail(activeItem)
                            true
                        }
                        else -> false
                    }
                }
            }
            .clickable(enabled = enabled) { onOpenDetail(activeItem) }
            .focusable(enabled = enabled),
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
                                label = heroSourceBadgeLabel(current),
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
                            color = Color.White,
                            fontSize = 24.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val bodyText = current.reason.ifBlank { current.overview }
                        if (bodyText.isNotBlank()) {
                            Text(
                                text = bodyText,
                                color = Color(0xD8CBD5E1),
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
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
                                HeroChevronButton(
                                    left = true,
                                    highlighted = isFocused,
                                    onClick = { onStep(-1) },
                                )
                                CarouselDotsAndProgress(
                                    count = items.size,
                                    activeIndex = safeIndex,
                                    highlighted = isFocused || true,
                                    visible = true,
                                    accentColor = accent,
                                )
                                HeroChevronButton(
                                    left = false,
                                    highlighted = isFocused,
                                    onClick = { onStep(1) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isFocused) accent else Color(0x700F172A),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isFocused) accent else Color.White.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = if (isFocused) Color(0xFF070C18) else Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (current.source.equals("ambient", true)) "OK · Next" else "OK · Details",
                                color = if (isFocused) Color(0xFF070C18) else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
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
        Text(label, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun HeroChip(label: String, bg: Color, fg: Color) {
    Text(
        text = label,
        color = fg,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun HeroChevronButton(left: Boolean, highlighted: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(if (highlighted) Color(0xCCFFFFFF) else Color(0x550F172A))
            .border(0.8.dp, if (highlighted) Color.White else Color.White.copy(alpha = 0.2f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
            contentDescription = if (left) "Previous" else "Next",
            tint = if (highlighted) Color(0xFF070C18) else Color.White,
            modifier = Modifier.size(17.dp),
        )
    }
}

internal fun heroSourceBadgeLabel(item: SeerrWallpaperItem): String = when (item.source.lowercase()) {
    "streamhub", "ai" -> "AI PICK"
    "jellyfin", "local" -> "JELLYFIN"
    "seerr" -> "SEERR"
    "ambient" -> "4K AMBIENT"
    else -> "FOR ${item.recommendedFor.uppercase().ifBlank { "YOU" }}"
}

private fun heroSourceAccent(source: String): Color = when (source.lowercase()) {
    "streamhub", "ai" -> Color(0xFF7DD3FC)
    "jellyfin", "local" -> Color(0xFFA78BFA)
    "seerr" -> Color(0xFF34D399)
    else -> M3ExpressiveTokens.AccentPrimary
}
