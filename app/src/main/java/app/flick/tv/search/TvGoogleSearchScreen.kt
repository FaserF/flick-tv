// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.search

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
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
import app.flick.tv.ui.components.TvSearchField
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.M3ExpressiveTokens
import de.faserf.search.SearchScope
import de.faserf.search.SubCommandParser
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchState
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
 * Google TV 16 / Android 18 Beta Universal Search overlay backed by [LauncherUniversalSearchFactory].
 * Uses two-state [TvSearchField] so D-pad arrows never trap and Back exits edit mode before closing.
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
            onLaunchApp = { app -> onDismiss(); onLaunchApp(app) },
            onOpenCinemaItem = { id -> onDismiss(); ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = id)) },
            onOpenMusicHub = { onDismiss(); ecosystem.openOverlay(EcosystemOverlay.Music) },
            onClose = onDismiss,
        )
    }

    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var activeScope by remember { mutableStateOf(SearchScope.ALL) }
    var searchState by remember { mutableStateOf(UniversalSearchState()) }
    var recentQueries by remember { mutableStateOf(personalizer.recentQueries()) }
    var isEditingQuery by remember { mutableStateOf(false) }

    val inputFocus = remember { FocusRequester() }
    val firstScopeFocus = remember { FocusRequester() }
    val topResultFocus = remember { FocusRequester() }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) query = spoken
        }
    }

    BackHandler(enabled = !isEditingQuery, onBack = onDismiss)

    LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }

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

    val targetGlow = if (query.trim().startsWith("/ai") || activeScope == SearchScope.AI) {
        Color(0xFF7C3AED)
    } else scopeAccent(activeScope)
    val ambientGlow by animateColorAsState(targetGlow, tween(320), label = "searchGlow")
    val countsByScope = remember(searchState.sections) {
        searchState.sections.associate { it.scope to it.items.size }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xF5050A14))
            .background(
                Brush.radialGradient(
                    colors = listOf(ambientGlow.copy(alpha = 0.22f), Color.Transparent),
                    radius = 950f,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1160.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 48.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Floating Google TV 16 Search Bar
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
                    modifier = Modifier.size(52.dp),
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = ambientGlow.copy(alpha = 0.22f),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF070C18),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, ambientGlow.copy(alpha = 0.45f)), shape = CircleShape),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Mic, contentDescription = "Voice Search", modifier = Modifier.size(22.dp))
                    }
                }
                TvSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = if (german) "Apps, Filme, Musik, Smart Home, Store oder /ai fragen…" else "Search apps, movies, music, smart home, Store, or /ai…",
                    focusRequester = inputFocus,
                    onEditingChanged = { isEditingQuery = it },
                    onSubmit = {
                        if (searchState.topHit != null) runCatching { topResultFocus.requestFocus() }
                        else runCatching { firstScopeFocus.requestFocus() }
                    },
                    onMoveDown = { runCatching { firstScopeFocus.requestFocus() } },
                    accentColor = ambientGlow,
                    modifier = Modifier.weight(1f),
                )
                if (query.isNotEmpty()) {
                    SearchCircleAction(Icons.Rounded.Close, if (german) "Leeren" else "Clear") { query = "" }
                }
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF070C18),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) {
                    Text(
                        if (german) "Schließen" else "Close",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }

            // Scope chips with icons & live counts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(TV_SEARCH_SCOPES, key = { it.name }) { s ->
                        val selected = activeScope == s
                        val count = if (s == SearchScope.ALL) searchState.sections.sumOf { it.items.size } else (countsByScope[s] ?: 0)
                        Surface(
                            onClick = { activeScope = s },
                            modifier = if (s == TV_SEARCH_SCOPES.first()) Modifier.focusRequester(firstScopeFocus) else Modifier,
                            shape = ClickableSurfaceDefaults.shape(CircleShape),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (selected) ambientGlow else Color.White.copy(alpha = 0.10f),
                                contentColor = if (selected) Color(0xFF070C18) else Color.White,
                                focusedContainerColor = Color.White,
                                focusedContentColor = Color(0xFF070C18),
                            ),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(scopeIcon(s), contentDescription = null, modifier = Modifier.size(15.dp))
                                Text(s.label(german), style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                                if (count > 0 && query.isNotBlank()) {
                                    Text(
                                        count.toString(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (selected) Color(0xFF070C18).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (query.isBlank() && activeScope == SearchScope.ALL) {
                    Text(
                        if (german) "OK Bearbeiten · Zurück Schließen · /ai KI" else "OK Edit · Back Close · /ai Ask AI",
                        color = Color.White.copy(alpha = 0.46f),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }

            // Body: Discovery / Commands / Results
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
            ) {
                if (searchState.parsed.showCommandPalette) {
                    item(key = "tv_cmd_palette") {
                        SectionTitle(if (german) "Befehle" else "Commands", null)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(SubCommandParser.matchingHints(query), key = { it.command }) { hint ->
                                Surface(
                                    onClick = { query = "${hint.command} " },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Color(0x331E293B),
                                        contentColor = Color.White,
                                        focusedContainerColor = Color.White,
                                        focusedContentColor = Color(0xFF070C18),
                                    ),
                                ) {
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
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
                        SectionTitle(
                            if (recentQueries.isNotEmpty()) (if (german) "Zuletzt & Vorschläge" else "Recent & Suggestions")
                            else (if (german) "Schnellsuche" else "Quick Searches"),
                            null,
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(suggestions, key = { it }) { term ->
                                Surface(
                                    onClick = { query = term },
                                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Color.White.copy(alpha = 0.09f),
                                        contentColor = Color.White,
                                        focusedContainerColor = Color.White,
                                        focusedContentColor = Color(0xFF070C18),
                                    ),
                                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (term in recentQueries) {
                                            Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(15.dp))
                                        }
                                        Text(term, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                    item(key = "tv_explore") {
                        SectionTitle(if (german) "Entdecken" else "Explore", null)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            item { TvSearchCategoryTile(if (german) "Filme & Serien" else "Movies & Shows", "Jellyfin · Seerr", Icons.Rounded.Movie, Color(0xFF38BDF8), onClick = { activeScope = SearchScope.MEDIA }) }
                            item { TvSearchCategoryTile(if (german) "Musik" else "Music", if (german) "Songs & Alben" else "Songs & Albums", Icons.Rounded.MusicNote, Color(0xFFFB7185), onClick = { activeScope = SearchScope.MUSIC }) }
                            item { TvSearchCategoryTile("Smart Home", if (german) "Lichter & Szenen" else "Lights & Scenes", Icons.Rounded.Home, Color(0xFF34D399), onClick = { activeScope = SearchScope.SMART_HOME }) }
                            item { TvSearchCategoryTile("Apps", if (german) "Installierte Apps" else "Installed Apps", Icons.Rounded.Apps, M3ExpressiveTokens.AccentPrimary, onClick = { activeScope = SearchScope.APPS }) }
                            item { TvSearchCategoryTile("Play Store", if (german) "Apps entdecken" else "Discover Apps", Icons.Rounded.Storefront, Color(0xFFFBBF24), onClick = { activeScope = SearchScope.STORE }) }
                            item { TvSearchCategoryTile(if (german) "KI fragen" else "Ask AI", "/ai …", Icons.Rounded.AutoAwesome, Color(0xFFA78BFA), onClick = { query = "/ai " }) }
                        }
                    }
                } else {
                    if (searchState.isAiAnswering || !searchState.aiInlineAnswer.isNullOrBlank()) {
                        item(key = "tv_ai_answer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color(0x287C3AED))
                                    .border(1.dp, Color(0x66A78BFA), RoundedCornerShape(20.dp))
                                    .padding(18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0x38A78BFA)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.AutoAwesome, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(20.dp))
                                }
                                if (searchState.isAiAnswering && searchState.aiInlineAnswer.isNullOrBlank()) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color(0xFFC4B5FD), strokeWidth = 2.dp)
                                } else {
                                    Text(searchState.aiInlineAnswer.orEmpty(), fontSize = 14.5.sp, lineHeight = 20.sp, color = Color.White)
                                }
                            }
                        }
                    }

                    searchState.topHit?.let { top ->
                        item(key = "tv_top_hit") {
                            SectionTitle(if (german) "Top-Treffer" else "Top Match", null)
                            Spacer(Modifier.height(10.dp))
                            TvSearchHeroMatchCard(
                                item = top,
                                actionLabel = if (german) "Öffnen" else "Open",
                                onClick = { executeItem(top) },
                                modifier = Modifier.focusRequester(topResultFocus),
                            )
                        }
                    }

                    if (searchState.isLoadingLive && searchState.sections.isEmpty()) {
                        item(key = "tv_loading") {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = ambientGlow, strokeWidth = 2.dp)
                                Text(if (german) "Suche läuft..." else "Searching...", style = MaterialTheme.typography.bodyMedium, color = Color(0xCBD5E1FF))
                            }
                        }
                    } else if (!searchState.isLoadingLive && searchState.isEmpty) {
                        item(key = "tv_empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(22.dp))
                                    .padding(vertical = 36.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.SearchOff, null, tint = ambientGlow, modifier = Modifier.size(34.dp))
                                Text(
                                    if (german) "Keine Treffer für \"$query\"" else "No results for \"$query\"",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                )
                                Text(
                                    if (german) "Versuche /ai oder einen anderen Filter." else "Try /ai or switch category filter.",
                                    color = Color.White.copy(alpha = 0.62f),
                                    fontSize = 12.5.sp,
                                )
                            }
                        }
                    }

                    items(searchState.sections, key = { it.scope.name }) { section ->
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionTitle(section.title, section.items.size)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(section.items, key = { it.id }) { item ->
                                    val appEntry = item.payload as? AppEntry
                                    if (section.scope == SearchScope.APPS && appEntry != null) {
                                        AppCard(
                                            app = appEntry,
                                            compact = false,
                                            tileWidth = 148.dp,
                                            showFocusedLabel = true,
                                            onClick = { executeItem(item) },
                                            onLongClick = null,
                                        )
                                    } else {
                                        TvSearchResultCard(item = item, onClick = { executeItem(item) })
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

@Composable
private fun SectionTitle(label: String, count: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
        if (count != null && count > 0) {
            Text(
                count.toString(),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SearchCircleAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(46.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.12f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF070C18),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
        }
    }
}
