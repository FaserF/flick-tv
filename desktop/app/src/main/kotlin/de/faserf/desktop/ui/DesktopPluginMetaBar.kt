// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopPluginCatalogMeta
import de.faserf.desktop.state.DesktopPluginCatalogMetaParser
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI

internal fun openExternalBrowserUrl(rawUrl: String): Boolean = runCatching {
    if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(rawUrl))
            true
        } else {
            false
        }
    } else {
        false
    }
}.getOrDefault(false)

private fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

/**
 * Interactive plugin metadata bar for Windows Desktop: Updated date, Web Store/Docs/Source/Issue
 * links, Copy `/my/` Universal Link button, and expandable git-derived changelog.
 */
@Composable
internal fun DesktopPluginMetaBar(
    slug: String,
    meta: DesktopPluginCatalogMeta?,
) {
    val resolved = remember(slug, meta) { meta ?: DesktopPluginCatalogMetaParser.fallbackFor(slug) }
    var showChangelog by remember(slug) { mutableStateOf(false) }
    var copied by remember(slug) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (resolved.updatedAt.isNotBlank() || resolved.commitCount > 0) {
            Text(
                text = listOfNotNull(
                    resolved.updatedAt.takeIf { it.isNotBlank() }?.let { "Updated $it" },
                    resolved.commitCount.takeIf { it > 0 }?.let { "$it commits" },
                ).joinToString(" · "),
                color = DesktopColors.AccentSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (resolved.storeUrl.isNotBlank()) {
                OutlinedButton(onClick = { openExternalBrowserUrl(resolved.storeUrl) }) { Text("Web Store") }
            }
            if (resolved.docsUrl.isNotBlank()) {
                OutlinedButton(onClick = { openExternalBrowserUrl(resolved.docsUrl) }) { Text("Docs") }
            }
            if (resolved.sourceUrl.isNotBlank()) {
                OutlinedButton(onClick = { openExternalBrowserUrl(resolved.sourceUrl) }) { Text("Source") }
            }
            if (resolved.issuesUrl.isNotBlank()) {
                OutlinedButton(onClick = { openExternalBrowserUrl(resolved.issuesUrl) }) { Text("Issue") }
            }
            if (resolved.myUrl.isNotBlank()) {
                OutlinedButton(onClick = {
                    copyToClipboard(resolved.myUrl)
                    copied = true
                }) { Text(if (copied) "Copied!" else "Copy /my/ Link") }
            }
        }
        if (resolved.changelog.isNotEmpty()) {
            TextButton(onClick = { showChangelog = !showChangelog }) {
                Text(if (showChangelog) "Hide Changelog (${resolved.changelog.size})" else "Show Changelog (${resolved.changelog.size})")
            }
            if (showChangelog) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    resolved.changelog.take(8).forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(entry.date, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
                            Text(entry.type, color = DesktopColors.Accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                            Text(entry.subject, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            if (entry.commitUrl.isNotBlank()) {
                                TextButton(onClick = { openExternalBrowserUrl(entry.commitUrl) }) { Text(entry.shortSha) }
                            }
                        }
                    }
                }
            }
        }
    }
}
