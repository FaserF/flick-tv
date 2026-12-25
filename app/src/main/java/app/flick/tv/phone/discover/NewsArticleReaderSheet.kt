// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.LauncherShapeTokens
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.news.ArticleReaderExtractor
import de.faserf.common.news.ArticleSummaryEngine
import de.faserf.common.news.ArticleSummaryResult
import de.faserf.common.news.ExtractedArticleContent
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.SummarySource
import kotlinx.coroutines.launch

/**
 * Full native Material 3 In-App News Reader sheet:
 * - Resolves redirects & extracts clean article text via [ArticleReaderExtractor]
 * - Font-size switcher (A- / A+), Bookmark, Share, Mute source
 * - On-demand 3-bullet AI TL;DR via OmniRoute (never called automatically)
 * - Clean browser fallback for paywalled or JS-only pages
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsArticleReaderSheet(
    article: NewsArticle,
    isBookmarked: Boolean,
    german: Boolean,
    ecoConfig: FaserfRuntimeConfig?,
    onToggleBookmark: () -> Unit,
    onMuteSource: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var content by remember(article.url) { mutableStateOf<ExtractedArticleContent?>(null) }
    var loading by remember(article.url) { mutableStateOf(true) }
    var fontScale by remember { mutableFloatStateOf(1.0f) }
    var aiResult by remember(article.url) {
        mutableStateOf(
            article.aiTldr.takeIf { it.isNotBlank() }?.let {
                ArticleSummaryResult(it, SummarySource.OMNIROUTE_AI)
            },
        )
    }
    var aiLoading by remember(article.url) { mutableStateOf(false) }

    val runSummary: () -> Unit = {
        scope.launch {
            aiLoading = true
            val paragraphs = content?.paragraphs.orEmpty()
            aiResult = ArticleSummaryEngine.summarize(
                cfg = ecoConfig,
                title = content?.title?.ifBlank { article.title } ?: article.title,
                paragraphs = paragraphs,
                fallbackSummary = article.summary,
                german = german,
            )
            aiLoading = false
        }
    }

    LaunchedEffect(article.url) {
        loading = true
        content = ArticleReaderExtractor.fetchAndExtract(
            articleUrl = article.url,
            fallbackTitle = article.title,
            fallbackSummary = article.summary,
            fallbackImage = article.imageUrl,
            fallbackSource = article.sourceName,
        )
        loading = false
    }

    val openInBrowser = {
        val target = content?.sourceUrl?.takeIf { it.startsWith("http") } ?: article.url
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure {
                Toast.makeText(
                    ctx,
                    if (german) "Kein Browser verfügbar" else "No browser available",
                    Toast.LENGTH_SHORT,
                ).show()
            }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = content?.siteName?.ifBlank { article.sourceName } ?: article.sourceName,
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { fontScale = (fontScale - 0.1f).coerceAtLeast(0.85f) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.TextDecrease, "Smaller text", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { fontScale = (fontScale + 0.1f).coerceAtMost(1.45f) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.TextIncrease, "Larger text", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            onToggleBookmark()
                            Toast.makeText(
                                ctx,
                                if (!isBookmarked) {
                                    if (german) "Artikel gespeichert" else "Article saved"
                                } else {
                                    if (german) "Aus Gespeichert entfernt" else "Removed from saved"
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, "Bookmark", tint = if (isBookmarked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                    IconButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, article.title)
                                putExtra(Intent.EXTRA_TEXT, "${article.title}\n${content?.sourceUrl ?: article.url}")
                            }
                            runCatching { ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        },
                        modifier = Modifier.size(36.dp),
                    ) { Icon(Icons.Rounded.Share, "Share", modifier = Modifier.size(18.dp)) }
                }
            }

            Text(
                text = content?.title?.ifBlank { article.title } ?: article.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = (22f * fontScale).sp, lineHeight = (29f * fontScale).sp),
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
            )

            val meta = listOfNotNull(
                content?.byline?.takeIf { it.isNotBlank() },
                content?.let { if (german) "${it.readingMinutes} Min. Lesezeit" else "${it.readingMinutes} min read" },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }

            val hero = content?.heroImageUrl?.ifBlank { article.imageUrl } ?: article.imageUrl
            if (hero.startsWith("http")) {
                val req = remember(hero) { ImageRequest.Builder(ctx).data(hero).crossfade(true).build() }
                AsyncImage(
                    model = req,
                    contentDescription = article.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHighest),
                )
            }

            // Always-available 3-tier TL;DR summary (OmniRoute -> Hermes -> Quick extract)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cs.primaryContainer.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                            Text(if (german) "KI-Kurzfassung (TL;DR)" else "AI Summary (TL;DR)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.primary)
                        }
                        val badgeLabel = when (aiResult?.source) {
                            SummarySource.OMNIROUTE_AI -> "AI · OmniRoute"
                            SummarySource.HERMES_AI -> "AI · Hermes"
                            SummarySource.EXTRACTIVE_LOCAL -> if (german) "Kurz-Extrakt" else "Quick extract"
                            else -> null
                        }
                        if (badgeLabel != null) {
                            Surface(shape = RoundedCornerShape(999.dp), color = cs.primary.copy(alpha = 0.14f)) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    when {
                        aiLoading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(if (german) "Zusammenfassung wird erstellt…" else "Generating summary…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        aiResult?.source == SummarySource.FAILED -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = aiResult?.errorMessage ?: if (german) "Zusammenfassung fehlgeschlagen." else "Summary failed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.error,
                            )
                            OutlinedButton(onClick = runSummary) {
                                Text(if (german) "Erneut versuchen" else "Retry")
                            }
                        }
                        !aiResult?.text.isNullOrBlank() -> Text(aiResult?.text.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                        else -> OutlinedButton(onClick = runSummary) {
                            Text(if (german) "In 3 Punkten zusammenfassen" else "Summarize in 3 bullets")
                        }
                    }
                }
            }

            if (loading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(
                        text = if (german) "  Artikel wird aufbereitet…" else "  Extracting article…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                val body = content
                if (body?.isFallbackOnly == true) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (german) "Dieser Artikel lässt sich nicht vollständig im Reader darstellen (z. B. Paywall oder dynamische Seite)." else "This article couldn't be fully extracted (paywall or dynamic page).",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                body?.paragraphs?.forEach { para ->
                    Text(
                        text = para,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = (16f * fontScale).sp, lineHeight = (25f * fontScale).sp),
                        color = cs.onSurface.copy(alpha = 0.92f),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { openInBrowser() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.OpenInBrowser, null, modifier = Modifier.size(18.dp))
                    Text(if (german) "  Im Browser öffnen" else "  Open in browser")
                }
                OutlinedButton(
                    onClick = {
                        onMuteSource(article.sourceName)
                        Toast.makeText(
                            ctx,
                            if (german) "${article.sourceName} stummgeschaltet" else "Muted ${article.sourceName}",
                            Toast.LENGTH_SHORT,
                        ).show()
                        onDismiss()
                    },
                ) {
                    Icon(Icons.Rounded.VolumeOff, null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
