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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopNexScoreState
import de.faserf.nexscore.decks.BuzzTapCategory
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DeckType
import de.faserf.nexscore.decks.DrinkIntensity
import de.faserf.nexscore.decks.FactQuestCategory
import de.faserf.nexscore.decks.SipDeckCategory
import de.faserf.nexscore.decks.SipDeckTaskTag
import de.faserf.nexscore.decks.WayQuestCategory
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.sudoku.SudokuBotDifficulty
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import kotlinx.coroutines.delay
import java.awt.Desktop
import java.net.URI

@Composable
internal fun SudokuSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val board = ui.sudokuState
    var shareInput by remember(ui.sudokuShareCode) { mutableStateOf(ui.sudokuShareCode) }
    var showTutorial by remember { mutableStateOf(false) }
    var showCustom by remember { mutableStateOf(false) }
    var customDigits by remember { mutableStateOf("") }
    if (showTutorial) SudokuTutorialDialog { showTutorial = false }

    LaunchedEffect(board.isFinished, board.mode) {
        while (!board.isFinished) {
            delay(1000L)
            ns.tickSudokuTimer()
        }
    }

    val (bgColor, cellBg, themeAccent) = when (board.theme) {
        SudokuTheme.AETHER -> Triple(DesktopColors.SurfaceGlass, DesktopColors.SurfaceElevated, DesktopColors.Accent)
        SudokuTheme.ZEN -> Triple(Color(0xFF0E1B16), Color(0xFF172B23), Color(0xFF34D399))
        SudokuTheme.MIDNIGHT -> Triple(Color(0xFF05070D), Color(0xFF101522), Color(0xFF38BDF8))
        SudokuTheme.CYBERPUNK -> Triple(Color(0xFF14091E), Color(0xFF261238), Color(0xFFF43F5E))
    }
    val mp = ui.sudokuMultiplayerState
    val timerLabel = if (board.mode == SudokuMode.TIME_ATTACK) {
        val left = (ui.sudokuTimeAttackLimitSeconds - ui.sudokuElapsedSeconds).coerceAtLeast(0)
        "⏱ -${left / 60}:${(left % 60).toString().padStart(2, '0')}"
    } else "⏱ ${ui.sudokuElapsedSeconds / 60}:${(ui.sudokuElapsedSeconds % 60).toString().padStart(2, '0')}"

    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SudokuVariant.entries.forEach { v -> ProviderPill(v.name, board.variant == v) { ns.newSudoku(v, board.difficulty) } }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SudokuMode.entries.forEach { m -> ProviderPill(m.name, board.mode == m) { ns.setSudokuMode(m) } }
        SudokuTheme.entries.forEach { t -> ProviderPill(t.name, board.theme == t) { ns.setSudokuTheme(t) } }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SudokuDifficulty.entries.forEach { d -> ProviderPill(d.name, board.difficulty == d) { ns.newSudoku(board.variant, d) } }
        OutlinedButton(onClick = { ns.startDailySudoku() }) { Text("Daily") }
        OutlinedButton(onClick = { showTutorial = true }) { Text("Tutorial") }
        OutlinedButton(onClick = { showCustom = !showCustom }) { Text("Custom") }
    }
    if (showCustom) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = customDigits, onValueChange = { customDigits = it }, label = { Text("${board.variant.totalCells} digits (0 or . for blank)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { if (ns.createCustomSudoku(board.variant, customDigits)) showCustom = false }) { Text("Load") }
        }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { ns.loadCampaignLevel(ui.selectedCampaignLevel - 1) }) { Text("<") }
        val doneMark = if (ui.selectedCampaignLevel in ui.sudokuCompletedCampaignLevels) " ✓" else ""
        Text("${tr("desk_ns_campaign")} ${ui.selectedCampaignLevel}/${SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size}$doneMark", color = DesktopColors.TextPrimary)
        OutlinedButton(onClick = { ns.loadCampaignLevel(ui.selectedCampaignLevel + 1) }) { Text(">") }
        OutlinedButton(enabled = ui.sudokuCanUndo, onClick = { ns.undoSudoku() }) { Text(tr("desk_ns_undo")) }
        OutlinedButton(enabled = ui.sudokuCanRedo, onClick = { ns.redoSudoku() }) { Text("Redo") }
        OutlinedButton(onClick = { ns.toggleSudokuNotes() }) { Text(if (board.notesMode) "${tr("desk_ns_notes")}: ON" else "${tr("desk_ns_notes")}: OFF") }
        Button(onClick = { ns.requestSudokuHint() }) { Text(tr("desk_ns_hint")) }
    }
    Text(
        "$timerLabel · Mistakes: ${board.mistakes}/${board.maxMistakes} · Stats: ${ui.sudokuStats.gamesWon}/${ui.sudokuStats.gamesPlayed}W · Streak ${ui.sudokuStats.currentStreak} (Best ${ui.sudokuStats.longestStreak}) · Campaign ${ui.sudokuCompletedCampaignLevels.size}/20",
        style = MaterialTheme.typography.bodySmall,
        color = if (board.mistakes >= board.maxMistakes) DesktopColors.Danger else DesktopColors.TextMuted,
    )
    // Co-op / Competitive / Vs-Bots Multiplayer Bar
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SudokuMultiplayerMode.entries.forEach { m -> ProviderPill("MP:${m.name}", ui.sudokuMpMode == m) { ns.startSudokuMultiplayer(m, ui.sudokuMpVsBots, ui.sudokuMpBotDifficulty) } }
        ProviderPill(if (ui.sudokuMpVsBots) "Vs Bot" else "Pass-Play", ui.sudokuMpVsBots) { ns.startSudokuMultiplayer(ui.sudokuMpMode, !ui.sudokuMpVsBots, ui.sudokuMpBotDifficulty) }
        SudokuBotDifficulty.entries.forEach { bd -> ProviderPill(bd.name, ui.sudokuMpBotDifficulty == bd) { ns.startSudokuMultiplayer(ui.sudokuMpMode, ui.sudokuMpVsBots, bd) } }
        if (mp != null && mp.isVsBots && !mp.isFinished) OutlinedButton(onClick = { ns.stepSudokuBotMove() }) { Text("Bot Move") }
    }
    if (mp != null) {
        Text("MP ${mp.mode.name}: " + mp.players.joinToString(" · ") { "${it.displayName} ${it.score}pts (${it.cellsFilled})" }, style = MaterialTheme.typography.bodySmall, color = DesktopColors.AccentSecondary)
    }

    Column(modifier = Modifier.background(bgColor).padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val sz = board.variant.size
        for (r in 0 until sz) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (c in 0 until sz) {
                    val idx = r * sz + c
                    val cell = board.grid[idx]
                    val isSel = board.selectedRow == r && board.selectedCol == c
                    val isHint = board.highlightedHintCell == idx
                    val isDiag = board.variant.hasDiagonals && (r == c || r == sz - 1 - c)
                    val isHyper = board.variant.hasHyperWindows && SudokuSolverAndAnalyzer.getHyperRegion(r, c) != null
                    val attrHex = mp?.filledByColor(r, c)
                    val attrColor = attrHex?.removePrefix("#")?.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
                    val bg = when {
                        isSel -> themeAccent.copy(alpha = 0.42f)
                        isHint -> DesktopColors.Warning.copy(alpha = 0.35f)
                        attrColor != null -> attrColor.copy(alpha = 0.28f)
                        isHyper -> themeAccent.copy(alpha = 0.18f)
                        isDiag -> DesktopColors.Accent.copy(alpha = 0.16f)
                        cell.isOriginal -> DesktopColors.SurfaceHighlight
                        else -> cellBg
                    }
                    Box(
                        modifier = Modifier.size(36.dp).background(bg).border(if (isSel) 2.dp else 1.dp, if (isSel) themeAccent else DesktopColors.Border).clickable { ns.selectSudokuCell(r, c) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val txt = when { cell.currentValue > 0 -> cell.currentValue.toString(); cell.notes.isNotEmpty() -> cell.notes.sorted().joinToString(""); else -> "" }
                        Text(txt, fontSize = if (cell.currentValue > 0) 14.sp else 9.sp, fontWeight = if (cell.isOriginal) FontWeight.Bold else FontWeight.Normal, color = when { cell.isError -> DesktopColors.Danger; cell.currentValue > 0 -> DesktopColors.TextPrimary; else -> DesktopColors.TextMuted })
                    }
                }
            }
        }
    }
    val sr = board.selectedRow; val sc = board.selectedCol
    if (sr != null && sc != null) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..board.variant.size).forEach { v -> OutlinedButton(onClick = { if (mp != null && !mp.isFinished) ns.placeSudokuMultiplayerMove(sr, sc, v) else ns.placeSudokuValue(sr, sc, v) }) { Text("$v") } }
            OutlinedButton(onClick = { ns.placeSudokuValue(sr, sc, 0) }) { Text("X") }
        }
    }
    if (ui.sudokuHintText.isNotBlank()) Text(ui.sudokuHintText, style = MaterialTheme.typography.bodySmall, color = DesktopColors.Warning)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = shareInput, onValueChange = { shareInput = it }, label = { Text(tr("desk_ns_share_code")) }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { ns.importSudokuShareCode(shareInput) }) { Text(tr("desk_ns_load_code")) }
    }
}

