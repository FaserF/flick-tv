// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.streaming.StreamingCatalogMerger
import de.faserf.streaming.StreamingConfig
import de.faserf.streaming.StreamingContentType
import de.faserf.streaming.StreamingDeepLinkBuilder
import de.faserf.streaming.StreamingPlatform
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingTitle
import de.faserf.streaming.TmdbWatchProviderClient
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

private const val LOG_TAG = "DesktopStreamingPanel"

/** Safely opens an HTTPS streaming URI using the host OS browser handler. */
fun openDesktopStreamingUri(
    rawUri: String,
    browse: (URI) -> Unit = { uri -> Desktop.getDesktop().browse(uri) },
    desktopSupported: () -> Boolean = {
        Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)
    },
): Boolean {
    val clean = rawUri.trim()
    if (!clean.startsWith("https://", ignoreCase = true) && !clean.startsWith("http://", ignoreCase = true)) {
        DesktopLog.w(LOG_TAG) { "Refused non-HTTP URI for desktop launch" }
        return false
    }
    return try {
        if (!desktopSupported()) {
            DesktopLog.w(LOG_TAG) { "Desktop browse action is not supported on this platform" }
            false
        } else {
            browse(URI(clean))
            true
        }
    } catch (ex: Exception) {
        DesktopLog.w(LOG_TAG, ex) { "Failed to open streaming URI" }
        false
    }
}

fun resolveDesktopTitleUri(title: StreamingTitle): String =
    StreamingDeepLinkBuilder.buildForTitle(title, StreamingPlatform.WINDOWS_DESKTOP).primaryUri

fun resolveDesktopServiceUri(service: StreamingService): String =
    StreamingDeepLinkBuilder.buildForServiceHome(service, StreamingPlatform.WINDOWS_DESKTOP).primaryUri

/**
 * Native Windows Desktop Streaming Hub panel sharing `de.faserf:streaming-hub-core`
 * with Android TV & Android Phone.
 */
@Composable
fun DesktopStreamingPanel(
    config: StreamingConfig,
    onHandoff: () -> Unit = {},
    modifier: Modifier = Modifier,
    client: TmdbWatchProviderClient = remember {
        TmdbWatchProviderClient(
            onLog = { level, msg, err ->
                if (level == "W" || level == "E") DesktopLog.w(LOG_TAG, err) { msg } else DesktopLog.d(LOG_TAG) { msg }
            },
        )
    },
    uriOpener: (String) -> Boolean = { uri -> openDesktopStreamingUri(uri) },
) {
    val scope = rememberCoroutineScope()
    val i18n = LocalDesktopI18n.current
    val enabledServices = remember(config) { config.enabledServices() }
    var selectedService by remember { mutableStateOf<StreamingService?>(null) }
    var query by remember { mutableStateOf("") }
    var allTitles by remember { mutableStateOf<List<StreamingTitle>>(emptyList()) }
    var searchResults by remember { mutableStateOf<List<StreamingTitle>?>(null) }
    var status by remember { mutableStateOf("") }

    suspend fun reload() {
        val movies = client.fetchTrending(config, StreamingContentType.MOVIE)
        val tv = client.fetchTrending(config, StreamingContentType.SERIES)
        val combined = buildList {
            movies.getOrNull()?.let(::addAll)
            tv.getOrNull()?.let(::addAll)
        }
        allTitles = StreamingCatalogMerger.merge(tmdbPicks = combined, enabledServices = enabledServices)
        status = if (combined.isEmpty()) {
            movies.exceptionOrNull()?.message ?: tv.exceptionOrNull()?.message ?: ""
        } else {
            i18n.get("desk_streaming_loaded", allTitles.size)
        }
    }

    LaunchedEffect(config) {
        if (config.enabled && (config.effectiveProxyBaseUrl().isNotBlank() || config.tmdbApiToken.isNotBlank())) {
            reload()
        }
    }

    val visibleTitles = StreamingCatalogMerger.filterByService(searchResults ?: allTitles, selectedService)

    Column(modifier = modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = tr("desk_streaming_title"),
                subtitle = tr("desk_streaming_subtitle", config.normalizedRegion()),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (svc in StreamingService.entries) {
                    if (svc !in enabledServices) continue
                    OutlinedButton(onClick = { uriOpener(resolveDesktopServiceUri(svc)) }) { Text(svc.displayName) }
                }
                de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
                Button(onClick = { scope.launch { reload() } }) { Text(tr("desk_refresh")) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderPill(tr("desk_all"), selected = selectedService == null) { selectedService = null }
            for (svc in StreamingService.entries) {
                if (svc !in enabledServices) continue
                ProviderPill(svc.displayName, selected = selectedService == svc) { selectedService = svc }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { next ->
                    query = next
                    if (next.isBlank()) searchResults = null
                },
                placeholder = { Text(tr("desk_streaming_search_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = {
                scope.launch {
                    val trimmed = query.trim()
                    if (trimmed.isEmpty()) {
                        searchResults = null
                    } else {
                        val res = client.searchTitles(config, trimmed)
                        searchResults = StreamingCatalogMerger.merge(
                            tmdbPicks = res.getOrDefault(emptyList()),
                            enabledServices = enabledServices,
                        )
                        status = res.exceptionOrNull()?.message ?: i18n.get("desk_streaming_found", searchResults?.size ?: 0)
                    }
                }
            }) { Text(tr("desk_search")) }
        }

        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
        }

        if (visibleTitles.isEmpty()) {
            Text(
                text = if (config.effectiveProxyBaseUrl().isBlank() && config.tmdbApiToken.isBlank()) {
                    tr("desk_streaming_configure_hint")
                } else {
                    tr("desk_streaming_no_results")
                },
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleTitles, key = { it.id }) { item ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(item.title, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val meta = buildList {
                                    add(item.service.displayName)
                                    item.year?.let { add(it.toString()) }
                                    item.rating?.let { add("%.1f★".format(it)) }
                                }.joinToString(" · ")
                                Text(meta, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                if (item.subtitle.isNotBlank()) {
                                    Text(item.subtitle, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Button(onClick = { uriOpener(resolveDesktopTitleUri(item)) }) { Text(tr("desk_watch")) }
                        }
                    }
                }
            }
        }
    }
}
