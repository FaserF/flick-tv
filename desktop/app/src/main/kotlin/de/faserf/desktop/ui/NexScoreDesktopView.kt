// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopNexScoreState
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.NexScoreSection
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.decks.DeckType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Compose Desktop UI for NexScore, gated by `pluginHost.isPluginActive("nexscore")`. */
@Composable
fun NexScoreDesktopView(controller: DesktopAppController) {
    if (!controller.pluginHost.isPluginActive("nexscore")) {
        GlassCard(modifier = Modifier.padding(24.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("desk_plugin_nexscore_disabled"), color = DesktopColors.TextMuted)
                OutlinedButton(onClick = { controller.navigate(DesktopRoute.STORE) }) {
                    Text(tr("desk_store_tab_plugins"))
                }
            }
        }
        return
    }

    val ns = controller.nexScore
    val ui by ns.state.collectAsState()
    var rulesGameId by remember { mutableStateOf<String?>(null) }
    val tabs = listOf(
        NexScoreSection.CATALOG to tr("desk_ns_tab_catalog"),
        NexScoreSection.PLAYERS to tr("desk_ns_tab_players"),
        NexScoreSection.SCOREBOARDS to tr("desk_ns_tab_scoreboards"),
        NexScoreSection.SUDOKU to tr("desk_ns_tab_sudoku"),
        NexScoreSection.PARTY_DECKS to tr("desk_ns_tab_decks"),
        NexScoreSection.DIGITAL to tr("desk_ns_tab_digital"),
        NexScoreSection.CAREER to "Career",
        NexScoreSection.HUB_SYNC to tr("desk_ns_tab_hub"),
    )

    ui.activeAwardPopup?.let { popup -> GameEndAwardDialog(popup) { ns.dismissAwardPopup() } }
    rulesGameId?.let { gid -> RulesHelpDialog(gid) { rulesGameId = null } }

    FaserfScrollableColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("desk_ns_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Text(tr("desk_ns_subtitle"), style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProviderPill(if (ui.sfxEnabled) "SFX ON" else "SFX OFF", ui.sfxEnabled) { ns.setSfxEnabled(!ui.sfxEnabled) }
                ProviderPill(if (ui.ttsEnabled) "TTS ON" else "TTS OFF", ui.ttsEnabled) { ns.setTtsEnabled(!ui.ttsEnabled) }
                OutlinedButton(onClick = { rulesGameId = ui.selectedScoreboardId }) { Text("Rules") }
            }
        }
        ui.winnerConfettiName?.let { winner -> WinnerConfettiOverlay(winner) { ns.dismissWinnerConfetti() } }
        if (ui.activeSaves.isNotEmpty()) {
            val latest = ui.activeSaves.first()
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Resume saved game: ${latest.label}", color = DesktopColors.Accent, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { ns.resumeActiveSave(latest.id) }) { Text("Resume") }
                        OutlinedButton(onClick = { ns.deleteActiveSave(latest.id) }) { Text("Dismiss") }
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((section, label) in tabs) {
                ProviderPill(label = label, selected = ui.activeSection == section, onClick = { ns.selectSection(section) })
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (ui.activeSection) {
                    NexScoreSection.CATALOG -> CatalogSection(ui, ns) { rulesGameId = it }
                    NexScoreSection.PLAYERS -> PlayersSection(ui, ns)
                    NexScoreSection.SCOREBOARDS -> ScoreboardsSection(ui, ns)
                    NexScoreSection.SUDOKU -> SudokuSection(ui, ns)
                    NexScoreSection.PARTY_DECKS -> PartyDecksSection(ui, ns)
                    NexScoreSection.DIGITAL -> DigitalSection(ui, ns)
                    NexScoreSection.CAREER -> CareerSection(ui, ns)
                    NexScoreSection.HUB_SYNC -> HubSyncSection(ui, ns)
                }
            }
        }
        if (ui.statusMessage.isNotBlank()) {
            FaserfContextMenuArea(items = { desktopContextMenuItems(copyLabel = "Copy Status", copyText = ui.statusMessage) }) {
                Text(ui.statusMessage, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
        }
    }
}

