// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.news.GoogleNewsRssEngine
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.NewsTopic

internal const val NEWS_FILTER_FOR_YOU = "FOR_YOU"
internal const val NEWS_FILTER_ALL = "ALL"
internal const val NEWS_FILTER_SAVED = "SAVED"

/**
 * Multi-source Google News & Custom RSS section with personalized `For You` feed,
 * horizontal topic chips, inline `Interests` quick-tuner, Editorial Hero story card,
 * compact list cards, like, bookmark, share, and mute actions.
 */
@Composable
internal fun DiscoverNewsFeedSection(
    articles: List<NewsArticle>,
    bookmarkedArticles: List<NewsArticle>,
    topics: List<NewsTopic>,
    customQueries: List<String>,
    selectedFilter: String,
    isLoading: Boolean,
    german: Boolean,
    compact: Boolean,
    onSelectFilter: (String) -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleBookmark: (NewsArticle) -> Unit,
    onShareArticle: (NewsArticle) -> Unit,
    onMuteSource: (String) -> Unit,
    modifier: Modifier = Modifier,
    likedUrls: Set<String> = emptySet(),
    dislikedUrls: Set<String> = emptySet(),
    onToggleLike: ((NewsArticle) -> Unit)? = null,
    onToggleDislike: ((NewsArticle) -> Unit)? = null,
    onOpenInterests: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val bookmarkedUrls = remember(bookmarkedArticles) { bookmarkedArticles.map { it.url }.toSet() }
    val filtered = remember(articles, bookmarkedArticles, selectedFilter) {
        when (selectedFilter) {
            NEWS_FILTER_FOR_YOU, NEWS_FILTER_ALL -> articles
            NEWS_FILTER_SAVED -> bookmarkedArticles
            else -> articles.filter { it.topicId.equals(selectedFilter, ignoreCase = true) }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.Newspaper, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            Text(
                text = if (german) "Google News & Feeds" else "Google News & Feeds",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            if (isLoading) {
                Text(
                    text = if (german) "· Aktualisiere…" else "· Updating…",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = selectedFilter == NEWS_FILTER_FOR_YOU,
                onClick = { onSelectFilter(NEWS_FILTER_FOR_YOU) },
                label = { Text(if (german) "Für dich" else "For You") },
            )
            FilterChip(
                selected = selectedFilter == NEWS_FILTER_ALL,
                onClick = { onSelectFilter(NEWS_FILTER_ALL) },
                label = { Text(if (german) "Alle" else "All") },
            )
            topics.forEach { t ->
                FilterChip(
                    selected = selectedFilter == t.id,
                    onClick = { onSelectFilter(t.id) },
                    label = { Text(t.displayLabel(german)) },
                )
            }
            customQueries.forEach { q ->
                val fid = "QUERY:${q.lowercase()}"
                FilterChip(
                    selected = selectedFilter.equals(fid, true),
                    onClick = { onSelectFilter(fid) },
                    label = { Text(q, maxLines = 1) },
                )
            }
            if (bookmarkedArticles.isNotEmpty()) {
                FilterChip(
                    selected = selectedFilter == NEWS_FILTER_SAVED,
                    onClick = { onSelectFilter(NEWS_FILTER_SAVED) },
                    label = { Text(if (german) "Gespeichert (${bookmarkedArticles.size})" else "Saved (${bookmarkedArticles.size})") },
                )
            }
            if (onOpenInterests != null) {
                AssistChip(
                    onClick = onOpenInterests,
                    leadingIcon = { Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (german) "Interessen" else "Interests") },
                )
            }
        }

        if (filtered.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (isLoading) {
                        if (german) "Nachrichten werden geladen…" else "Loading news…"
                    } else if (german) "Keine Artikel für diesen Filter verfügbar." else "No stories available for this filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            return@Column
        }

        val hero = filtered.first()
        NewsHeroCard(
            article = hero,
            isBookmarked = hero.url in bookmarkedUrls,
            isLiked = hero.url in likedUrls,
            isDisliked = hero.url in dislikedUrls,
            german = german,
            onOpen = { onOpenArticle(hero) },
            onToggleLike = onToggleLike?.let { cb -> { cb(hero) } },
            onToggleDislike = onToggleDislike?.let { cb -> { cb(hero) } },
            onToggleBookmark = { onToggleBookmark(hero) },
            onShare = { onShareArticle(hero) },
            onMute = { onMuteSource(hero.sourceName) },
        )

        filtered.drop(1).take(if (compact) 6 else 10).forEach { art ->
            NewsCompactCard(
                article = art,
                isBookmarked = art.url in bookmarkedUrls,
                isLiked = art.url in likedUrls,
                isDisliked = art.url in dislikedUrls,
                german = german,
                onOpen = { onOpenArticle(art) },
                onToggleLike = onToggleLike?.let { cb -> { cb(art) } },
                onToggleDislike = onToggleDislike?.let { cb -> { cb(art) } },
                onToggleBookmark = { onToggleBookmark(art) },
                onShare = { onShareArticle(art) },
                onMute = { onMuteSource(art.sourceName) },
            )
        }
    }
}

@Composable
private fun NewsHeroCard(
    article: NewsArticle,
    isBookmarked: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    german: Boolean,
    onOpen: () -> Unit,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onMute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val relTime = remember(article.publishedAtMs, german) { GoogleNewsRssEngine.formatRelativeTime(article.publishedAtMs, german) }
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, if (article.isBreaking) cs.error.copy(alpha = 0.4f) else cs.outlineVariant.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (article.imageUrl.isNotBlank()) {
                val req = remember(article.imageUrl) { ImageRequest.Builder(ctx).data(article.imageUrl).size(768, 384).crossfade(true).build() }
                AsyncImage(
                    model = req,
                    contentDescription = article.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(168.dp).background(cs.surfaceContainerLowest),
                )
            }
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (article.isBreaking) {
                        Surface(shape = RoundedCornerShape(999.dp), color = cs.errorContainer) {
                            Text(
                                text = if (german) "EILMELDUNG" else "BREAKING",
                                color = cs.onErrorContainer,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = listOf(article.sourceName, relTime).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(article.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (article.summary.isNotBlank()) {
                    Text(article.summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                NewsActionRow(isBookmarked, isLiked, isDisliked, german, onToggleLike, onToggleDislike, onToggleBookmark, onShare, onMute)
            }
        }
    }
}

@Composable
private fun NewsCompactCard(
    article: NewsArticle,
    isBookmarked: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    german: Boolean,
    onOpen: () -> Unit,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onMute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val relTime = remember(article.publishedAtMs, german) { GoogleNewsRssEngine.formatRelativeTime(article.publishedAtMs, german) }
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.22f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = listOf(article.sourceName, relTime).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(article.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (article.imageUrl.isNotBlank()) {
                    val req = remember(article.imageUrl) { ImageRequest.Builder(ctx).data(article.imageUrl).size(240, 240).crossfade(true).build() }
                    Box(modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerLowest)) {
                        AsyncImage(model = req, contentDescription = article.title, contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp))
                    }
                }
            }
            NewsActionRow(isBookmarked, isLiked, isDisliked, german, onToggleLike, onToggleDislike, onToggleBookmark, onShare, onMute)
        }
    }
}

@Composable
private fun NewsActionRow(
    isBookmarked: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    german: Boolean,
    onToggleLike: (() -> Unit)?,
    onToggleDislike: (() -> Unit)?,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onMute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (onToggleLike != null) {
            IconButton(onClick = onToggleLike, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (isLiked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                    contentDescription = if (german) "Mehr davon" else "More like this",
                    tint = if (isLiked) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        if (onToggleDislike != null) {
            IconButton(onClick = onToggleDislike, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (isDisliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                    contentDescription = if (german) "Weniger davon" else "Less like this",
                    tint = if (isDisliked) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        IconButton(onClick = onToggleBookmark, modifier = Modifier.size(34.dp)) {
            Icon(
                if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                contentDescription = if (german) "Merken" else "Bookmark",
                tint = if (isBookmarked) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onShare, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.Share, contentDescription = if (german) "Teilen" else "Share", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onMute, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.VisibilityOff, contentDescription = if (german) "Quelle ausblenden" else "Hide source", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
