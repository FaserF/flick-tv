// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopNexScoreState
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.NexScoreSection
import de.faserf.nexscore.core.GameCategory
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DeckType
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuVariant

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
    val tabs = listOf(
        NexScoreSection.CATALOG to tr("desk_ns_tab_catalog"),
        NexScoreSection.PLAYERS to tr("desk_ns_tab_players"),
        NexScoreSection.SCOREBOARDS to tr("desk_ns_tab_scoreboards"),
        NexScoreSection.SUDOKU to tr("desk_ns_tab_sudoku"),
        NexScoreSection.PARTY_DECKS to tr("desk_ns_tab_decks"),
        NexScoreSection.DIGITAL to tr("desk_ns_tab_digital"),
        NexScoreSection.HUB_SYNC to tr("desk_ns_tab_hub"),
    )

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("desk_ns_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            Text(tr("desk_ns_subtitle"), style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((section, label) in tabs) {
                ProviderPill(label = label, selected = ui.activeSection == section, onClick = { ns.selectSection(section) })
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (ui.activeSection) {
                    NexScoreSection.CATALOG -> CatalogSection(ui, ns)
                    NexScoreSection.PLAYERS -> PlayersSection(ui, ns)
                    NexScoreSection.SCOREBOARDS -> ScoreboardsSection(ui, ns)
                    NexScoreSection.SUDOKU -> SudokuSection(ui, ns)
                    NexScoreSection.PARTY_DECKS -> PartyDecksSection(ui, ns)
                    NexScoreSection.DIGITAL -> DigitalSection(ui, ns)
                    NexScoreSection.HUB_SYNC -> HubSyncSection(ui, ns)
                }
            }
        }
        if (ui.statusMessage.isNotBlank()) {
            Text(ui.statusMessage, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }
    }
}

@Composable
private fun CatalogSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ProviderPill("All", ui.selectedCategory == null) { ns.selectCategory(null) }
        GameCategory.entries.forEach { cat ->
            ProviderPill(cat.name, ui.selectedCategory == cat) { ns.selectCategory(cat) }
        }
    }
    val items = ui.catalog.filter { ui.selectedCategory == null || it.category == ui.selectedCategory }
    items.forEach { entry ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${entry.emoji} ${entry.displayName}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                Text("${entry.category.name} · ${entry.minPlayers}-${entry.maxPlayers} players · ${entry.description}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
            }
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

@Composable
private fun PlayersSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    var name by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(tr("desk_ns_player_name")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(enabled = name.isNotBlank(), onClick = { ns.addPlayer(name); name = "" }) { Text(tr("desk_ns_add_player")) }
    }
    ui.players.forEach { p ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${p.emoji ?: "👤"} ${p.name}", color = DesktopColors.TextPrimary)
            OutlinedButton(onClick = { ns.removePlayer(p.id) }) { Text("Remove") }
        }
    }
    Text("Sessions: ${ui.sessions.size}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    ui.leaderboards.forEach { (game, entries) ->
        Text("$game: " + entries.take(3).joinToString(", ") { "${it.playerName} (${it.wins}W/${it.totalScore})" }, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    }
}