@Composable
internal fun PartyDecksSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        DeckType.entries.forEach { dt -> ProviderPill(dt.name, ui.activeDeckType == dt) { ns.selectDeck(dt) } }
        DeckLanguage.entries.forEach { dl -> ProviderPill(dl.name, ui.deckLanguage == dl) { ns.setDeckLanguage(dl) } }
        if (ui.activeDeckType == DeckType.SIPDECK || ui.activeDeckType == DeckType.BUZZTAP) {
            ProviderPill(if (ui.adultModeEnabled) "18+ ON" else "18+ OFF", ui.adultModeEnabled) { ns.setAdultModeEnabled(!ui.adultModeEnabled) }
        }
    }
    when (ui.activeDeckType) {
        DeckType.SIPDECK -> {
            val f = ui.sipDeckFilter
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DrinkIntensity.entries.forEach { i -> ProviderPill(i.name, f.intensity == i) { ns.updateSipDeckFilter(f.copy(intensity = i)) } }
                ProviderPill("2P Safe", f.twoPlayerSafeOnly) { ns.updateSipDeckFilter(f.copy(twoPlayerSafeOnly = !f.twoPlayerSafeOnly)) }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SipDeckCategory.entries.forEach { cat -> val on = cat in f.categories; ProviderPill(cat.name, on) { ns.updateSipDeckFilter(f.copy(categories = if (on && f.categories.size > 1) f.categories - cat else f.categories + cat)) } }
                SipDeckTaskTag.entries.forEach { tag -> val off = tag in f.disabledTags; ProviderPill(if (off) "No ${tag.name}" else tag.name, !off) { ns.updateSipDeckFilter(f.copy(disabledTags = if (off) f.disabledTags - tag else f.disabledTags + tag)) } }
            }
        }
        DeckType.BUZZTAP -> Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DrinkIntensity.entries.forEach { i -> ProviderPill(i.name, ui.buzzTapIntensity == i) { ns.configureBuzzTap(intensity = i) } }
            ProviderPill("2P Safe", ui.buzzTapTwoPlayerOnly) { ns.configureBuzzTap(twoPlayerOnly = !ui.buzzTapTwoPlayerOnly) }
            BuzzTapCategory.entries.forEach { c -> val on = c in ui.buzzTapCategories; ProviderPill(c.name, on) { ns.configureBuzzTap(categories = if (on && ui.buzzTapCategories.size > 1) ui.buzzTapCategories - c else ui.buzzTapCategories + c) } }
        }
        DeckType.WAYQUEST -> Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WayQuestCategory.entries.forEach { c -> val on = c in ui.wayQuestCategories; ProviderPill(c.name, on) { ns.setWayQuestCategories(if (on && ui.wayQuestCategories.size > 1) ui.wayQuestCategories - c else ui.wayQuestCategories + c) } }
        }
        DeckType.FACTQUEST -> Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FactQuestCategory.entries.forEach { c -> val on = c in ui.factQuestCategories; ProviderPill(c.name, on) { ns.setFactQuestCategories(if (on && ui.factQuestCategories.size > 1) ui.factQuestCategories - c else ui.factQuestCategories + c) } }
        }
    }
    if ((ui.activeDeckType == DeckType.SIPDECK || ui.activeDeckType == DeckType.BUZZTAP) && !ui.adultModeEnabled) {
        Text("18+ Gate active: Enable '18+ ON' above to draw adult party cards.", color = DesktopColors.Warning, fontWeight = FontWeight.Medium)
    }
    if (ui.deckCardTitle.isNotBlank()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ui.deckCardTitle, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            if (ui.deckCardSips > 0) Text("${ui.deckCardSips} SIPS", color = DesktopColors.Warning, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            if (ui.deckCardIsHydration) Text("HYDRATION", color = DesktopColors.Accent, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            if (ui.deckCardIsVirus) Text("VIRUS", color = DesktopColors.Danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        }
        Text(ui.deckCardSubtitle, color = DesktopColors.TextPrimary)
        if (ui.deckCardExplanation.isNotBlank()) Text(ui.deckCardExplanation, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        if (ui.deckCardSourceUrl.startsWith("http")) {
            OutlinedButton(onClick = {
                try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(ui.deckCardSourceUrl)) }
                catch (ex: Exception) { DesktopLog.w("NexScore", ex) { "Could not open source URL" } }
            }) { Text("Open Source: ${ui.deckCardSourceUrl.take(48)}") }
        }
    }
    if (ui.activeDeckType == DeckType.SIPDECK && ui.activeViruses.isNotEmpty()) {
        Text("Active Viruses (${ui.activeViruses.size})", color = DesktopColors.Danger, fontWeight = FontWeight.SemiBold)
        ui.activeViruses.forEach { v ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("🦠 ${v.text(ui.deckLanguage).take(80)}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { ns.cureVirus(v.id) }) { Text("Cure") }
            }
        }
    }
    ns.activePlayerIds().forEach { pid ->
        val valNow = ui.deckSips[pid] ?: 0
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${ns.playerName(pid)}: $valNow", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ui.activeDeckType == DeckType.SIPDECK) {
                    OutlinedButton(onClick = { ns.adjustDeckSips(pid, -1) }) { Text("-1 Sip") }
                    OutlinedButton(onClick = { ns.adjustDeckSips(pid, 1) }) { Text("+1 Sip") }
                } else if (ui.activeDeckType == DeckType.WAYQUEST) {
                    Button(onClick = { ns.recordWayQuestWinner(pid, 1) }) { Text("Winner +1") }
                }
            }
        }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val gateBlocked = (ui.activeDeckType == DeckType.SIPDECK || ui.activeDeckType == DeckType.BUZZTAP) && !ui.adultModeEnabled
        Button(enabled = !gateBlocked, onClick = { ns.drawDeckCard() }) { Text(tr("desk_ns_draw_card")) }
        OutlinedButton(onClick = { ns.completeDeckCard(false) }) { Text(tr("desk_ns_done_card")) }
        OutlinedButton(onClick = { ns.completeDeckCard(true) }) { Text(tr("desk_ns_skip_card")) }
        OutlinedButton(enabled = ui.deckCardSubtitle.isNotBlank() && ui.ttsEnabled, onClick = { ns.speakCurrentCard() }) { Text("Speak") }
        OutlinedButton(enabled = ui.deckCanUndo, onClick = { ns.undoDeck() }) { Text(tr("desk_ns_undo")) }
    }
}

