// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Home Assistant-style metadata bar, interactive links (Web Store, Docs, Source, Issue, Share /my/),
 * and expandable git-derived changelog shown inside [PluginConfigForm].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginDetailMetaSection(
    item: PluginCardItem,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val meta = remember(item.slug, item.catalogMeta) {
        item.catalogMeta ?: PluginChangelogCache.fallbackFor(item.slug)
    }
    var changelogExpanded by remember(item.slug) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (meta.updatedAt.isNotBlank() || meta.commitCount > 0) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (meta.updatedAt.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.plugin_store_updated_date, meta.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = PluginStoreDesign.AccentSecondary,
                    )
                }
                if (meta.commitCount > 0) {
                    Text(
                        text = stringResource(R.string.plugin_store_commits_count, meta.commitCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.68f),
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (meta.storeUrl.isNotBlank()) {
                AssistChip(
                    onClick = { runCatching { uriHandler.openUri(meta.storeUrl) } },
                    leadingIcon = { Icon(Icons.Default.OpenInBrowser, contentDescription = null) },
                    label = { Text(stringResource(R.string.plugin_store_open_web_store)) },
                )
            }
            if (meta.docsUrl.isNotBlank()) {
                AssistChip(
                    onClick = { runCatching { uriHandler.openUri(meta.docsUrl) } },
                    leadingIcon = { Icon(Icons.Default.MenuBook, contentDescription = null) },
                    label = { Text(stringResource(R.string.plugin_store_docs_link)) },
                )
            }
            if (meta.sourceUrl.isNotBlank()) {
                AssistChip(
                    onClick = { runCatching { uriHandler.openUri(meta.sourceUrl) } },
                    leadingIcon = { Icon(Icons.Default.Code, contentDescription = null) },
                    label = { Text(stringResource(R.string.plugin_store_source_link)) },
                )
            }
            if (meta.issuesUrl.isNotBlank()) {
                AssistChip(
                    onClick = { runCatching { uriHandler.openUri(meta.issuesUrl) } },
                    leadingIcon = { Icon(Icons.Default.BugReport, contentDescription = null) },
                    label = { Text(stringResource(R.string.plugin_store_report_issue)) },
                )
            }
            if (meta.myUrl.isNotBlank()) {
                AssistChip(
                    onClick = { sharePluginMyLink(context, item.displayTitle, meta.myUrl) },
                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                    label = { Text(stringResource(R.string.plugin_store_share_my_link)) },
                )
            }
        }

        if (meta.changelog.isNotEmpty()) {
            Surface(
                color = Color.White.copy(alpha = 0.05f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { changelogExpanded = !changelogExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_store_changelog_title, meta.changelog.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            imageVector = if (changelogExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                        )
                    }
                    if (changelogExpanded) {
                        meta.changelog.take(8).forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(6.dp))
                                    .clickable(enabled = entry.commitUrl.isNotBlank()) {
                                        runCatching { uriHandler.openUri(entry.commitUrl) }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(entry.date, style = MaterialTheme.typography.labelSmall, color = PluginStoreDesign.AccentSecondary)
                                Text(entry.type, style = MaterialTheme.typography.labelSmall, color = PluginStoreDesign.AccentPrimary, fontWeight = FontWeight.Bold)
                                Text(entry.subject, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), modifier = Modifier.weight(1f))
                            }
                        }
                        if (meta.sourceUrl.isNotBlank()) {
                            TextButton(onClick = { runCatching { uriHandler.openUri(meta.sourceUrl) } }) {
                                Text(stringResource(R.string.plugin_store_full_history))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun sharePluginMyLink(context: Context, title: String, myUrl: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(title, myUrl))
    val share = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, "$title — $myUrl")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
        context.startActivity(Intent.createChooser(share, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
