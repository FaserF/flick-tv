// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.core.GameCatalogEntry
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.core.Player

/**
 * Adaptive Phone + 10-ft Android TV D-Pad Hub for the NexScore virtual app plugin.
 * Hosts categorized game launching, Players/Groups CRUD, History, Leaderboards, and 5-digit Hub rooms.
 */
@Composable
fun NexScoreScreen(
    controller: NexScoreController,
    isTv: Boolean = false,
    onBack: () -> Unit,
    onOpenPluginSettings: (() -> Unit)? = null,
) {
    val state by controller.state.collectAsState()
    var showRules by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(NexScorePalette.Background)) {
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        if (!state.pluginEnabled) {
            NexScoreTopBar(title = stringResource(R.string.nexscore_title), isTv = isTv, onBack = onBack)
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
                    Text(stringResource(R.string.nexscore_disabled_title), color = NexScorePalette.TextPrimary, fontSize = if (isTv) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.nexscore_disabled_body), color = NexScorePalette.TextSecondary, fontSize = if (isTv) 16.sp else 14.sp)
                    if (onOpenPluginSettings != null) {
                        Spacer(Modifier.height(8.dp))
                        NexScoreFocusButton(text = "Open Store & Plugins", onClick = onOpenPluginSettings, isTv = isTv)
                    }
                }
            }
            return@Column
        }

        when (val gameId = state.activeGameId) {
            null -> {
                NexScoreTopBar(
                    title = stringResource(R.string.nexscore_title),
                    subtitle = if (state.room.roomCode.isNotBlank()) "Room ${state.room.roomCode} · ${state.room.status.name}" else stringResource(R.string.nexscore_subtitle),
                    isTv = isTv,
                    onBack = onBack,
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (state.statusMessage.isNotBlank()) NexScoreBadge(state.statusMessage, NexScorePalette.Emerald)
                            NexScoreFocusButton(if (state.sfxEnabled) "SFX ON" else "SFX", { controller.setSfxEnabled(!state.sfxEnabled) }, isTv = false, outlined = !state.sfxEnabled)
                            NexScoreFocusButton(if (state.hapticsEnabled) "Hapt" else "Hapt Off", { controller.setHapticsEnabled(!state.hapticsEnabled) }, isTv = false, outlined = !state.hapticsEnabled)
                            NexScoreFocusButton("Rules", { showRules = true }, isTv = false, outlined = true)
                            NexScoreFocusButton("Backup", { showBackup = true }, isTv = false, outlined = true)
                        }
                    },
                )
                state.activeSave?.let { save ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NexScoreBadge("Resume: ${save.title} · ${save.summary}", NexScorePalette.Amber)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NexScoreFocusButton("Resume", controller::resumeActiveGame, isTv = false, containerColor = NexScorePalette.Emerald)
                            NexScoreFocusButton("Dismiss", controller::clearActiveSave, isTv = false, outlined = true)
                        }
                    }
                }
                HubTabBar(active = state.activeTab, isTv = isTv, onSelect = controller::selectTab)
                when (state.activeTab) {
                    NexScoreHubTab.HUB -> HubCatalogGrid(controller, state, isTv)
                    NexScoreHubTab.PLAYERS -> PlayersPanel(controller, state, isTv)
                    NexScoreHubTab.HISTORY -> HistoryPanel(controller, state, isTv)
                    NexScoreHubTab.LEADERBOARD -> LeaderboardPanel(state, isTv)
                    NexScoreHubTab.CAREER -> CareerPanel(controller, state, isTv)
                    NexScoreHubTab.ROOM -> MultiplayerRoomPanel(controller, state, isTv)
                }
            }
            "sudoku" -> NexScoreSudokuScreen(controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
            "sipdeck", "buzztap", "wayquest", "factquest" -> NexScoreDeckScreen(gameId = gameId, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
            "wizard_digital", "qwixx_digital", "kniffel_digital", "arschloch_digital",
            "phase10_digital", "romme_digital", "schafkopf_digital",
            -> NexScoreDigitalScreen(gameId = gameId, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
            "volleyball", "volleyball_beach" -> VolleyballScoreboardView(controller, state, isTv, onBack = { controller.openGame(null) })
            else -> NexScoreScoreboardScreen(gameId = gameId, controller = controller, state = state, isTv = isTv, onBack = { controller.openGame(null) })
        }
    }
    if (state.activeGameId != null && state.room.roomCode.isNotBlank()) {
        Box(modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) {
            MultiplayerClientOverlay(
                room = state.room,
                isTv = isTv,
                onPush = { controller.broadcastStateSummary(state.activeGameId ?: "generic", controller.digitalScores(state.activeGameId ?: "")) },
                onLeave = controller::leaveRoom,
            )
        }
    }
    WinnerConfettiOverlay(trigger = state.confettiTrigger)
    state.pendingXpAward?.let { award ->
        GameEndXpOverlay(award = award, isTv = isTv, onDismiss = controller::dismissXpAward)
    }
    if (showRules) InAppRulesDialog(gameId = state.activeGameId, onDismiss = { showRules = false })
    if (showBackup) BackupExportImportDialog(controller = controller, onDismiss = { showBackup = false })
    }
}

