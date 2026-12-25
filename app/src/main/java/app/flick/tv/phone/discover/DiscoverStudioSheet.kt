// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.phone.DiscoverAndSmartSpaceStore
import app.flick.tv.phone.DiscoverDensity
import app.flick.tv.phone.DiscoverModuleId
import app.flick.tv.phone.DiscoverPreset
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.common.intelligence.CustomApiCardSpec
import de.faserf.common.intelligence.FinanceTickerSpec
import de.faserf.common.news.CustomRssFeed
import de.faserf.common.news.NewsTopic
import de.faserf.ecosystem.ha.HaLiveEntity

/**
 * In-screen Discover+ Studio editor sheet:
 * Tab 0: Presets, Density, Auto-Boost, Module toggles & Up/Down reorder
 * Tab 1: Google News topics, custom search queries, custom RSS feeds, muted sources
 * Tab 2: Pinned Smart Home entities & scenes
 * Tab 3: Finance watchlist tickers & Custom REST/JSON API cards
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverStudioSheet(
    store: DiscoverAndSmartSpaceStore,
    haEntities: List<HaLiveEntity>,
    german: Boolean,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val cfg by store.discover.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableIntStateOf(0) }
    var queryDraft by remember { mutableStateOf("") }
    var rssNameDraft by remember { mutableStateOf("") }
    var rssUrlDraft by remember { mutableStateOf("") }
    var tickerDraft by remember { mutableStateOf("") }
    var apiTitleDraft by remember { mutableStateOf("") }
    var apiUrlDraft by remember { mutableStateOf("") }
    var apiPathDraft by remember { mutableStateOf("") }

    val tabs = if (german) listOf("Layout", "News & RSS", "Smart Home", "APIs") else listOf("Layout", "News & RSS", "Smart Home", "APIs")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp, max = 680.dp).padding(horizontal = 16.dp).padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (german) "Discover+ Studio" else "Discover+ Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { idx, title -> Tab(selected = tab == idx, onClick = { tab = idx }, text = { Text(title, maxLines = 1) }) }
            }
            when (tab) {
                0 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(if (german) "Presets" else "Presets", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DiscoverPreset.entries.forEach { p ->
                                FilterChip(selected = cfg.preset == p, onClick = { store.applyPreset(p) }, label = { Text(p.label(german)) })
                            }
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            DiscoverDensity.entries.forEach { d ->
                                FilterChip(selected = cfg.density == d, onClick = { store.updateDiscover { it.copy(density = d) } }, label = { Text(d.label(german)) })
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (german) "Alerts automatisch nach oben" else "Boost urgent alerts automatically", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = cfg.autoContextualBoost, onCheckedChange = { on -> store.updateDiscover { it.copy(autoContextualBoost = on) } })
                        }
                    }
                    items((cfg.moduleOrder + DiscoverModuleId.entries).distinct(), key = { it.name }) { mod ->
                        val active = mod in cfg.enabledModules
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = active, onCheckedChange = { on -> store.updateDiscover { c -> c.copy(enabledModules = if (on) c.enabledModules + mod else c.enabledModules - mod) } })
                            Text(mod.label(german), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { store.moveModule(mod, -1) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.ArrowUpward, "Move up", modifier = Modifier.size(18.dp)) }
                            IconButton(onClick = { store.moveModule(mod, 1) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.ArrowDownward, "Move down", modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
                1 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(if (german) "Google News Themen" else "Google News Topics", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NewsTopic.entries.forEach { t ->
                                val sel = t in cfg.newsTopics
                                FilterChip(selected = sel, onClick = {
                                    store.updateDiscover { c ->
                                        val next = if (sel) c.newsTopics - t else c.newsTopics + t
                                        c.copy(newsTopics = next.ifEmpty { listOf(NewsTopic.TOP) })
                                    }
                                }, label = { Text(t.displayLabel(german)) })
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = queryDraft, onValueChange = { queryDraft = it }, label = { Text(if (german) "Eigenes Suchthema" else "Custom topic query") }, singleLine = true, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                val q = queryDraft.trim()
                                if (q.isNotBlank()) { store.updateDiscover { it.copy(newsCustomQueries = (it.newsCustomQueries + q).distinct()) }; queryDraft = "" }
                            }) { Icon(Icons.Rounded.Add, "Add query") }
                        }
                    }
                    items(cfg.newsCustomQueries, key = { "q_$it" }) { q ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(q, style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { store.updateDiscover { it.copy(newsCustomQueries = it.newsCustomQueries - q) } }) { Icon(Icons.Rounded.Close, "Remove", modifier = Modifier.size(18.dp)) }
                        }
                    }
                    item {
                        Text(if (german) "Custom RSS / Atom Feed" else "Custom RSS / Atom Feed", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        OutlinedTextField(value = rssNameDraft, onValueChange = { rssNameDraft = it }, label = { Text(if (german) "Name" else "Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = rssUrlDraft, onValueChange = { rssUrlDraft = it }, label = { Text("https://…/feed.xml") }, singleLine = true, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                val u = rssUrlDraft.trim()
                                if (u.startsWith("http")) {
                                    store.updateDiscover { it.copy(customRssFeeds = it.customRssFeeds + CustomRssFeed("rss_${System.currentTimeMillis()}", rssNameDraft.ifBlank { "RSS" }.trim(), u)) }
                                    rssNameDraft = ""; rssUrlDraft = ""
                                }
                            }) { Icon(Icons.Rounded.Add, "Add feed") }
                        }
                    }
                    items(cfg.customRssFeeds, key = { it.id }) { feed ->
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(feed.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(feed.url, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { store.updateDiscover { it.copy(customRssFeeds = it.customRssFeeds.filterNot { f -> f.id == feed.id }) } }) { Icon(Icons.Rounded.Close, "Remove", modifier = Modifier.size(18.dp)) }
                        }
                    }
                    if (cfg.mutedNewsSources.isNotEmpty()) {
                        item { Text(if (german) "Stummgeschaltete Quellen" else "Muted sources", style = MaterialTheme.typography.labelLarge, color = cs.primary) }
                        items(cfg.mutedNewsSources.toList(), key = { "m_$it" }) { src ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(src, style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { store.unmuteNewsSource(src) }) { Icon(Icons.Rounded.Close, "Unmute", modifier = Modifier.size(18.dp)) }
                            }
                        }
                    }
                }
                2 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val controllable = haEntities.filter { it.domain in setOf("light", "climate", "cover", "switch", "media_player", "lock", "scene", "script") }.take(60)
                    items(controllable, key = { it.entityId }) { entity ->
                        val isScene = entity.domain == "scene" || entity.domain == "script"
                        val pinned = if (isScene) entity.entityId in cfg.pinnedSceneIds else entity.entityId in cfg.pinnedHaEntityIds
                        Row(modifier = Modifier.fillMaxWidth().clickable {
                            store.updateDiscover { c ->
                                if (isScene) c.copy(pinnedSceneIds = if (pinned) c.pinnedSceneIds - entity.entityId else c.pinnedSceneIds + entity.entityId)
                                else c.copy(pinnedHaEntityIds = if (pinned) c.pinnedHaEntityIds - entity.entityId else c.pinnedHaEntityIds + entity.entityId)
                            }
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = pinned, onCheckedChange = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entity.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entity.entityId, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                3 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(if (german) "Finanz-Watchlist (z. B. AAPL, VWCE.DE, BTC)" else "Finance Watchlist (e.g. AAPL, VWCE.DE, BTC)", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = tickerDraft, onValueChange = { tickerDraft = it }, label = { Text("Ticker / Crypto") }, singleLine = true, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                val sym = tickerDraft.trim().uppercase()
                                if (sym.isNotBlank()) { store.updateDiscover { it.copy(financeTickers = (it.financeTickers + FinanceTickerSpec(sym)).distinctBy { s -> s.symbol }) }; tickerDraft = "" }
                            }) { Icon(Icons.Rounded.Add, "Add ticker") }
                        }
                    }
                    items(cfg.financeTickers, key = { "f_${it.symbol}" }) { t ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(t.symbol, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            IconButton(onClick = { store.updateDiscover { it.copy(financeTickers = it.financeTickers.filterNot { x -> x.symbol == t.symbol }) } }) { Icon(Icons.Rounded.Close, "Remove", modifier = Modifier.size(18.dp)) }
                        }
                    }
                    item {
                        Text(if (german) "Custom REST/JSON Statuskarte" else "Custom REST/JSON Status Card", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        OutlinedTextField(value = apiTitleDraft, onValueChange = { apiTitleDraft = it }, label = { Text(if (german) "Titel" else "Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = apiUrlDraft, onValueChange = { apiUrlDraft = it }, label = { Text("https://…/status.json") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = apiPathDraft, onValueChange = { apiPathDraft = it }, label = { Text("JSON Path (e.g. stats.ok)") }, singleLine = true, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                if (apiUrlDraft.startsWith("http")) {
                                    store.updateDiscover { it.copy(customApiCards = it.customApiCards + CustomApiCardSpec("api_${System.currentTimeMillis()}", apiTitleDraft.ifBlank { "API" }.trim(), apiUrlDraft.trim(), valuePath = apiPathDraft.trim())) }
                                    apiTitleDraft = ""; apiUrlDraft = ""; apiPathDraft = ""
                                }
                            }) { Icon(Icons.Rounded.Add, "Add API card") }
                        }
                    }
                    items(cfg.customApiCards, key = { it.id }) { a ->
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(a.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(a.url, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { store.updateDiscover { it.copy(customApiCards = it.customApiCards.filterNot { x -> x.id == a.id }) } }) { Icon(Icons.Rounded.Close, "Remove", modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
        }
    }
}