@Composable
private fun CatalogSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController, onShowRules: (String) -> Unit) {
    var favOnly by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = ui.catalogSearch,
        onValueChange = { ns.setCatalogSearch(it) },
        label = { Text("Search games...") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ProviderPill("All", ui.selectedCategory == null && !favOnly) { favOnly = false; ns.selectCategory(null) }
        ProviderPill("★ Favorites (${ui.favoriteGameIds.size})", favOnly) { favOnly = !favOnly }
        GameCategory.entries.forEach { cat ->
            ProviderPill(cat.name, ui.selectedCategory == cat) { favOnly = false; ns.selectCategory(cat) }
        }
    }
    val q = ui.catalogSearch.trim().lowercase()
    val items = ui.catalog.filter {
        (!favOnly || it.id in ui.favoriteGameIds) &&
            (ui.selectedCategory == null || it.category == ui.selectedCategory) &&
            (q.isEmpty() || it.displayName.lowercase().contains(q) || it.description.lowercase().contains(q) || it.id.lowercase().contains(q))
    }
    items.forEach { entry ->
        val isFav = entry.id in ui.favoriteGameIds
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${entry.emoji} ${entry.displayName}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                Text("${entry.category.name} · ${entry.minPlayers}-${entry.maxPlayers} players · ${entry.description}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { ns.toggleFavorite(entry.id) }) { Text(if (isFav) "★" else "☆") }
                OutlinedButton(onClick = { onShowRules(entry.id) }) { Text("?") }
                OutlinedButton(onClick = {
                    when (entry.category) {
                        GameCategory.SCOREBOARD -> { ns.selectScoreboard(entry.id); ns.selectSection(NexScoreSection.SCOREBOARDS) }
                        GameCategory.SUDOKU -> ns.selectSection(NexScoreSection.SUDOKU)
                        GameCategory.PARTY_DECK -> {
                            DeckType.entries.firstOrNull { it.name.equals(entry.id, ignoreCase = true) }?.let(ns::selectDeck)
                            ns.selectSection(NexScoreSection.PARTY_DECKS)
                        }
                        GameCategory.DIGITAL -> { ns.selectDigitalGame(entry.id); ns.selectSection(NexScoreSection.DIGITAL) }
                    }
                }) { Text("Open") }
            }
        }
    }
}

@Composable
private fun PlayersSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    var name by remember { mutableStateOf("") }
    var editingPlayerId by remember { mutableStateOf<String?>(null) }
    var groupName by remember { mutableStateOf("") }
    var editingGroupId by remember { mutableStateOf<String?>(null) }
    val selectedMembers = remember { mutableStateListOf<String>() }
    var backupJsonInput by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Text("Players", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(if (editingPlayerId == null) tr("desk_ns_player_name") else "Rename Player") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(enabled = name.isNotBlank(), onClick = {
            val pid = editingPlayerId
            if (pid == null) ns.addPlayer(name) else ns.editPlayer(pid, name)
            name = ""; editingPlayerId = null
        }) { Text(if (editingPlayerId == null) tr("desk_ns_add_player") else "Save Name") }
        if (editingPlayerId != null) OutlinedButton(onClick = { editingPlayerId = null; name = "" }) { Text("Cancel") }
    }
    ui.players.forEach { p ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${p.emoji ?: "👤"} ${p.name}", color = DesktopColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { editingPlayerId = p.id; name = p.name }) { Text("Edit") }
                OutlinedButton(onClick = { ns.removePlayer(p.id); selectedMembers.remove(p.id) }) { Text("Remove") }
            }
        }
    }

    Text("Groups", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = groupName,
            onValueChange = { groupName = it },
            label = { Text(if (editingGroupId == null) "New Group Name" else "Edit Group Name") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(enabled = groupName.isNotBlank(), onClick = {
            val targetId = editingGroupId
            if (targetId == null) ns.addGroup(groupName, selectedMembers.toList())
            else ns.updateGroup(targetId, groupName, selectedMembers.toList())
            groupName = ""; editingGroupId = null; selectedMembers.clear()
        }) { Text(if (editingGroupId == null) "Create Group" else "Update") }
        if (editingGroupId != null) OutlinedButton(onClick = { editingGroupId = null; groupName = ""; selectedMembers.clear() }) { Text("Cancel") }
    }
    if (ui.players.isNotEmpty()) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ui.players.forEach { p ->
                val sel = p.id in selectedMembers
                ProviderPill(p.name, sel) { if (sel) selectedMembers.remove(p.id) else selectedMembers.add(p.id) }
            }
        }
    }
    ui.groups.forEach { g ->
        val members = g.playerIds.joinToString(", ") { ns.playerName(it) }.ifBlank { "No members" }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(g.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                Text(members, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { ns.loadGroupIntoRoster(g.id) }) { Text("Load") }
                OutlinedButton(onClick = { editingGroupId = g.id; groupName = g.name; selectedMembers.clear(); selectedMembers.addAll(g.playerIds) }) { Text("Edit") }
                OutlinedButton(onClick = { ns.removeGroup(g.id) }) { Text("Delete") }
            }
        }
    }

    Text("History (${ui.sessions.size})", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 6.dp))
    if (ui.sessions.isEmpty()) {
        Text("No saved sessions yet. Use 'Save Session' in Scoreboards or Digital AI.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    } else {
        ui.sessions.asReversed().take(12).forEach { sess ->
            val scoreStr = sess.scores.entries.joinToString(", ") { "${ns.playerName(it.key)}: ${it.value}" }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${sess.gameType} · ${sess.startTimeIso.take(16).replace('T', ' ')} · $scoreStr", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { ns.deleteSession(sess.id, syncHub = ui.hubOptions.enableMultiplayerSync) } }) { Text("Delete") }
            }
        }
    }

    if (ui.leaderboards.isNotEmpty()) {
        Text("Leaderboards", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 6.dp))
        ui.leaderboards.forEach { (game, entries) ->
            Text("$game: " + entries.take(5).joinToString(", ") { "${it.playerName} (${it.wins}W/${it.totalScore})" }, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }
    }

    Text("JSON Backup & Export", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, modifier = Modifier.padding(top = 6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { scope.launch(Dispatchers.IO) { ns.exportBackupJson() } }) { Text("Export Backup JSON") }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { ns.exportScorecardPng() } }) { Text("Export Scorecard PNG") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = backupJsonInput, onValueChange = { backupJsonInput = it }, label = { Text("Paste backup JSON to import") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(enabled = backupJsonInput.isNotBlank(), onClick = { if (ns.importBackupJson(backupJsonInput)) backupJsonInput = "" }) { Text("Import") }
    }
}

