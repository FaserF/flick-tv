// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import de.faserf.designsystem.components.FaserfGlassSearchBar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import de.faserf.common.ui.TvTextFieldKeyPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.AiExplanation
import de.faserf.cinemaproto.api.AiInterviewTurn
import de.faserf.cinemaproto.api.AiRecommendationItem
import de.faserf.cinemaproto.api.CrossServerSearchResult
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SearchMode(val label: String) {
    ALL_SERVERS("All Servers"),
    AI_RECOMMEND("AI Search"),
    AI_INTERVIEW("AI Mood Interview"),
}

/**
 * Cross-server unified search with `jellyfin-streamhub` AI Search (`/AiSearch/Recommend`,
 * `/AiSearch/Interview`, `/AiSearch/Explain`) and clickable Person detail navigation.
 */
@Composable
fun CrossServerSearchScreen(
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(SearchMode.ALL_SERVERS) }
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<CrossServerSearchResult?>(null) }
    var aiRecs by remember { mutableStateOf<List<AiRecommendationItem>>(emptyList()) }
    var interviewTurn by remember { mutableStateOf<AiInterviewTurn?>(null) }
    var interviewAnswer by remember { mutableStateOf("") }
    var explanation by remember { mutableStateOf<AiExplanation?>(null) }
    var selectedPerson by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isSearching by remember { mutableStateOf(false) }

    selectedPerson?.let { (srvId, personIdOrName) ->
        PersonDetailScreen(
            serverId = srvId,
            personIdOrName = personIdOrName,
            coordinator = coordinator,
            onOpenItem = { item -> selectedPerson = null; onOpenItem(item) },
            onBack = { selectedPerson = null },
        )
        return
    }

    LaunchedEffect(query, mode) {
        val trimmed = query.trim()
        if (mode == SearchMode.AI_INTERVIEW || trimmed.length < 2) {
            if (mode == SearchMode.ALL_SERVERS) result = null
            if (mode == SearchMode.AI_RECOMMEND) aiRecs = emptyList()
            return@LaunchedEffect
        }
        delay(280L)
        isSearching = true
        try {
            if (mode == SearchMode.ALL_SERVERS) {
                result = SearchApi.searchAcrossServers(
                    clients = coordinator.vaultManager.allClients(),
                    query = trimmed,
                    preferredServerId = coordinator.vaultManager.activeServer?.id,
                )
            } else {
                val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins
                aiRecs = if (plugins != null) CinemaPluginsBridge.fetchAiRecommendations(plugins, trimmed, limit = 16) else emptyList()
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("CrossServerSearch", "Search failed", ex)
        } finally {
            isSearching = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m; explanation = null },
                    label = { Text(m.label, fontSize = 12.sp) },
                )
            }
        }

        if (mode != SearchMode.AI_INTERVIEW) {
            val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
            FaserfGlassSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSubmit = { keyboard?.hide() },
                placeholder = if (mode == SearchMode.AI_RECOMMEND) "Ask AI (mood, plot, vibes)..."
                else stringResource(R.string.cinema_search_all_servers),
                isLoading = isSearching,
                accentColor = CinemaColors.Accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode, singleLine = true)) {
                            TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT,
                            TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT -> { keyboard?.hide(); true }
                            TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_DOWN -> { keyboard?.hide(); focusManager.moveFocus(FocusDirection.Down); true }
                            TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_UP -> { keyboard?.hide(); focusManager.moveFocus(FocusDirection.Up); true }
                            else -> false
                        }
                    },
            )
        }

        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
            return@Column
        }

        when (mode) {
            SearchMode.ALL_SERVERS -> {
                val current = result
                if (current == null) {
                    Text(stringResource(R.string.cinema_search_min_chars), color = CinemaColors.TextMuted, fontSize = 13.sp)
                    return@Column
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (current.items.isNotEmpty()) {
                        item {
                            Text("Titles (${current.items.size})", color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                                items(current.items, key = { "${it.primary.serverId}:${it.primary.id}" }) { dedup ->
                                    val badge = if (dedup.hasMultipleCopies) "${dedup.allCopies.size} servers" else null
                                    CinemaPosterCard(item = dedup.primary, badgeNote = badge, onClick = { onOpenItem(dedup.primary) })
                                }
                            }
                        }
                    }
                    if (current.people.isNotEmpty()) {
                        item {
                            Text("People (${current.people.size})", color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                items(current.people, key = { "${it.serverId}:${it.id}" }) { person ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = CinemaColors.SurfaceElevated,
                                        modifier = Modifier.clickable { selectedPerson = person.serverId to (person.id.ifBlank { person.name }) },
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                            Text(person.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            person.type?.let { Text(it, color = CinemaColors.TextMuted, fontSize = 11.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (current.items.isEmpty() && current.people.isEmpty()) {
                        item { Text("No results for \"${current.query}\".", color = CinemaColors.TextMuted) }
                    }
                }
            }

            SearchMode.AI_RECOMMEND -> {
                if (aiRecs.isEmpty()) {
                    Text("Enter a prompt to get StreamHub AI recommendations.", color = CinemaColors.TextMuted, fontSize = 13.sp)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(aiRecs, key = { it.itemId ?: "${it.title}_${it.year}" }) { rec ->
                            AiRecommendationCard(
                                rec = rec,
                                onOpen = {
                                    val id = rec.itemId ?: return@AiRecommendationCard
                                    val client = coordinator.vaultManager.activeClient() ?: return@AiRecommendationCard
                                    scope.launch {
                                        runCatching { client.browse.getItemDetails(id) }.onSuccess(onOpenItem)
                                    }
                                },
                                onExplain = {
                                    val id = rec.itemId ?: return@AiRecommendationCard
                                    val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins ?: return@AiRecommendationCard
                                    scope.launch { explanation = CinemaPluginsBridge.explainAiRecommendation(plugins, id, query) }
                                },
                            )
                        }
                    }
                }
            }

            SearchMode.AI_INTERVIEW -> {
                val turn = interviewTurn
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (turn == null) {
                        Text("Start an interactive StreamHub AI mood interview to discover your next watch.", color = CinemaColors.TextMuted, fontSize = 13.sp)
                        Button(onClick = {
                            val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins ?: return@Button
                            scope.launch {
                                isSearching = true
                                interviewTurn = CinemaPluginsBridge.submitAiInterview(plugins)
                                isSearching = false
                            }
                        }) { Text("Start AI Interview") }
                    } else {
                        turn.question?.let { q ->
                            Text(q, color = CinemaColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (turn.options.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(turn.options) { opt ->
                                    OutlinedButton(onClick = {
                                        val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins ?: return@OutlinedButton
                                        scope.launch {
                                            isSearching = true
                                            interviewTurn = CinemaPluginsBridge.submitAiInterview(plugins, sessionId = turn.sessionId, answer = opt)
                                            isSearching = false
                                        }
                                    }) { Text(opt, fontSize = 12.sp) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = interviewAnswer,
                                onValueChange = { interviewAnswer = it },
                                label = { Text("Custom answer / mood") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(enabled = interviewAnswer.isNotBlank(), onClick = {
                                val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins ?: return@Button
                                val ans = interviewAnswer.trim()
                                interviewAnswer = ""
                                scope.launch {
                                    isSearching = true
                                    interviewTurn = CinemaPluginsBridge.submitAiInterview(plugins, sessionId = turn.sessionId, answer = ans)
                                    isSearching = false
                                }
                            }) { Text("Send") }
                        }
                        if (turn.recommendations.isNotEmpty()) {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(turn.recommendations, key = { it.itemId ?: it.title }) { rec ->
                                    AiRecommendationCard(
                                        rec = rec,
                                        onOpen = {
                                            val id = rec.itemId ?: return@AiRecommendationCard
                                            val client = coordinator.vaultManager.activeClient() ?: return@AiRecommendationCard
                                            scope.launch { runCatching { client.browse.getItemDetails(id) }.onSuccess(onOpenItem) }
                                        },
                                        onExplain = {
                                            val id = rec.itemId ?: return@AiRecommendationCard
                                            val plugins = coordinator.vaultManager.activeClient()?.faserfPlugins ?: return@AiRecommendationCard
                                            scope.launch { explanation = CinemaPluginsBridge.explainAiRecommendation(plugins, id) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        explanation?.let { exp ->
            Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("AI Explanation", color = CinemaColors.Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        TextButton(onClick = { explanation = null }) { Text("Dismiss", fontSize = 11.sp) }
                    }
                    Text(exp.summary, color = CinemaColors.TextPrimary, fontSize = 12.sp)
                    exp.highlights.take(3).forEach { h ->
                        Text("• $h", color = CinemaColors.TextMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun AiRecommendationCard(
    rec: AiRecommendationItem,
    onOpen: () -> Unit,
    onExplain: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CinemaColors.SurfaceGlass,
        modifier = Modifier.fillMaxWidth().clickable(enabled = rec.itemId != null, onClick = onOpen),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${rec.title}${rec.year?.let { " ($it)" }.orEmpty()}", color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                rec.reason?.let { Text(it, color = CinemaColors.TextMuted, fontSize = 12.sp, maxLines = 2) }
            }
            if (rec.itemId != null) {
                TextButton(onClick = onExplain) { Text("Why?", color = CinemaColors.Accent, fontSize = 11.sp) }
            }
        }
    }
}