@Composable
private fun HubTabBar(active: NexScoreHubTab, isTv: Boolean, onSelect: (NexScoreHubTab) -> Unit) {
    val tabs = listOf(
        NexScoreHubTab.HUB to stringResource(R.string.nexscore_tab_hub),
        NexScoreHubTab.PLAYERS to stringResource(R.string.nexscore_tab_players),
        NexScoreHubTab.HISTORY to stringResource(R.string.nexscore_tab_history),
        NexScoreHubTab.LEADERBOARD to stringResource(R.string.nexscore_tab_leaderboard),
        NexScoreHubTab.CAREER to "Career",
        NexScoreHubTab.ROOM to stringResource(R.string.nexscore_tab_room),
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(tabs) { (tab, label) ->
            NexScoreFocusButton(
                text = label,
                onClick = { onSelect(tab) },
                isTv = isTv,
                outlined = tab != active,
                containerColor = if (tab == active) NexScorePalette.AccentStrong else NexScorePalette.SurfaceCard,
            )
        }
    }
}

@Composable
private fun HubCatalogGrid(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    val entries = controller.catalogEntries
    var selectedCategory by remember { mutableStateOf<GameCategory?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    val filtered = remember(entries, selectedCategory, favoritesOnly, state.favorites, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        entries.filter { e ->
            (selectedCategory == null || e.category == selectedCategory) &&
                (!favoritesOnly || e.id in state.favorites) &&
                (q.isEmpty() || e.displayName.lowercase().contains(q) || e.description.lowercase().contains(q))
        }.sortedByDescending { it.id in state.favorites }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = controller::setSearchQuery,
                label = { Text("Search games…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = nexScoreTextFieldColors(),
            )
            NexScoreFocusButton(if (favoritesOnly) "★ Favs" else "☆ Favs", { favoritesOnly = !favoritesOnly }, isTv = isTv, outlined = !favoritesOnly)
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { NexScoreFocusButton("All (${entries.size})", { selectedCategory = null }, isTv = isTv, outlined = selectedCategory != null) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_scoreboards), { selectedCategory = GameCategory.SCOREBOARD }, isTv = isTv, outlined = selectedCategory != GameCategory.SCOREBOARD) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_digital), { selectedCategory = GameCategory.DIGITAL }, isTv = isTv, outlined = selectedCategory != GameCategory.DIGITAL) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_decks), { selectedCategory = GameCategory.PARTY_DECK }, isTv = isTv, outlined = selectedCategory != GameCategory.PARTY_DECK) }
            item { NexScoreFocusButton(stringResource(R.string.nexscore_cat_sudoku), { selectedCategory = GameCategory.SUDOKU }, isTv = isTv, outlined = selectedCategory != GameCategory.SUDOKU) }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (isTv) 240.dp else 160.dp),
            contentPadding = PaddingValues(if (isTv) 28.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(filtered, key = { it.id }) { entry ->
                val accent = when (entry.category) {
                    GameCategory.SCOREBOARD -> NexScorePalette.Accent
                    GameCategory.DIGITAL -> NexScorePalette.Cyan
                    GameCategory.PARTY_DECK -> NexScorePalette.Rose
                    GameCategory.SUDOKU -> NexScorePalette.Emerald
                }
                val isFav = entry.id in state.favorites
                NexScoreFocusCard(onClick = { controller.openGame(entry.id) }, isTv = isTv, accentColor = accent) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(entry.emoji, fontSize = if (isTv) 26.sp else 20.sp)
                            NexScoreBadge(entry.category.name.replace('_', ' '), accent)
                            if (entry.isAdult) NexScoreBadge("18+", NexScorePalette.Amber)
                        }
                        NexScoreFocusButton(if (isFav) "★" else "☆", { controller.toggleFavorite(entry.id) }, isTv = false, outlined = !isFav)
                    }
                    Text(entry.displayName, color = NexScorePalette.TextPrimary, fontSize = if (isTv) 18.sp else 15.sp, fontWeight = FontWeight.Bold)
                    Text(entry.description, color = NexScorePalette.TextSecondary, fontSize = if (isTv) 13.sp else 11.sp, maxLines = 2)
                    Text("${entry.minPlayers}–${entry.maxPlayers} players", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PlayersPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    var nameInput by remember { mutableStateOf("") }
    var groupInput by remember { mutableStateOf("") }
    var selectedGroupMembers by remember(state.players) { mutableStateOf(state.players.map { it.id }.toSet()) }
    var editingPlayer by remember { mutableStateOf<Player?>(null) }

    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("New player name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Add Player", {
                    controller.addPlayer(nameInput)
                    nameInput = ""
                }, isTv = isTv)
            }
        }
        items(state.players, key = { it.id }) { player ->
            NexScorePanel(isTv = isTv) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${player.emoji ?: "🎮"}  ${player.name}", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 18.sp else 15.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NexScoreFocusButton("Edit", { editingPlayer = player }, isTv = isTv, outlined = true)
                        NexScoreFocusButton("Remove", { controller.removePlayer(player.id) }, isTv = isTv, outlined = true)
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Text("Player Groups (${state.groups.size})", color = NexScorePalette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.players, key = { "grp_${it.id}" }) { p ->
                    val included = p.id in selectedGroupMembers
                    NexScoreFocusButton(
                        "${if (included) "✓ " else ""}${p.name}",
                        { selectedGroupMembers = if (included) selectedGroupMembers - p.id else selectedGroupMembers + p.id },
                        isTv = isTv,
                        outlined = !included,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = groupInput,
                    onValueChange = { groupInput = it },
                    label = { Text("Group name (${selectedGroupMembers.size} selected)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Save Group", {
                    controller.addGroup(groupInput, selectedGroupMembers.toList())
                    groupInput = ""
                }, isTv = isTv, enabled = groupInput.isNotBlank() && selectedGroupMembers.isNotEmpty())
            }
        }
        items(state.groups, key = { it.id }) { grp ->
            val names = grp.playerIds.joinToString(", ") { controller.playerName(it) }
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${grp.name} · ${grp.playerIds.size} members", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(names, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NexScoreFocusButton("Load Roster", { controller.loadGroupIntoRoster(grp.id) }, isTv = isTv, containerColor = NexScorePalette.Cyan)
                        NexScoreFocusButton("Delete", { controller.deleteGroup(grp.id) }, isTv = isTv, outlined = true)
                    }
                }
            }
        }
    }

    editingPlayer?.let { p ->
        var editName by remember(p.id) { mutableStateOf(p.name) }
        var editEmoji by remember(p.id) { mutableStateOf(p.emoji ?: "🎮") }
        AlertDialog(
            onDismissRequest = { editingPlayer = null },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Edit Player", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text("Name") }, singleLine = true, colors = nexScoreTextFieldColors())
                    OutlinedTextField(value = editEmoji, onValueChange = { editEmoji = it.take(2) }, label = { Text("Emoji") }, singleLine = true, colors = nexScoreTextFieldColors())
                }
            },
            confirmButton = {
                NexScoreFocusButton("Save", {
                    controller.updatePlayer(p.id, editName, emoji = editEmoji.ifBlank { "🎮" })
                    editingPlayer = null
                })
            },
            dismissButton = { NexScoreFocusButton("Cancel", { editingPlayer = null }, outlined = true) },
        )
    }
}

