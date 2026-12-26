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
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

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
        val artwork = app.artwork
        if (artwork is android.graphics.drawable.BitmapDrawable && artwork.bitmap != null && !artwork.bitmap.isRecycled) {
            val imgBitmap = remember(app.packageName, artwork.bitmap) { artwork.bitmap.asImageBitmap() }
            androidx.compose.foundation.Image(
                bitmap = imgBitmap,
                contentDescription = app.name,
                contentScale = if (app.artworkIsBanner) ContentScale.Crop else ContentScale.Fit,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                modifier = if (app.artworkIsBanner) Modifier.fillMaxSize() else Modifier.size(44.dp).align(Alignment.Center),
            )
        } else if (artwork != null) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val iconReq = remember(app.packageName, artwork, app.artworkIsBanner, ctx) {
                coil.request.ImageRequest.Builder(ctx)
                    .data(artwork)
                    .memoryCacheKey("app_art:${app.packageName}:${app.artworkIsBanner}")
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
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    app.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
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
            onFocusChanged = { focused = it },
            enabled = enabled,
            focusedScale = focusedScale,
            focusedBorderColor = Color.White,
            focusedBorderWidth = 2.5.dp,
            focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
            focusedGlowElevation = 14.dp,
            modifier = modifier
                .width(tileWidth)
                .aspectRatio(16f / 9f),
            content = surfaceContent,
        )
        Box(modifier = Modifier.width(tileWidth).height(15.dp), contentAlignment = Alignment.Center) {
            if (labelAlpha > 0.01f) {
                Text(
                    app.name,
                    color = Color.White.copy(alpha = labelAlpha),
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
}

private val fallbackArtworkCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable>()
private val missingFallbackArtwork = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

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
        DeniedArtworkAuthorities.filterAllowed(
            listOfNotNull(
                item.artwork?.takeIf { it.isNotBlank() },
                item.fallbackArtwork?.takeIf { it.isNotBlank() && it != item.artwork },
            ),
        )
    }
    var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrNull(attempt)
    val ecoCfg = remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.configStore?.current
    }
    var focused by remember { mutableStateOf(false) }
    val cachedEnrich = remember(item.id, item.title) { ContinueEnrichmentCache.peek(item.title) }
    var seerrArtUrl by remember(item.id, item.title) { mutableStateOf(cachedEnrich?.artworkUrl) }
    var seerrArtFailed by remember(item.id, item.title) { mutableStateOf(false) }
    val displayUrl = activeUrl ?: seerrArtUrl?.takeIf { !seerrArtFailed }
    var ratings by remember(item.id, item.title) { mutableStateOf(cachedEnrich?.ratings) }
    // Focus-settled enrichment: zero network requests while scrolling horizontally!
    LaunchedEffect(focused, item.id, item.title, activeUrl == null, ecoCfg) {
        if (!focused || ecoCfg == null) return@LaunchedEffect
        val needsArt = activeUrl == null && seerrArtUrl == null && !seerrArtFailed
        val needsRatings = ratings == null
        if (!needsArt && !needsRatings) return@LaunchedEffect
        kotlinx.coroutines.delay(350L)
        val resolved = ContinueEnrichmentCache.resolveAfterFocusSettle(ecoCfg, item.title, needsArt, needsRatings)
        if (needsArt) {
            if (resolved.artworkUrl != null) seerrArtUrl = resolved.artworkUrl
            else if (resolved.attemptedArtwork) seerrArtFailed = true
        }
        if (resolved.ratings != null) ratings = resolved.ratings
    }
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        onFocusChanged = { f ->
            focused = f
            if (f && displayUrl != null && displayUrl.startsWith("http")) {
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
                        overview = listOf(item.subtitle, item.continuityHint).filter { it.isNotBlank() }.joinToString(" · "),
                        backdropUrl = displayUrl,
                        recommendedFor = "YOU",
                        mediaType = "cw",
                    ),
                )
            }
        },
        enabled = enabled,
        focusedScale = focusedScale,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 2.5.dp,
        focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
        focusedGlowElevation = 14.dp,
        modifier = modifier
            .width(cardWidth)
            .aspectRatio(16f / 9f),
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
                        val denied = DeniedArtworkAuthorities.recordDeniedIfPermissionError(activeUrl, t) { auth ->
                            FaserfLogger.d("ContinueCard", "Skipped non-exported artwork provider '$auth'")
                        }
                        if (!denied && !DeniedArtworkAuthorities.isPermissionDenial(t)) {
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
        val badgeSpec = ecoCfg?.jellyfinLibraryBadgeMappings ?: de.faserf.common.JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC
        val sourceLabel = remember(item.packageName, item.intentUri, item.libraryName, item.sourceKind, badgeSpec) {
            val uriStr = item.intentUri
            val isOwnPkg = item.packageName == context.packageName
            when {
                item.sourceKind == "cinema" || uriStr.startsWith("faserf-app://cinema") || (isOwnPkg && item.libraryName.isNotBlank()) -> {
                    val uriLib = if (item.libraryName.isBlank() && uriStr.contains("lib=")) {
                        runCatching { android.net.Uri.parse(uriStr).getQueryParameter("lib").orEmpty() }.getOrDefault("")
                    } else item.libraryName
                    de.faserf.common.JellyfinLibraryBadgeMapper.resolveJellyfinBadge(uriLib, badgeSpec)
                }
                item.sourceKind == "video" || uriStr.startsWith("faserf-app://video") -> "Video"
                item.sourceKind == "music" || uriStr.startsWith("faserf-app://music") -> "Music"
                isOwnPkg -> de.faserf.common.JellyfinLibraryBadgeMapper.resolveJellyfinBadge(item.libraryName, badgeSpec)
                else -> app.flick.tv.apps.AndroidCatalogue.humanizePackageLabel(item.packageName)
            }
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.64f).background(
                Brush.verticalGradient(listOf(Color.Transparent, M3Theme.colorScheme.scrim.copy(alpha = 0.93f))),
            ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.65f))
                .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(sourceLabel, color = M3Theme.colorScheme.onSurface, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        ratings?.takeIf { it.hasAny }?.let { r ->
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.76f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val starScore = r.imdb.ifBlank { r.tmdb }
                if (starScore.isNotBlank()) {
                    Text("★ $starScore", color = Color(0xFFF5C518), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (r.rottenTomatoes.isNotBlank()) {
                    Text("🍅 ${r.rottenTomatoes}", color = M3ExpressiveTokens.AccentDanger, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                } else if (r.rtAudience.isNotBlank()) {
                    Text("🍿 ${r.rtAudience}", color = FaserfDarkColors.Warn, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (r.year.isNotBlank()) {
                    Text(r.year, color = M3Theme.colorScheme.onSurface, fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                if (r.qualityTag.isNotBlank()) {
                    Text(r.qualityTag, color = FaserfDarkColors.Info, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (item.continuityBadge.isNotBlank()) {
                de.faserf.designsystem.media.EpisodeContinuityBadge(
                    milestoneName = item.continuityMilestone,
                    label = item.continuityBadge,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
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
            Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (hasProgress) FaserfDarkColors.Info else M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.5.sp)
            if (hasProgress) {
                Box(
                    Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp)
                        .background(Color.White.copy(alpha = 0.24f), CircleShape),
                ) {
                    Box(
                        Modifier.fillMaxWidth(item.progress).fillMaxHeight()
                            .background(M3ExpressiveTokens.AccentPrimary, CircleShape),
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
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.GlassFill,
            focusedContainerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.53f),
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
                Text(card.badge, color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (card.qrUrl.isNotBlank()) {
                    Text(
                        "QR", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(accent.copy(alpha = 0.16f)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(card.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
