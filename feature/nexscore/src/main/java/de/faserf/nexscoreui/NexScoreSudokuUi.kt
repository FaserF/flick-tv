// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import kotlinx.coroutines.delay

/**
 * Full Sudoku UI supporting 4 variants, 4 difficulties, 3 modes (Classic, Zen hiding mistakes,
 * Time Attack with countdown timer), 4 themes, Daily Sudoku, Undo/Redo, Stats, Tutorial,
 * Creator, 20-level campaign, logical hints, Share codec, and TV D-Pad 1–9 digit pad.
 */
@Composable
internal fun NexScoreSudokuScreen(
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    val board = state.sudoku ?: run {
        controller.startSudoku(SudokuVariant.STANDARD_9X9, SudokuDifficulty.EASY)
        return
    }
    var showCampaign by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var showTutorial by remember { mutableStateOf(false) }
    var showCreator by remember { mutableStateOf(false) }

    LaunchedEffect(board.mode, board.isFinished, board.campaignLevelId, board.dailyDate) {
        while (!board.isFinished) {
            delay(1_000L)
            controller.tickSudokuTimer()
        }
    }

    val (bg, cellBg, accent) = when (board.theme) {
        SudokuTheme.AETHER -> Triple(NexScorePalette.Background, Color(0xFF172038), NexScorePalette.Accent)
        SudokuTheme.ZEN -> Triple(Color(0xFF0E1B16), Color(0xFF172B23), NexScorePalette.Emerald)
        SudokuTheme.MIDNIGHT -> Triple(Color(0xFF05070D), Color(0xFF101522), NexScorePalette.Cyan)
        SudokuTheme.CYBERPUNK -> Triple(Color(0xFF14091E), Color(0xFF261238), NexScorePalette.Rose)
    }
    val timeText = if (board.mode == SudokuMode.TIME_ATTACK) {
        "⏱ ${formatClock(state.sudokuTimeRemainingSec)}"
    } else {
        "⏱ ${formatClock(board.timeSeconds)}"
    }
    val mistakeText = if (board.mode == SudokuMode.ZEN) "Zen (no mistakes)" else "Mistakes ${board.mistakes}/${board.maxMistakes}"

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        NexScoreTopBar(
            title = "Sudoku · ${board.variant.name.replace('_', ' ')}",
            subtitle = "${board.difficulty.name} · ${board.mode.name} · $mistakeText · $timeText" +
                (board.campaignLevelId?.let { " · Lvl $it" } ?: "") +
                (if (board.isDailyChallenge) " · Daily" else ""),
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NexScoreFocusButton("Daily", { controller.startDailySudoku(board.variant, board.difficulty) }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                    NexScoreFocusButton(stringResource(R.string.nexscore_sudoku_campaign), { showCampaign = true }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_sudoku_share), { showShare = true }, isTv = isTv, outlined = true)
                }
            },
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(SudokuDifficulty.entries) { d ->
                NexScoreFocusButton(d.name, { controller.startSudoku(board.variant, d, board.mode, board.theme) }, isTv = isTv, outlined = board.difficulty != d)
            }
            items(SudokuVariant.entries) { v ->
                NexScoreFocusButton(v.name.substringBefore('_'), { controller.startSudoku(v, board.difficulty, board.mode, board.theme) }, isTv = isTv, outlined = board.variant != v)
            }
            items(SudokuMode.entries) { m ->
                NexScoreFocusButton(m.name, { controller.startSudoku(board.variant, board.difficulty, m, board.theme) }, isTv = isTv, outlined = board.mode != m)
            }
            items(SudokuTheme.entries) { t ->
                NexScoreFocusButton(t.name, { controller.setSudokuTheme(t) }, isTv = isTv, outlined = board.theme != t)
            }
            item { NexScoreFocusButton("Stats", { showStats = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton("Co-op", { controller.startSudokuMultiplayer(board.variant, board.difficulty, SudokuMultiplayerMode.COOP, vsBots = false) }, isTv = isTv, outlined = state.sudokuMultiplayer?.mode != SudokuMultiplayerMode.COOP) }
            item { NexScoreFocusButton("Vs Bot", { controller.startSudokuMultiplayer(board.variant, board.difficulty, SudokuMultiplayerMode.COMPETITIVE, vsBots = true) }, isTv = isTv, outlined = state.sudokuMultiplayer?.isVsBots != true) }
            item { NexScoreFocusButton("Creator", { showCreator = true }, isTv = isTv, outlined = true) }
            item { NexScoreFocusButton("Tutorial", { showTutorial = true }, isTv = isTv, outlined = true) }
        }
        state.sudokuMultiplayer?.let { mp ->
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                mp.players.forEach { slot ->
                    NexScoreBadge("${slot.displayName}: ${slot.score}pts (${slot.mistakes}err)", NexScorePalette.Cyan)
                }
                if (mp.isVsBots && !mp.isFinished) {
                    NexScoreFocusButton("Bot Move", controller::sudokuMultiplayerStepBot, isTv = false, containerColor = NexScorePalette.Emerald)
                }
            }
        }
        state.sudokuHint?.let { hint ->
            NexScorePanel(modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp), accentColor = NexScorePalette.Amber) {
                Text("💡 ${hint.hint.name.replace('_', ' ')}: R${hint.row + 1}C${hint.col + 1} → ${hint.value}", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
            }
        }
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(if (isTv) 24.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val size = board.variant.size
                for (r in 0 until size) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (c in 0 until size) {
                            val idx = r * size + c
                            val cell = board.grid[idx]
                            val isSelected = board.selectedRow == r && board.selectedCol == c
                            val isHint = board.highlightedHintCell == idx
                            val isDiag = board.variant.hasDiagonals && (r == c || r == size - 1 - c)
                            val isHyper = board.variant.hasHyperWindows && SudokuSolverAndAnalyzer.getHyperRegion(r, c) != null
                            var focused by remember { mutableStateOf(false) }
                            val attrColorHex = state.sudokuMultiplayer?.filledByColor(r, c)
                            val attrColor = attrColorHex?.let { hx -> runCatching { Color(android.graphics.Color.parseColor(hx)) }.getOrNull() }
                            val fill = when {
                                isSelected -> accent.copy(alpha = 0.42f)
                                isHint -> NexScorePalette.Amber.copy(alpha = 0.35f)
                                attrColor != null -> attrColor.copy(alpha = 0.25f)
                                isHyper -> accent.copy(alpha = 0.16f)
                                isDiag -> NexScorePalette.Cyan.copy(alpha = 0.14f)
                                else -> cellBg
                            }
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .onFocusChanged { focused = it.isFocused }
                                    .onKeyEvent { ev ->
                                        if (ev.type == KeyEventType.KeyUp && (ev.key == Key.DirectionCenter || ev.key == Key.Enter)) {
                                            controller.selectSudokuCell(r, c); true
                                        } else false
                                    }
                                    .focusable()
                                    .clickable { controller.selectSudokuCell(r, c) },
                                color = fill,
                                shape = RoundedCornerShape(4.dp),
                                border = BorderStroke(if (focused || isSelected) 2.dp else 0.5.dp, if (focused) Color.White else accent.copy(alpha = 0.45f)),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    val display = if (cell.currentValue > 0) cell.currentValue.toString() else if (cell.notes.isNotEmpty()) cell.notes.sorted().joinToString("") else ""
                                    val showErr = cell.isError && board.mode != SudokuMode.ZEN
                                    Text(
                                        text = display,
                                        color = when {
                                            showErr -> NexScorePalette.Rose
                                            cell.isOriginal -> Color.White
                                            cell.currentValue > 0 -> accent
                                            else -> NexScorePalette.TextSecondary
                                        },
                                        fontSize = if (cell.currentValue > 0) (if (isTv) 20.sp else 16.sp) else 9.sp,
                                        fontWeight = if (cell.isOriginal) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val maxD = board.variant.size
                val rows = (1..maxD).chunked(3)
                rows.forEach { chunk ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        chunk.forEach { d ->
                            NexScoreFocusButton("$d", { controller.inputSudokuDigit(d) }, isTv = isTv)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NexScoreFocusButton("Undo", controller::undoSudoku, isTv = isTv, outlined = true, enabled = state.sudokuCanUndo)
                    NexScoreFocusButton("Redo", controller::redoSudoku, isTv = isTv, outlined = true, enabled = state.sudokuCanRedo)
                }
                NexScoreFocusButton("Clear", { controller.inputSudokuDigit(0) }, isTv = isTv, outlined = true)
                NexScoreFocusButton(if (board.notesMode) "Notes ON" else stringResource(R.string.nexscore_sudoku_notes), controller::toggleSudokuNotes, isTv = isTv, outlined = !board.notesMode)
                NexScoreFocusButton(stringResource(R.string.nexscore_sudoku_hint), { controller.requestSudokuHint() }, isTv = isTv, containerColor = NexScorePalette.Amber)
            }
        }
    }

    if (showCampaign) {
        AlertDialog(
            onDismissRequest = { showCampaign = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text(stringResource(R.string.nexscore_sudoku_campaign), color = NexScorePalette.TextPrimary) },
            text = {
                LazyColumn(modifier = Modifier.height(340.dp), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS, key = { it.levelId }) { lvl ->
                        val prog = state.campaignProgress[lvl.levelId]
                        val mark = if (prog?.completed == true) "✓ ${formatClock(prog.bestTimeSeconds)} · " else ""
                        NexScoreFocusCard(onClick = { controller.startSudokuCampaignLevel(lvl.levelId); showCampaign = false }, accentColor = if (prog?.completed == true) NexScorePalette.Emerald else NexScorePalette.Accent) {
                            Text("${mark}Lvl ${lvl.levelId}: ${lvl.title}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                            Text("${lvl.variant.name} · ${lvl.difficulty.name} · ${lvl.targetTimeSeconds}s", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { NexScoreFocusButton("Close", { showCampaign = false }) },
        )
    }
    if (showShare) {
        val currentCode = remember(board) { controller.encodeSudokuShare().orEmpty() }
        var importText by remember { mutableStateOf(currentCode) }
        AlertDialog(
            onDismissRequest = { showShare = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text(stringResource(R.string.nexscore_sudoku_share), color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("URL-safe compact puzzle code:", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(value = importText, onValueChange = { importText = it }, colors = nexScoreTextFieldColors(), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { NexScoreFocusButton("Import", { controller.importSudokuShare(importText); showShare = false }) },
            dismissButton = { NexScoreFocusButton("Close", { showShare = false }, outlined = true) },
        )
    }
    if (showStats) {
        val s = state.sudokuStats
        AlertDialog(
            onDismissRequest = { showStats = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Sudoku Statistics", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Played: ${s.gamesPlayed} · Won: ${s.gamesWon}", color = NexScorePalette.TextPrimary)
                    Text("Best Time: ${formatClock(s.bestTimeSeconds)} · Avg: ${formatClock(s.averageTimeSeconds)}", color = NexScorePalette.Cyan)
                    Text("Streak: ${s.currentStreak} · Longest: ${s.longestStreak}", color = NexScorePalette.Emerald)
                }
            },
            confirmButton = { NexScoreFocusButton("Close", { showStats = false }) },
        )
    }
    if (showTutorial) {
        AlertDialog(
            onDismissRequest = { showTutorial = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Sudoku Tutorial", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("• Standard 9×9: digits 1–9 once per row, column, and 3×3 box.", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    Text("• Diagonal-X: both main diagonals must also contain 1–9.", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    Text("• Hyper Windoku: four shaded 3×3 windows must contain 1–9.", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                    Text("• Zen hides mistakes; Time Attack counts down to 0:00.", color = NexScorePalette.Cyan, fontSize = 13.sp)
                    Text("• TV D-Pad: select a cell, then press the 1–9 pad on the right.", color = NexScorePalette.Amber, fontSize = 13.sp)
                }
            },
            confirmButton = { NexScoreFocusButton("Got it", { showTutorial = false }) },
        )
    }
    if (showCreator) {
        var seedText by remember { mutableStateOf("custom-${System.currentTimeMillis() % 10000}") }
        var pickedVariant by remember { mutableStateOf(board.variant) }
        var pickedDiff by remember { mutableStateOf(board.difficulty) }
        var manualMode by remember { mutableStateOf(false) }
        var rawCellsText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreator = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Custom Puzzle Creator", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NexScoreFocusButton("Seed", { manualMode = false }, outlined = manualMode)
                        NexScoreFocusButton("Manual Grid", { manualMode = true }, outlined = !manualMode)
                    }
                    if (!manualMode) {
                        OutlinedTextField(value = seedText, onValueChange = { seedText = it }, label = { Text("Seed") }, singleLine = true, colors = nexScoreTextFieldColors())
                    } else {
                        OutlinedTextField(
                            value = rawCellsText,
                            onValueChange = { if (it.all { ch -> ch.isDigit() || ch == '.' }) rawCellsText = it.take(pickedVariant.totalCells) },
                            label = { Text("Cells (${pickedVariant.totalCells} digits, 0/. = empty)") },
                            colors = nexScoreTextFieldColors(),
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SudokuVariant.entries) { v -> NexScoreFocusButton(v.name.substringBefore('_'), { pickedVariant = v }, outlined = pickedVariant != v) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SudokuDifficulty.entries) { d -> NexScoreFocusButton(d.name, { pickedDiff = d }, outlined = pickedDiff != d) }
                    }
                }
            },
            confirmButton = {
                NexScoreFocusButton("Create", {
                    if (manualMode) {
                        val vals = rawCellsText.map { if (it.isDigit()) it.digitToInt() else 0 }
                        controller.startManualCustomSudoku(pickedVariant, vals)
                    } else {
                        controller.startSudoku(pickedVariant, pickedDiff, board.mode, board.theme, seed = seedText.ifBlank { "custom" })
                    }
                    showCreator = false
                })
            },
            dismissButton = { NexScoreFocusButton("Cancel", { showCreator = false }, outlined = true) },
        )
    }
}

private fun formatClock(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    return "%02d:%02d".format(safe / 60, safe % 60)
}
