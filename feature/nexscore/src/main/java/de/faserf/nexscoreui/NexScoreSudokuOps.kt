// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.sudoku.SudokuBoardState
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuHintResult
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuShareCodec
import de.faserf.nexscore.sudoku.SudokuSolverAndAnalyzer
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import java.time.LocalDate

/**
 * Undo/Redo, Daily, Campaign, Timer, Stats, and Share Codec helper for Sudoku.
 */
internal class NexScoreSudokuOps {
    private val undoStack = ArrayDeque<SudokuBoardState>()
    private val redoStack = ArrayDeque<SudokuBoardState>()

    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    fun timeAttackSeconds(diff: SudokuDifficulty): Int = when (diff) {
        SudokuDifficulty.EASY -> 480
        SudokuDifficulty.MEDIUM -> 600
        SudokuDifficulty.HARD -> 780
        SudokuDifficulty.EXPERT -> 960
    }

    fun newBoard(
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
        mode: SudokuMode,
        theme: SudokuTheme,
        seed: String,
    ): SudokuBoardState {
        clearHistory()
        return SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, seed, mode, theme)
    }

    fun newDaily(variant: SudokuVariant, difficulty: SudokuDifficulty): SudokuBoardState {
        clearHistory()
        return SudokuGeneratorAndCampaign.generateDaily(LocalDate.now().toString(), variant, difficulty)
    }

    fun newCampaign(levelId: Int): SudokuBoardState {
        clearHistory()
        return SudokuGeneratorAndCampaign.generateCampaignLevel(levelId)
    }

    fun applyDigit(cur: NexScoreUiState, digit: Int): Pair<NexScoreUiState, Boolean> {
        val b = cur.sudoku ?: return cur to false
        val r = b.selectedRow ?: return cur to false
        val c = b.selectedCol ?: return cur to false
        if (b.grid[r * b.variant.size + c].isOriginal || b.isFinished) return cur to false
        undoStack.addLast(b)
        if (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
        val updated = b.placeValue(r, c, digit)
        val solved = updated.grid.all { it.currentValue == it.value }
        val failedClassic = b.mode == SudokuMode.CLASSIC && updated.mistakes >= b.maxMistakes
        val finished = solved || failedClassic
        val nextStats = if (finished) cur.sudokuStats.recordGame(won = solved, timeSeconds = updated.timeSeconds) else cur.sudokuStats
        return cur.copy(
            sudoku = updated.copy(isFinished = finished),
            sudokuHint = null,
            sudokuStats = nextStats,
            sudokuCanUndo = undoStack.isNotEmpty(),
            sudokuCanRedo = false,
            sudokuVersion = cur.sudokuVersion + 1,
        ) to finished
    }

    fun undo(cur: NexScoreUiState): NexScoreUiState {
        val board = cur.sudoku ?: return cur
        val prev = undoStack.removeLastOrNull() ?: return cur
        redoStack.addLast(board)
        return cur.copy(
            sudoku = prev,
            sudokuHint = null,
            sudokuCanUndo = undoStack.isNotEmpty(),
            sudokuCanRedo = redoStack.isNotEmpty(),
            sudokuVersion = cur.sudokuVersion + 1,
        )
    }

    fun redo(cur: NexScoreUiState): NexScoreUiState {
        val board = cur.sudoku ?: return cur
        val next = redoStack.removeLastOrNull() ?: return cur
        undoStack.addLast(board)
        return cur.copy(
            sudoku = next,
            sudokuHint = null,
            sudokuCanUndo = undoStack.isNotEmpty(),
            sudokuCanRedo = redoStack.isNotEmpty(),
            sudokuVersion = cur.sudokuVersion + 1,
        )
    }

    fun tick(cur: NexScoreUiState): NexScoreUiState {
        val b = cur.sudoku ?: return cur
        if (b.isFinished) return cur
        val elapsed = b.timeSeconds + 1
        return if (b.mode == SudokuMode.TIME_ATTACK) {
            val remaining = (cur.sudokuTimeRemainingSec - 1).coerceAtLeast(0)
            val lost = remaining == 0
            cur.copy(
                sudoku = b.copy(timeSeconds = elapsed, isFinished = lost),
                sudokuTimeRemainingSec = remaining,
                sudokuStats = if (lost) cur.sudokuStats.recordGame(false, elapsed) else cur.sudokuStats,
            )
        } else {
            cur.copy(sudoku = b.copy(timeSeconds = elapsed))
        }
    }

    fun findHint(b: SudokuBoardState): SudokuHintResult? {
        val sel = if (b.selectedRow != null && b.selectedCol != null) b.selectedRow!! * b.variant.size + b.selectedCol!! else null
        return SudokuSolverAndAnalyzer.findHint(b.grid, b.variant, sel)
    }

    fun encode(b: SudokuBoardState?): String? = b?.let { SudokuShareCodec.encode(it) }
    fun decode(code: String): SudokuBoardState? = SudokuShareCodec.decode(code)?.also { clearHistory() }
}
