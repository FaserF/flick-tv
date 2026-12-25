// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.hermesjarvis.HermesInsight

private const val GOOGLE_APP_PKG = "com.google.android.googlequicksearchbox"
private const val GOOGLE_LENS_PKG = "com.google.ar.lens"

internal fun LazyGridScope.googleMinusOneTabItems(
    context: Context,
    bentoCols: Int,
    headlines: List<HermesInsight>,
) {
    item(key = "google_search_pill", span = { GridItemSpan(bentoCols) }) {
        GoogleDiscoverSearchRow(
            onSearch = { launchGoogleSearch(context) },
            onVoice = { launchGoogleVoiceSearch(context) },
            onLens = { launchGoogleLens(context) },
            onOpenDiscover = { launchGoogleDiscover(context) },
        )
    }
    if (headlines.isNotEmpty()) {
        item(key = "editorial_section_header", span = { GridItemSpan(bentoCols) }) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 2.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.phone_discover_title),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Surface(
                    onClick = { launchGoogleDiscover(context) },
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Google Discover",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(Icons.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorialInsightCard(
    insight: HermesInsight,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(shape = RoundedCornerShape(999.dp), color = cs.primaryContainer.copy(alpha = 0.6f)) {
                    Text(
                        text = insight.badge.ifBlank { "BRIEFING" }.uppercase(),
                        color = cs.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = "For you",
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Text(
                text = insight.title,
                color = cs.onSurface,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (insight.body.isNotBlank()) {
                Text(
                    text = insight.body,
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GoogleDiscoverSearchRow(
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    onLens: () -> Unit,
    onOpenDiscover: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            onClick = onSearch,
            shape = RoundedCornerShape(999.dp),
            color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.3f)),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Search, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = stringResource(R.string.phone_google_search_hint),
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onVoice, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Mic, contentDescription = "Voice search", tint = cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onLens, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.CenterFocusWeak, contentDescription = "Google Lens", tint = cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
            }
        }
        Surface(
            onClick = onOpenDiscover,
            shape = CircleShape,
            color = cs.primaryContainer.copy(alpha = 0.72f),
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Explore, contentDescription = "Open Google Discover", tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
            }
        }
    }
}

internal fun launchGoogleSearch(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(GOOGLE_APP_PKG)
        ?: Intent(Intent.ACTION_WEB_SEARCH)
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
}

internal fun launchGoogleVoiceSearch(context: Context) {
    val intent = Intent(RecognizerIntent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure { launchGoogleSearch(context) }
}

internal fun launchGoogleLens(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(GOOGLE_LENS_PKG)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens"))
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { launchGoogleSearch(context) }
}

internal fun launchGoogleDiscover(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://discover.google.com")).apply {
        setPackage(GOOGLE_APP_PKG)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
        .onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discover.google.com")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
}
