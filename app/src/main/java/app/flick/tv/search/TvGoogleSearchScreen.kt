// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.search

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.apps.AppEntry
import app.flick.tv.home.AppCard
import app.flick.tv.phone.PhoneLauncherPrefsStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.M3ExpressiveTokens
import de.faserf.ecosystem.ha.HaLiveSnapshot
import de.faserf.search.SearchScope
import de.faserf.search.SubCommandParser
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchState
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

private val TV_SEARCH_SCOPES = listOf(
    SearchScope.ALL,
    SearchScope.APPS,
    SearchScope.MEDIA,
    SearchScope.MUSIC,
    SearchScope.STORE,
    SearchScope.SMART_HOME,
    SearchScope.SETTINGS,
    SearchScope.AI,
)

private val QUICK_SUGGESTIONS = listOf("YouTube", "Netflix", "Jellyfin", "Spotify", "Settings", "Lights")

/**
 * Full-screen Google TV Launcher-style Universal Search UI sharing the exact same
 * modular [LauncherUniversalSearchFactory] core engine, personalizer, and live providers
 * as the Phone search drawer.
 */
@Composable
fun TvGoogleSearchScreen(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    installedApps: List<AppEntry>,
    onLaunchApp: (AppEntry) -> Unit,
    onDismiss: () -> Unit,
    initialQuery: String = "",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val german = remember { Locale.getDefault().language.startsWith("de") }
    val prefsStore = remember(context) { PhoneLauncherPrefsStore(context) }
    val personalizer = remember(context) { LauncherUniversalSearchFactory.loadPersonalizer(context) }
    val emptyHa = remember { MutableStateFlow(HaLiveSnapshot()) }
    val haSnap by ecosystem.haLiveRepo.state.collectAsState()
    val liveEcoCfg by rememberUpdatedState(ecoCfg)
    val liveApps by rememberUpdatedState(installedApps)
    val liveHaEntities by rememberUpdatedState(haSnap.entities)

    val engine = remember(context, ecosystem, prefsStore, personalizer) {
        LauncherUniversalSearchFactory.build(
            context = context,
            scope = scope,
            ecosystem = ecosystem,
            prefsStore = prefsStore,
            ecoCfgProvider = { liveEcoCfg },
            personalizer = personalizer,
            appsProvider = { liveApps },
            haEntitiesProvider = { liveHaEntities },
            onLaunchApp = { app ->
                onDismiss()
                onLaunchApp(app)
            },
            onOpenCinemaItem = { id ->
                onDismiss()
                ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = id))
            },
            onOpenMusicHub = {
                onDismiss()
                ecosystem.openOverlay(EcosystemOverlay.Music)
            },
            onClose = onDismiss,
        )
    }

    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var activeScope by remember { mutableStateOf(SearchScope.ALL) }
    var searchState by remember { mutableStateOf(UniversalSearchState()) }
    var recentQueries by remember { mutableStateOf(personalizer.recentQueries()) }
    val inputFocus = remember { FocusRequester() }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) query = spoken
        }
    }

    BackHandler(onBack = onDismiss)

    LaunchedEffect(Unit) {
        runCatching { inputFocus.requestFocus() }
    }

    LaunchedEffect(query, activeScope, haSnap.lastUpdatedMs) {
        if (query.isBlank() && activeScope == SearchScope.ALL) {
            searchState = UniversalSearchState()
            return@LaunchedEffect
        }
        engine.searchStream(query, activeScope).collect { next -> searchState = next }
    }

    fun executeItem(item: UniversalSearchItem) {
        val clean = searchState.parsed.cleanQuery.trim()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        personalizer.recordSelection(item, clean, hour)
        recentQueries = personalizer.recentQueries()
        item.onPrimaryAction()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xEB040814)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 44.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Google TV Search Bar: Voice Mic + Search Input + Clear + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_PROMPT, if (german) "Sprachsuche..." else "Voice search...")
                        }
                        runCatching { voiceLauncher.launch(intent) }.onFailure {
                            Toast.makeText(
                                context,
                                if (german) "Sprachsuche nicht verfügbar" else "Voice search unavailable",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.size(48.dp),
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x33FFFFFF),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF070C18),
                    ),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Mic, contentDescription = "Voice Search", modifier = Modifier.size(22.dp))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White) },
                    placeholder = {
                        Text(
                            if (german) "Apps, Filme, Serien, Musik, Smart Home, Play Store oder /ai..." else "Search apps, movies, music, smart home, Play Store, or /ai...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0x99CBD5E1),
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                    shape = RoundedCornerShape(999.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = M3ExpressiveTokens.AccentPrimary,
                        unfocusedBorderColor = Color(0x40FFFFFF),
                        focusedContainerColor = Color(0xFF0F172A),
                        unfocusedContainerColor = Color(0xB30F172A),
                        cursorColor = M3ExpressiveTokens.AccentPrimary,
                    ),
                    modifier = Modifier.weight(1f).focusRequester(inputFocus),
                )
                if (query.isNotEmpty()) {
                    Surface(
                        onClick = { query = "" },
                        modifier = Modifier.size(44.dp),
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color(0x28FFFFFF),
                            contentColor = Color.White,
                            focusedContainerColor = Color.White,
                            focusedContentColor = Color(0xFF070C18),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(20.dp))
                        }
                    }
                }
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x28FFFFFF),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF070C18),
                    ),
                ) {
                    Text(
                        if (german) "Schließen" else "Close",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }

            // Scope filter chip rail
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TV_SEARCH_SCOPES, key = { it.name }) { s ->
                    val selected = activeScope == s
                    Surface(
                        onClick = { activeScope = s },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (selected) M3ExpressiveTokens.AccentPrimary else Color(0x26FFFFFF),
                            contentColor = if (selected) Color(0xFF070C18) else Color.White,
                            focusedContainerColor = Color.White,
                            focusedContentColor = Color(0xFF070C18),
                        ),
                    ) {
                        Text(
                            s.label(german),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // Body: Suggestions / Loading / Results shelves
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (searchState.parsed.showCommandPalette) {
                    item(key = "tv_cmd_palette") {
                        Text(if (german) "Befehle" else "Commands", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(SubCommandParser.matchingHints(query), key = { it.command }) { hint ->
                                Surface(
                                    onClick = { query = "${hint.command} " },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Color(0x330F172A),
                                        contentColor = Color.White,
                                        focusedContainerColor = Color.White,
                                        focusedContentColor = Color(0xFF070C18),
                                    ),
                                ) {
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        Text(hint.command, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(hint.description(german), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                if (query.isBlank() && activeScope == SearchScope.ALL) {
                    val suggestions = (recentQueries + QUICK_SUGGESTIONS).distinct().take(10)
                    item(key = "tv_suggestions") {
                        Text(
                            if (recentQueries.isNotEmpty()) (if (german) "Zuletzt & Vorschläge" else "Recent & Suggestions")
                            else (if (german) "Schnellsuche" else "Quick Searches"),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(suggestions, key = { it }) { term ->
                                Surface(
                                    onClick = { query = term },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Color(0x331E293B),
                                        contentColor = Color.White,
                                        focusedContainerColor = Color.White,
                                        focusedContentColor = Color(0xFF070C18),
                                    ),
                                ) {
                                    Text(term, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                                }
                            }
                        }
                    }
                } else {
                    if (searchState.isAiAnswering || !searchState.aiInlineAnswer.isNullOrBlank()) {
                        item(key = "tv_ai_answer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0x2838BDF8))
                                    .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(16.dp))
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(22.dp))
                                if (searchState.isAiAnswering && searchState.aiInlineAnswer.isNullOrBlank()) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = M3ExpressiveTokens.AccentPrimary, strokeWidth = 2.dp)
                                } else {
                                    Text(searchState.aiInlineAnswer.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                }
                            }
                        }
                    }

                    searchState.topHit?.let { top ->
                        item(key = "tv_top_hit") {
                            Text(if (german) "Top-Treffer" else "Top Match", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Spacer(Modifier.height(8.dp))
                            TvSearchResultCard(item = top, prominent = true, onClick = { executeItem(top) })
                        }
                    }

                    if (searchState.isLoadingLive && searchState.sections.isEmpty()) {
                        item(key = "tv_loading") {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = M3ExpressiveTokens.AccentPrimary, strokeWidth = 2.dp)
                                Text(if (german) "Suche läuft..." else "Searching...", style = MaterialTheme.typography.bodyMedium, color = Color(0xCBD5E1FF))
                            }
                        }
                    } else if (!searchState.isLoadingLive && searchState.isEmpty) {
                        item(key = "tv_empty") {
                            Text(
                                if (german) "Keine Treffer für \"$query\"" else "No results for \"$query\"",
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color(0xCBD5E1FF),
                            )
                        }
                    }

                    items(searchState.sections, key = { it.scope.name }) { section ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(section.title, style = MaterialTheme.typography.titleMedium, color = Color.White)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(section.items, key = { it.id }) { item ->
                                    val appEntry = item.payload as? AppEntry
                                    if (section.scope == SearchScope.APPS && appEntry != null) {
                                        AppCard(
                                            app = appEntry,
                                            compact = false,
                                            tileWidth = 142.dp,
                                            showFocusedLabel = true,
                                            onClick = { executeItem(item) },
                                            onLongClick = null,
                                        )
                                    } else {
                                        TvSearchResultCard(item = item, prominent = false, onClick = { executeItem(item) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