@Composable
private fun HistoryPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.sessions.isEmpty()) {
            item { Text("No saved game sessions yet. Finish a scoreboard to record history.", color = NexScorePalette.TextSecondary) }
        }
        items(state.sessions, key = { it.id }) { session ->
            NexScorePanel(isTv = isTv) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(session.gameType.uppercase(), color = NexScorePalette.Accent, fontWeight = FontWeight.Bold)
                    Text(session.startTimeIso.take(16), color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                }
                val line = session.scores.entries.joinToString(" · ") { (pid, sc) -> "${controller.playerName(pid)}: $sc" }
                Text(line, color = NexScorePalette.TextPrimary, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun LeaderboardPanel(state: NexScoreUiState, isTv: Boolean) {
    LazyColumn(
        contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.leaderboards.isEmpty()) {
            item { Text("No leaderboard entries yet. Save a game session to rank players.", color = NexScorePalette.TextSecondary) }
        }
        state.leaderboards.forEach { (gameType, rows) ->
            item(key = gameType) {
                NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
                    Text(gameType.uppercase(), color = NexScorePalette.Emerald, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    rows.forEachIndexed { idx, entry ->
                        Text("#${idx + 1}  ${entry.playerName}  ·  ${entry.wins}W/${entry.gamesPlayed}G  ·  Best ${entry.bestScore}  ·  Total ${entry.totalScore}", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiplayerRoomPanel(controller: NexScoreController, state: NexScoreUiState, isTv: Boolean) {
    var codeInput by remember { mutableStateOf("") }
    var wsInput by remember { mutableStateOf(state.room.hubWsUrl) }
    Column(
        modifier = Modifier.fillMaxSize().padding(if (isTv) 28.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
            Text("5-Digit Hub Room Sync", color = NexScorePalette.TextPrimary, fontSize = if (isTv) 20.sp else 16.sp, fontWeight = FontWeight.Bold)
            Text("Status: ${state.room.status.name}  |  Code: ${state.room.roomCode.ifBlank { "—" }}", color = NexScorePalette.Emerald, fontWeight = FontWeight.SemiBold)
            if (state.room.peers.isNotEmpty()) {
                Text("Peers: ${state.room.peers.joinToString(", ")}", color = NexScorePalette.TextPrimary, fontSize = 12.sp)
            }
            if (state.room.lastEvent.isNotBlank()) {
                Text(state.room.lastEvent, color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = wsInput,
            onValueChange = { wsInput = it },
            label = { Text("Hub Base or WS URL (https://... or wss://...)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = nexScoreTextFieldColors(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            NexScoreFocusButton(stringResource(R.string.nexscore_room_host), { controller.hostRoom(wsInput) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
            OutlinedTextField(
                value = codeInput,
                onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) codeInput = it },
                label = { Text(stringResource(R.string.nexscore_room_code_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = nexScoreTextFieldColors(),
            )
            NexScoreFocusButton(stringResource(R.string.nexscore_room_join), { controller.joinRoom(codeInput, wsInput) }, isTv = isTv)
            NexScoreFocusButton("Hub Sync", controller::syncWithHub, isTv = isTv, outlined = true)
            if (state.room.roomCode.isNotBlank()) {
                NexScoreFocusButton("Push State", {
                    controller.broadcastStateSummary("volleyball", mapOf("teamA" to state.volleyball.currentSet.scoreA, "teamB" to state.volleyball.currentSet.scoreB))
                }, isTv = isTv, outlined = true)
                NexScoreFocusButton(stringResource(R.string.nexscore_room_leave), controller::leaveRoom, isTv = isTv, outlined = true)
            }
        }
        if (state.hubSyncStatus.isNotBlank()) {
            NexScoreBadge("Sync: ${state.hubSyncStatus}", NexScorePalette.Cyan)
        }
    }
}
