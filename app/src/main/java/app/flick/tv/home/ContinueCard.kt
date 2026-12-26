// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.flick.tv.apps.AndroidCatalogue
import app.flick.tv.apps.ContinueItem
import app.flick.tv.ui.components.TvFocusSurface
import coil.compose.AsyncImage
import de.faserf.cinemaproto.api.ContinueArtworkResolver
import de.faserf.common.FaserfLogger
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.TvChannelAspectRatio
import de.faserf.designsystem.channels.TvChannelDisplayRules
import de.faserf.designsystem.media.EpisodeContinuityBadge
import de.faserf.designsystem.tokens.FaserfDarkColors

private val fallbackArtworkCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable>()
private val missingFallbackArtwork = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

@Composable
internal fun ContinueCard(
    item: ContinueItem,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cardWidth: Dp = 184.dp,
    focusedScale: Float = 1.06f,
    aspectRatio: TvChannelAspectRatio = TvChannelAspectRatio.AUTO,
    channelTitle: String = "",
    channelPackage: String = "",
    showSourceBadge: Boolean = true,
    showItemTitle: Boolean = true,
    showProgress: Boolean = true,
    onFocused: (SeerrWallpaperItem) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedRatio = aspectRatio.resolvedRatio(
        sourceKind = item.sourceKind,
        isMusicChannel = channelTitle.contains("music", ignoreCase = true),
    )
    val effectiveWidth = when {
        resolvedRatio < 0.8f -> (cardWidth * 0.72f).coerceAtLeast(112.dp)
        resolvedRatio == 1f -> (cardWidth * 0.82f).coerceAtLeast(124.dp)
        else -> cardWidth
    }
    val (preferredArt, secondaryArt) = remember(item.id, item.artwork, item.posterArtwork, item.fallbackArtwork, aspectRatio) {
        if (aspectRatio.prefersPoster() && !item.posterArtwork.isNullOrBlank()) {
            ContinueArtworkResolver.pickForAspectRatio(
                posterUrl = item.posterArtwork,
                landscapeUrl = item.artwork,
                preferPoster = true,
            )
        } else {
            item.artwork to (item.fallbackArtwork ?: item.posterArtwork)
        }
    }
    val candidates = remember(item.id, preferredArt, secondaryArt, item.fallbackArtwork) {
        DeniedArtworkAuthorities.filterAllowed(
            listOfNotNull(
                preferredArt?.takeIf { it.isNotBlank() },
                secondaryArt?.takeIf { it.isNotBlank() && it != preferredArt },
                item.fallbackArtwork?.takeIf { it.isNotBlank() && it != preferredArt && it != secondaryArt },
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
                    SeerrWallpaperItem(
                        id = "cw_${item.id}",
                        title = SeerrWallpaperEngine.cleanMediaTitle(item.title),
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
            .width(effectiveWidth)
            .aspectRatio(resolvedRatio),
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
            val reqW = if (resolvedRatio < 0.8f) 280 else 360
            val reqH = if (resolvedRatio < 0.8f) 420 else if (resolvedRatio == 1f) 320 else 202
            val cardReq = remember(displayUrl, reqW, reqH, context) {
                coil.request.ImageRequest.Builder(context)
                    .data(displayUrl)
                    .size(reqW, reqH)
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
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(style.baseStart, style.baseEnd)))) {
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
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp).size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    appIcon != null -> AsyncImage(
                        model = appIcon,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alpha = 0.82f,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 12.dp).size(62.dp).clip(RoundedCornerShape(12.dp)),
                    )
                }
            }
        }
        val badgeSpec = ecoCfg?.jellyfinLibraryBadgeMappings ?: JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC
        val sourceLabel = remember(item.packageName, item.intentUri, item.libraryName, item.sourceKind, badgeSpec) {
            val uriStr = item.intentUri
            val isOwnPkg = item.packageName == context.packageName
            when {
                item.sourceKind == "cinema" || uriStr.startsWith("faserf-app://cinema") || (isOwnPkg && item.libraryName.isNotBlank()) -> {
                    val uriLib = if (item.libraryName.isBlank() && uriStr.contains("lib=")) {
                        runCatching { android.net.Uri.parse(uriStr).getQueryParameter("lib").orEmpty() }.getOrDefault("")
                    } else item.libraryName
                    JellyfinLibraryBadgeMapper.resolveJellyfinBadge(uriLib, badgeSpec)
                }
                item.sourceKind == "video" || uriStr.startsWith("faserf-app://video") -> "Video"
                item.sourceKind == "music" || uriStr.startsWith("faserf-app://music") -> "Music"
                isOwnPkg -> JellyfinLibraryBadgeMapper.resolveJellyfinBadge(item.libraryName, badgeSpec)
                else -> AndroidCatalogue.resolveAppLabel(context, item.packageName)
            }
        }
        val renderSourceBadge = remember(sourceLabel, channelTitle, item.title, item.packageName, channelPackage, showSourceBadge) {
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = sourceLabel,
                channelTitle = channelTitle,
                itemTitle = item.title,
                itemPackage = item.packageName,
                channelPackage = channelPackage,
                showSourceBadge = showSourceBadge,
            )
        }
        if (showItemTitle || showProgress || item.continuityBadge.isNotBlank()) {
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(if (showItemTitle) 0.62f else 0.34f).background(
                    Brush.verticalGradient(listOf(Color.Transparent, M3Theme.colorScheme.scrim.copy(alpha = 0.90f))),
                ),
            )
        }
        if (renderSourceBadge) {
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
                if (starScore.isNotBlank()) Text("★ $starScore", color = Color(0xFFF5C518), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (r.rottenTomatoes.isNotBlank()) Text("🍅 ${r.rottenTomatoes}", color = M3ExpressiveTokens.AccentDanger, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                else if (r.rtAudience.isNotBlank()) Text("🍿 ${r.rtAudience}", color = FaserfDarkColors.Warn, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (r.year.isNotBlank()) Text(r.year, color = M3Theme.colorScheme.onSurface, fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                if (r.qualityTag.isNotBlank()) Text(r.qualityTag, color = FaserfDarkColors.Info, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (item.continuityBadge.isNotBlank()) {
                EpisodeContinuityBadge(
                    milestoneName = item.continuityMilestone,
                    label = item.continuityBadge,
                    compactOnCover = true,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
            if (showItemTitle) {
                Text(
                    item.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                val hasProgress = showProgress && item.progress.isFinite() && item.progress > 0.01f && item.progress < 1f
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
                Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (hasProgress) FaserfDarkColors.Info else M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.sp)
            }
            if (showProgress && item.progress.isFinite() && item.progress > 0.01f && item.progress < 1f) {
                Box(
                    Modifier.padding(top = 2.dp).fillMaxWidth().height(2.5.dp)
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
