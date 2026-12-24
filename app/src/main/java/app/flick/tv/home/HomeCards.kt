package app.flick.tv.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.theme.TvLayout
import coil.compose.AsyncImage
import de.faserf.common.FaserfLogger
import de.faserf.common.SmartFeedCard

@Composable
internal fun AppCard(
    app: AppEntry,
    compact: Boolean,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
    enabled: Boolean = true,
    tileWidth: Dp = TvLayout.appTileWidth(compact),
    focusedScale: Float = 1.06f,
    showFocusedLabel: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    var focused by remember { mutableStateOf(false) }
    val surfaceContent: @Composable BoxScope.() -> Unit = {
        if (app.artwork != null) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val iconReq = remember(app.packageName, app.artwork, app.artworkIsBanner, ctx) {
                coil.request.ImageRequest.Builder(ctx)
                    .data(app.artwork)
                    .size(if (app.artworkIsBanner) 360 else 112, if (app.artworkIsBanner) 202 else 112)
                    .crossfade(false)
                    .allowHardware(true)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = iconReq,
                contentDescription = app.name,
                contentScale = if (app.artworkIsBanner) ContentScale.Crop else ContentScale.Fit,
                modifier = if (app.artworkIsBanner) Modifier.fillMaxSize() else Modifier.size(44.dp).align(Alignment.Center),
            )
        } else {
            Text(
                app.name,
                modifier = Modifier.align(Alignment.Center).padding(12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (moving) Icon(Icons.Default.SwapHoriz, "Moving ${app.name}", Modifier.align(Alignment.BottomCenter).padding(6.dp))
    }

    val labelAlpha by animateFloatAsState(
        targetValue = if (showFocusedLabel && focused) 1f else 0f,
        animationSpec = tween(140),
        label = "appCardLabelAlpha",
    )
    // Single stable Column tree so FocusTargetNode never unmounts on row change.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        TvFocusSurface(
            onClick = onClick,
            onLongClick = onLongClick,
            enabled = enabled,
            focusedScale = focusedScale,
            focusedBorderColor = Color.White,
            focusedBorderWidth = 2.5.dp,
            focusedGlowColor = Color(0x6638BDF8),
            focusedGlowElevation = 14.dp,
            modifier = modifier
                .width(tileWidth)
                .aspectRatio(16f / 9f)
                .onFocusChanged { focused = it.isFocused },
            content = surfaceContent,
        )
        Box(modifier = Modifier.width(tileWidth).height(15.dp).graphicsLayer { alpha = labelAlpha }, contentAlignment = Alignment.Center) {
            Text(
                app.name,
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

private val fallbackArtworkCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable>()
private val missingFallbackArtwork = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

private val deniedArtworkAuthorities: MutableSet<String> =
    java.util.concurrent.ConcurrentHashMap.newKeySet()

@Composable
internal fun ContinueCard(
    item: ContinueItem,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cardWidth: Dp = 184.dp,
    focusedScale: Float = 1.06f,
    onFocused: (de.faserf.common.SeerrWallpaperItem) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val candidates = remember(item.id, item.artwork, item.fallbackArtwork) {
        listOfNotNull(
            item.artwork?.takeIf { it.isNotBlank() },
            item.fallbackArtwork?.takeIf { it.isNotBlank() && it != item.artwork },
        ).filter { raw ->
            if (!raw.startsWith("content://")) true
            else {
                val auth = runCatching { android.net.Uri.parse(raw).authority }.getOrNull()
                auth == null || auth !in deniedArtworkAuthorities
            }
        }
    }
    var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrNull(attempt)
    val ecoCfg = remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.configStore?.current
    }
    var seerrArtUrl by remember(item.id, item.title) { mutableStateOf<String?>(null) }
    var seerrArtFailed by remember(item.id, item.title) { mutableStateOf(false) }
    LaunchedEffect(item.id, item.title, activeUrl == null, ecoCfg) {
        if (activeUrl == null && ecoCfg != null && seerrArtUrl == null && !seerrArtFailed) {
            val found = de.faserf.common.SeerrWallpaperEngine.resolveArtworkUrl(ecoCfg, item.title)
            if (found != null) seerrArtUrl = found else seerrArtFailed = true
        }
    }
    val displayUrl = activeUrl ?: seerrArtUrl?.takeIf { !seerrArtFailed }
    var ratings by remember(item.id, item.title) { mutableStateOf<de.faserf.common.MediaRatings?>(null) }
    LaunchedEffect(
        item.id,
        item.title,
        ecoCfg?.jellyfinUrl,
        ecoCfg?.seerrUrl,
        ecoCfg?.omdbApiKey,
        ecoCfg?.mdblistApiKey,
    ) {
        val cfg = ecoCfg ?: return@LaunchedEffect
        val hasAnySource = (cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()) ||
            (cfg.seerrUrl.isNotBlank() && cfg.seerrApiKey.isNotBlank()) ||
            cfg.omdbApiKey.isNotBlank() ||
            cfg.mdblistApiKey.isNotBlank()
        if (hasAnySource) {
            ratings = de.faserf.common.MediaRatingsEngine.resolveRatings(cfg, item.title)
        }
    }
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        focusedScale = focusedScale,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 2.5.dp,
        focusedGlowColor = Color(0x6638BDF8),
        focusedGlowElevation = 14.dp,
        modifier = modifier
            .width(cardWidth)
            .aspectRatio(16f / 9f)
            .onFocusChanged { f ->
                if (f.isFocused && displayUrl != null && displayUrl.startsWith("http")) {
                    val r = ratings
                    onFocused(
                        de.faserf.common.SeerrWallpaperItem(
                            id = "cw_${item.id}",
                            title = de.faserf.common.SeerrWallpaperEngine.cleanMediaTitle(item.title),
                            year = r?.year.orEmpty(),
                            rating = r?.imdb.orEmpty().ifBlank { r?.tmdb.orEmpty() },
                            genres = listOfNotNull(
                                r?.rottenTomatoes?.takeIf { it.isNotBlank() }?.let { "🍅 $it" },
                                r?.qualityTag?.takeIf { it.isNotBlank() },
                            ),
                            overview = item.subtitle,
                            backdropUrl = displayUrl,
                            recommendedFor = "YOU",
                            mediaType = "cw",
                        ),
                    )
                }
            },
    ) {
        val fallbackArtworkState = remember(item.packageName, displayUrl == null) {
            mutableStateOf<Pair<android.graphics.drawable.Drawable?, android.graphics.drawable.Drawable?>?>(null)
        }
        val fallbackArtwork = fallbackArtworkState.value
        LaunchedEffect(item.packageName, displayUrl == null) {
            if (displayUrl != null || item.packageName.isBlank()) {
                fallbackArtworkState.value = null
                return@LaunchedEffect
            }
            val bannerKey = "b:${item.packageName}"
            val iconKey = "i:${item.packageName}"
            val cachedBanner = fallbackArtworkCache[bannerKey]
            val cachedIcon = fallbackArtworkCache[iconKey]
            if (cachedBanner != null || cachedIcon != null || (bannerKey in missingFallbackArtwork && iconKey in missingFallbackArtwork)) {
                fallbackArtworkState.value = cachedBanner to cachedIcon
                return@LaunchedEffect
            }
            fallbackArtworkState.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val pm = context.packageManager
                val b = cachedBanner ?: if (bannerKey in missingFallbackArtwork) null else runCatching { pm.getApplicationBanner(item.packageName) }.getOrNull()?.also { fallbackArtworkCache[bannerKey] = it } ?: run { missingFallbackArtwork.add(bannerKey); null }
                val ic = cachedIcon ?: if (b != null || iconKey in missingFallbackArtwork) null else runCatching { pm.getApplicationIcon(item.packageName) }.getOrNull()?.also { fallbackArtworkCache[iconKey] = it } ?: run { missingFallbackArtwork.add(iconKey); null }
                b to ic
            }
        }
        if (displayUrl != null) {
            val cardReq = remember(displayUrl, context) {
                coil.request.ImageRequest.Builder(context)
                    .data(displayUrl)
                    .size(360, 202)
                    .allowHardware(true)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = cardReq,
                contentDescription = item.title,
                onError = { err ->
                    if (activeUrl != null) {
                        val t = err.result.throwable
                        val isPerm = t is SecurityException || t.message?.contains("Permission Denial", ignoreCase = true) == true
                        if (isPerm && activeUrl.startsWith("content://")) {
                            runCatching { android.net.Uri.parse(activeUrl).authority }
                                .getOrNull()
                                ?.let { auth ->
                                    if (deniedArtworkAuthorities.add(auth)) {
                                        FaserfLogger.d("ContinueCard", "Skipped non-exported artwork provider '$auth'")
                                    }
                                }
                        } else {
                            FaserfLogger.d("ContinueCard", "Artwork failed title='${item.title}': ${t.message}")
                        }
                        attempt++
                    } else {
                        seerrArtFailed = true
                    }
                },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val style = remember(item.packageName, item.title) {
                ContinueFallbackStyles.forItem(item.packageName, item.title)
            }
            Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(style.baseStart, style.baseEnd))),
            ) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.radialGradient(
                            colors = listOf(style.glowColor.copy(alpha = 0.48f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(392f * style.glowCenterX, 220f * style.glowCenterY),
                            radius = 280f,
                        ),
                    ),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (style.variant % 3 == 0) 2.dp else 1.5.dp)
                        .align(Alignment.TopStart)
                        .background(
                            Brush.horizontalGradient(
                                if (style.variant % 2 == 0) listOf(style.accentColor.copy(alpha = 0.45f), Color.Transparent)
                                else listOf(Color.Transparent, style.accentColor.copy(alpha = 0.45f)),
                            ),
                        ),
                )
                val appBanner = fallbackArtwork?.first
                val appIcon = fallbackArtwork?.second
                when {
                    appBanner != null -> AsyncImage(
                        model = appBanner,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alpha = 0.82f,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 10.dp)
                            .size(96.dp, 54.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    appIcon != null -> AsyncImage(
                        model = appIcon,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alpha = 0.82f,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 12.dp)
                            .size(62.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                }
            }
        }
        val sourceLabel = remember(item.packageName) {
            app.flick.tv.apps.AndroidCatalogue.humanizePackageLabel(item.packageName)
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.64f).background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xEC020617))),
            ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xA6020617))
                .border(0.5.dp, Color(0x40FFFFFF), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(sourceLabel, color = Color(0xFFF1F5F9), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        ratings?.takeIf { it.hasAny }?.let { r ->
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xC2020617))
                    .border(0.5.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val starScore = r.imdb.ifBlank { r.tmdb }
                if (starScore.isNotBlank()) {
                    Text("★ $starScore", color = Color(0xFFF5C518), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (r.rottenTomatoes.isNotBlank()) {
                    Text("🍅 ${r.rottenTomatoes}", color = Color(0xFFFB7185), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                } else if (r.rtAudience.isNotBlank()) {
                    Text("🍿 ${r.rtAudience}", color = Color(0xFFFBBF24), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (r.year.isNotBlank()) {
                    Text(r.year, color = Color(0xFFE2E8F0), fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                if (r.qualityTag.isNotBlank()) {
                    Text(r.qualityTag, color = Color(0xFF7DD3FC), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
            val hasProgress = item.progress.isFinite() && item.progress > 0.01f && item.progress < 1f
            val pct = if (hasProgress) (item.progress * 100f).toInt().coerceIn(1, 99) else 0
            val meta = buildString {
                if (hasProgress) append("$pct%")
                if (item.remainingMinutes > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${item.remainingMinutes} min left")
                }
                if (isEmpty() && item.subtitle.isNotBlank()) append(item.subtitle)
                if (isEmpty()) append("Up next")
            }
            Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (hasProgress) Color(0xFF7DD3FC) else Color(0xFFCBD5E1), fontSize = 10.5.sp)
            if (hasProgress) {
                Box(
                    Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp)
                        .background(Color.White.copy(alpha = 0.24f), CircleShape),
                ) {
                    Box(
                        Modifier.fillMaxWidth(item.progress).fillMaxHeight()
                            .background(Color(0xFF38BDF8), CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SmartFeedCardTile(
    card: SmartFeedCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = remember(card.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(Color(0xFF38BDF8))
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x520F172A),
            focusedContainerColor = Color(0x881E293B),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.30f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = modifier.size(236.dp, 82.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.badge,
                    color = accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                if (card.qrUrl.isNotBlank()) {
                    Text(
                        "QR",
                        color = accent,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(card.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle, color = Color(0xFFCBD5E1), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