@Composable
private fun HubSyncSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    var code by remember(ui.hubRoomCode) { mutableStateOf(ui.hubRoomCode) }
    var stateNote by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Text("Hub Cloud Sync (LWW + Tombstones)", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { scope.launch(Dispatchers.IO) { ns.syncWithHub() } }) { Text("Sync Now") }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { ns.refreshHubOptions() } }) { Text("Refresh Options") }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { ns.refreshHubRooms() } }) { Text("List Rooms") }
        Text(ui.hubSyncStatus, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    }
    val o = ui.hubOptions
    Text(
        "Options: lang=${o.defaultLanguage.name} · 18+=${o.adultModeEnabled} · tts=${o.enableTts} · sync=${o.enableMultiplayerSync} · gamification=${o.gamificationEnabled}" +
            if (o.hubWsUrl.isNotBlank()) " · ws=${o.hubWsUrl}" else "",
        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextSubtle,
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(5) }, label = { Text("${tr("desk_ns_room_code")} (5 digits)") }, singleLine = true, modifier = Modifier.weight(1f))
        if (ui.hubConnected) {
            OutlinedButton(onClick = { ns.disconnectHubRoom() }) { Text(tr("desk_ns_disconnect")) }
        } else {
            Button(onClick = { scope.launch(Dispatchers.IO) { ns.hostHubRoom() } }) { Text("Host Room") }
            Button(enabled = code.length == 5, onClick = { scope.launch(Dispatchers.IO) { ns.joinHubRoom(code) } }) { Text("Join") }
            OutlinedButton(enabled = code.length == 5, onClick = { ns.connectHubRoom(code) }) { Text(tr("desk_ns_connect")) }
        }
    }
    Text("Status: ${ui.hubStatus}" + if (ui.hubRoomCode.isNotBlank()) " · Room ${ui.hubRoomCode}${if (ui.hubIsHost) " (Host)" else ""}" else "", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    if (ui.hubAvailableRooms.isNotEmpty()) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ui.hubAvailableRooms.forEach { rc ->
                OutlinedButton(onClick = { code = rc; scope.launch(Dispatchers.IO) { ns.joinHubRoom(rc) } }) { Text("Join $rc") }
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { ns.closeHubRoom(rc) } }) { Text("Close $rc") }
            }
        }
    }
    if (ui.hubPeers.isNotEmpty()) Text("Peers: ${ui.hubPeers.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary)
    if (ui.hubLastEvent.isNotBlank()) Text("Last event: ${ui.hubLastEvent}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextSubtle)
    if (ui.hubConnected) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = stateNote, onValueChange = { stateNote = it }, label = { Text("Sync note / state_updated") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = stateNote.isNotBlank(), onClick = { ns.sendHubStateUpdate(JSONObject().put("note", stateNote).put("scoreboard", ui.selectedScoreboardId)); stateNote = "" }) { Text("Send Update") }
        }
        Text("Remote state: ${ui.hubRemoteStateJson}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    }
}
