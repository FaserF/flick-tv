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
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant

/**
 * Full Sudoku UI supporting 4 variants (Standard 9x9, Diagonal-X, Hyper Windoku, Mini 6x6),
 * 3 modes (Classic, Zen, Time Attack), 4 themes, 20-level campaign selector, logical hints,
 * notes mode, and URL-safe share codec encode/decode.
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

    val (bg, cellBg, accent) = when (board.theme) {
        SudokuTheme.AETHER -> Triple(NexScorePalette.Background, Color(0xFF172038), NexScorePalette.Accent)
        SudokuTheme.ZEN -> Triple(Color(0xFF0E1B16), Color(0xFF172B23), NexScorePalette.Emerald)
        SudokuTheme.MIDNIGHT -> Triple(Color(0xFF05070D), Color(0xFF101522), NexScorePalette.Cyan)
        SudokuTheme.CYBERPUNK -> Triple(Color(0xFF14091E), Color(0xFF261238), NexScorePalette.Rose)
    }

    Column(modifier = Modifier.fillMaxSize().background(bg)) {
        NexScoreTopBar(
            title = "Sudoku · ${board.variant.name.replace('_', ' ')}",
            subtitle = "${board.difficulty.name} · ${board.mode.name} · Mistakes ${board.mistakes}/${board.maxMistakes}" + (board.campaignLevelId?.let { " · Lvl $it" } ?: ""),
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton(stringResource(R.string.nexscore_sudoku_campaign), { showCampaign = true }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_sudoku_share), { showShare = true }, isTv = isTv, outlined = true)
                }
            },
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(SudokuVariant.entries) { v ->
                NexScoreFocusButton(v.name.substringBefore('_'), { controller.startSudoku(v, board.difficulty, board.mode, board.theme) }, isTv = isTv, outlined = board.variant != v)
            }
            items(SudokuMode.entries) { m ->
                NexScoreFocusButton(m.name, { controller.startSudoku(board.variant, board.difficulty, m, board.theme) }, isTv = isTv, outlined = board.mode != m)
            }
            items(SudokuTheme.entries) { t ->
                NexScoreFocusButton(t.name, { controller.setSudokuTheme(t) }, isTv = isTv, outlined = board.theme != t)
            }
        }
        state.sudokuHint?.let { hint ->
            NexScoreFocusCard(onClick = {}, modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTv) 28.dp else 12.dp), accentColor = NexScorePalette.Amber) {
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
                            val fill = when {
                                isSelected -> accent.copy(alpha = 0.42f)
                                isHint -> NexScorePalette.Amber.copy(alpha = 0.35f)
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
                                            controller.selectSudokuCell(r, c)
                                            true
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
                                    Text(
                                        text = display,
                                        color = when {
                                            cell.isError -> NexScorePalette.Rose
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
                for (d in 1..board.variant.size) {
                    NexScoreFocusButton("$d", { controller.inputSudokuDigit(d) }, isTv = isTv)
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
                        NexScoreFocusCard(onClick = {
                            controller.startSudokuCampaignLevel(lvl.levelId)
                            showCampaign = false
                        }, accentColor = NexScorePalette.Emerald) {
                            Text("Lvl ${lvl.levelId}: ${lvl.title}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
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
            confirmButton = {
                NexScoreFocusButton("Import", {
                    controller.importSudokuShare(importText)
                    showShare = false
                })
            },
            dismissButton = { NexScoreFocusButton("Close", { showShare = false }, outlined = true) },
        )
    }
}