@Composable
private fun ScoreboardsSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DesktopNexScoreController.SCOREBOARD_IDS.forEach { id ->
            ProviderPill(id, ui.selectedScoreboardId == id) { ns.selectScoreboard(id) }
        }
    }
    Text(ui.activeScoreboardSummary, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    if (ui.selectedScoreboardId.startsWith("volleyball")) {
        val vb = ui.volleyballState
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VolleyballRuleSet.entries.forEach { rs ->
                ProviderPill(rs.name, vb.ruleSet == rs) { ns.setupVolleyball(rs, vb.teamAName, vb.teamBName) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(vb.teamAName, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("${vb.currentSet.scoreA}", style = MaterialTheme.typography.headlineMedium, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { ns.addVolleyballPoint(VolleyballScoreEngine.TEAM_A) }) { Text("+1") }
                    OutlinedButton(onClick = { ns.removeVolleyballPoint(VolleyballScoreEngine.TEAM_A) }) { Text("-1") }
                    OutlinedButton(onClick = { ns.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_A) }) { Text(tr("desk_ns_timeout")) }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(vb.teamBName, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("${vb.currentSet.scoreB}", style = MaterialTheme.typography.headlineMedium, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { ns.addVolleyballPoint(VolleyballScoreEngine.TEAM_B) }) { Text("+1") }
                    OutlinedButton(onClick = { ns.removeVolleyballPoint(VolleyballScoreEngine.TEAM_B) }) { Text("-1") }
                    OutlinedButton(onClick = { ns.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_B) }) { Text(tr("desk_ns_timeout")) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vb.pendingSideSwitch) {
                Button(onClick = { ns.confirmVolleyballSideSwitch() }) { Text(tr("desk_ns_confirm_switch")) }
            }
            OutlinedButton(onClick = { ns.undoVolleyball() }) { Text(tr("desk_ns_undo")) }
            OutlinedButton(onClick = { ns.buildVolleyballReport() }) { Text(tr("desk_ns_report")) }
        }
        if (ui.volleyballReportSummary.isNotBlank()) {
            Text(ui.volleyballReportSummary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }
    } else {
        ui.activeScoreboardScores.forEach { (pid, sc) ->
            Text("$pid: $sc", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary)
        }
        Button(onClick = { ns.recordScoreboardSamplePoint() }) { Text("Log Round") }
    }
}

@Composable
private fun SudokuSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val board = ui.sudokuState
    var shareInput by remember(ui.sudokuShareCode) { mutableStateOf(ui.sudokuShareCode) }
    var selectedCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SudokuVariant.entries.forEach { v ->
            ProviderPill(v.name, board.variant == v) { ns.newSudoku(v, board.difficulty) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SudokuDifficulty.entries.forEach { d ->
            ProviderPill(d.name, board.difficulty == d) { ns.newSudoku(board.variant, d) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { ns.loadCampaignLevel(ui.selectedCampaignLevel - 1) }) { Text("<") }
        Text("${tr("desk_ns_campaign")} ${ui.selectedCampaignLevel}/${SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size}", color = DesktopColors.TextPrimary)
        OutlinedButton(onClick = { ns.loadCampaignLevel(ui.selectedCampaignLevel + 1) }) { Text(">") }
        OutlinedButton(onClick = { ns.toggleSudokuNotes() }) { Text(if (board.notesMode) "${tr("desk_ns_notes")}: ON" else "${tr("desk_ns_notes")}: OFF") }
        Button(onClick = { ns.requestSudokuHint() }) { Text(tr("desk_ns_hint")) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val sz = board.variant.size
        for (r in 0 until sz) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (c in 0 until sz) {
                    val idx = r * sz + c
                    val cell = board.grid[idx]
                    val isSel = selectedCell == (r to c)
                    val isHint = board.highlightedHintCell == idx
                    val borderColor = when {
                        isSel -> DesktopColors.Accent
                        isHint -> DesktopColors.AccentSecondary
                        else -> DesktopColors.Border
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(if (cell.isOriginal) DesktopColors.SurfaceElevated else DesktopColors.SurfaceGlass)
                            .border(1.dp, borderColor)
                            .clickable { selectedCell = r to c },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (cell.currentValue > 0) cell.currentValue.toString() else "",
                            fontWeight = if (cell.isOriginal) FontWeight.Bold else FontWeight.Normal,
                            color = if (cell.isError) DesktopColors.Danger else DesktopColors.TextPrimary,
                        )
                    }
                }
            }
        }
    }
    selectedCell?.let { (r, c) ->
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..board.variant.size).forEach { v ->
                OutlinedButton(onClick = { ns.placeSudokuValue(r, c, v) }) { Text("$v") }
            }
            OutlinedButton(onClick = { ns.placeSudokuValue(r, c, 0) }) { Text("X") }
        }
    }
    if (ui.sudokuHintText.isNotBlank()) {
        Text(ui.sudokuHintText, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = shareInput,
            onValueChange = { shareInput = it },
            label = { Text(tr("desk_ns_share_code")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { ns.importSudokuShareCode(shareInput) }) { Text(tr("desk_ns_load_code")) }
    }
}

@Composable
private fun PartyDecksSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        DeckType.entries.forEach { dt -> ProviderPill(dt.name, ui.activeDeckType == dt) { ns.selectDeck(dt) } }
        DeckLanguage.entries.forEach { dl -> ProviderPill(dl.name, ui.deckLanguage == dl) { ns.setDeckLanguage(dl) } }
    }
    if (ui.deckCardTitle.isNotBlank()) {
        Text(ui.deckCardTitle, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        Text(ui.deckCardSubtitle, color = DesktopColors.TextPrimary)
    }
    Text("Drawn: ${ui.deckCardCount}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { ns.drawDeckCard() }) { Text(tr("desk_ns_draw_card")) }
        OutlinedButton(onClick = { ns.completeDeckCard(false) }) { Text(tr("desk_ns_done_card")) }
        OutlinedButton(onClick = { ns.completeDeckCard(true) }) { Text(tr("desk_ns_skip_card")) }
        OutlinedButton(onClick = { ns.undoDeck() }) { Text(tr("desk_ns_undo")) }
    }
}

@Composable
private fun DigitalSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        DesktopNexScoreController.DIGITAL_IDS.forEach { id ->
            ProviderPill(id, ui.selectedDigitalId == id) { ns.selectDigitalGame(id) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BotDifficulty.entries.forEach { d -> ProviderPill(d.name, ui.botDifficulty == d) { ns.setBotDifficulty(d) } }
    }
    Text("Round ${ui.digitalRound} · Phase: ${ui.digitalPhase}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
    ui.digitalScores.forEach { (pid, sc) ->
        Text("$pid: $sc", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { ns.stepDigitalBotTurn() }) { Text(tr("desk_ns_step_bot")) }
        OutlinedButton(onClick = { ns.resetDigitalGame() }) { Text(tr("desk_ns_reset")) }
    }
}

@Composable
private fun HubSyncSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    var code by remember(ui.hubRoomCode) { mutableStateOf(ui.hubRoomCode) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase() },
            label = { Text(tr("desk_ns_room_code")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        if (ui.hubConnected) {
            OutlinedButton(onClick = { ns.disconnectHubRoom() }) { Text(tr("desk_ns_disconnect")) }
        } else {
            Button(onClick = { ns.connectHubRoom(code) }) { Text(tr("desk_ns_connect")) }
        }
    }
    Text(ui.hubStatus, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
}