@Composable
internal fun DigitalSection(ui: DesktopNexScoreState, ns: DesktopNexScoreController) {
    val snap = ui.digitalSnapshot
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        DesktopNexScoreController.DIGITAL_IDS.forEach { id -> ProviderPill(id, ui.selectedDigitalId == id) { ns.selectDigitalGame(id) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BotDifficulty.entries.forEach { d -> ProviderPill(d.name, ui.botDifficulty == d) { ns.setBotDifficulty(d) } }
    }
    Text("Round ${snap.round} · Phase: ${snap.phase} · Turn: ${ns.playerName(snap.activePlayerId)}", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
    if (snap.detailText.isNotBlank()) Text(snap.detailText, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
    if (ui.selectedDigitalId == "arschloch_digital" && ui.pendingCardSwaps.isNotEmpty()) {
        Text("Pending Card Swaps", fontWeight = FontWeight.SemiBold, color = DesktopColors.Warning)
        ui.pendingCardSwaps.forEach { sw ->
            Text("${ns.playerName(sw.fromPlayerId)} → ${ns.playerName(sw.toPlayerId)}: ${sw.count} ${if (sw.mustGiveBest) "(best)" else "(any)"}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary)
        }
        Button(onClick = { ns.autoCompleteArschlochSwaps() }) { Text("Auto-Complete Swaps") }
    }
    if (snap.diceValues.isNotEmpty()) Text("Dice: " + snap.diceValues.mapIndexed { i, v -> if (snap.diceHolds.getOrNull(i) == true) "[$v✓]" else "[$v]" }.joinToString(" "), fontFamily = FontFamily.Monospace, color = DesktopColors.Accent)
    if (snap.handLabels.isNotEmpty()) Text("Hand (${snap.handLabels.size}): ${snap.handLabels.joinToString("  ")}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary)
    if (snap.actions.isNotEmpty()) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            snap.actions.forEach { act -> OutlinedButton(enabled = act.enabled, onClick = { ns.performDigitalAction(act.id) }) { Text(act.label) } }
        }
    }
    ui.digitalScores.forEach { (pid, sc) -> Text("${ns.playerName(pid)}: $sc", fontFamily = FontFamily.Monospace, color = DesktopColors.TextPrimary) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (snap.canAdvanceRound) {
            Button(onClick = { ns.nextDigitalRound() }) { Text("Next Round") }
            if (ui.selectedDigitalId == "arschloch_digital") OutlinedButton(onClick = { ns.startArschlochSwapPhase() }) { Text("Swap Phase") }
        }
        Button(onClick = { ns.stepDigitalBotTurn() }) { Text(tr("desk_ns_step_bot")) }
        OutlinedButton(onClick = { ns.resetDigitalGame() }) { Text(tr("desk_ns_reset")) }
        OutlinedButton(onClick = { ns.saveCurrentDigitalSession() }) { Text("Save Session") }
    }
}
