// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.ArschlochState
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelPhase
import de.faserf.nexscore.digital.Phase10GamePhase
import de.faserf.nexscore.digital.QwixxPhase
import de.faserf.nexscore.digital.RommePhase
import de.faserf.nexscore.digital.SchafkopfPhase
import de.faserf.nexscore.digital.WizardPhase
import de.faserf.nexscore.sudoku.SudokuBotDifficulty
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
import de.faserf.nexscore.sudoku.SudokuPlayerSlot
import de.faserf.nexscore.sudoku.SudokuVariant
import org.json.JSONObject

/** Helper operations keeping [NexScoreController] compact and under the 500-line limit. */
internal object NexScoreControllerOps {

    fun digitalScoreMap(c: NexScoreController, gameId: String): Map<String, Int> = when (gameId) {
        "wizard_digital" -> c.wizardDigitalState?.totalScores.orEmpty()
        "qwixx_digital" -> c.qwixxDigitalState?.playerStates?.mapValues { it.value.totalScore }.orEmpty()
        "kniffel_digital" -> c.kniffelDigitalState?.playerStates?.mapValues { it.value.totalScore }.orEmpty()
        "arschloch_digital" -> c.arschlochDigitalState?.playerStates?.mapValues { it.value.totalPoints }.orEmpty()
        "phase10_digital" -> c.phase10DigitalState?.playerStates?.mapValues { it.value.totalScore }.orEmpty()
        "romme_digital" -> c.rommeDigitalState?.playerStates?.mapValues { it.value.totalScore }.orEmpty()
        "schafkopf_digital" -> c.schafkopfDigitalState?.totalScores.orEmpty()
        else -> emptyMap()
    }

    fun digitalPhaseLabel(c: NexScoreController, gameId: String): String = when (gameId) {
        "wizard_digital" -> c.wizardDigitalState?.phase?.name ?: WizardPhase.FINISHED.name
        "qwixx_digital" -> c.qwixxDigitalState?.phase?.name ?: QwixxPhase.FINISHED.name
        "kniffel_digital" -> c.kniffelDigitalState?.phase?.name ?: KniffelPhase.FINISHED.name
        "arschloch_digital" -> c.arschlochDigitalState?.phase?.name ?: ArschlochPhase.ROUND_END.name
        "phase10_digital" -> c.phase10DigitalState?.phase?.name ?: Phase10GamePhase.FINISHED.name
        "romme_digital" -> c.rommeDigitalState?.phase?.name ?: RommePhase.FINISHED.name
        "schafkopf_digital" -> c.schafkopfDigitalState?.phase?.name ?: SchafkopfPhase.SCORING.name
        else -> ""
    }

    fun digitalRoster(c: NexScoreController, requestedCount: Int, minPlayers: Int, maxPlayers: Int): List<String> {
        val target = requestedCount.coerceIn(minPlayers, maxPlayers)
        val live = c.activePlayerIds()
        val padded = (live + listOf("bot_1", "bot_2", "bot_3", "bot_4", "bot_5")).distinct()
        return padded.take(target)
    }

    fun buildMultiplayerSudoku(
        c: NexScoreController,
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
        mode: SudokuMultiplayerMode,
        vsBots: Boolean,
        botDiff: SudokuBotDifficulty,
    ): de.faserf.nexscore.sudoku.SudokuMultiplayerState {
        val palette = listOf("#6366F1", "#10B981", "#F59E0B", "#EC4899")
        val human = c.state.value.players.firstOrNull { !it.isDeleted }
        val slots = mutableListOf(
            SudokuPlayerSlot(human?.id ?: "p1", human?.name ?: "You", palette[0], isBot = false),
        )
        if (vsBots) {
            slots.add(SudokuPlayerSlot("sudoku_bot_1", "AI ${botDiff.name}", palette[1], isBot = true))
        } else {
            val second = c.state.value.players.filterNot { it.isDeleted }.getOrNull(1)
            slots.add(SudokuPlayerSlot(second?.id ?: "p2", second?.name ?: "Guest", palette[1], isBot = false))
        }
        return c.sudokuMultiplayerEngine.createGame(
            variant = variant,
            difficulty = difficulty,
            seed = "mp:${System.currentTimeMillis()}",
            players = slots,
            mode = mode,
            isVsBots = vsBots,
            botDifficulty = botDiff,
        )
    }

    fun mergeRemoteScoreUpdate(cur: NexScoreUiState, remote: JSONObject, gameId: String): NexScoreUiState {
        val resolvedType = remote.optString("gameType", gameId)
        val scoresObj = remote.optJSONObject("scores")
        if (resolvedType == "volleyball" && scoresObj != null) {
            val teamA = scoresObj.optInt("teamA", cur.volleyball.currentSet.scoreA)
            val teamB = scoresObj.optInt("teamB", cur.volleyball.currentSet.scoreB)
            val sets = cur.volleyball.sets.toMutableList()
            val idx = cur.volleyball.currentSetIndex
            if (idx in sets.indices) sets[idx] = sets[idx].copy(scoreA = teamA, scoreB = teamB)
            return cur.copy(
                volleyball = cur.volleyball.copy(sets = sets),
                statusMessage = "Synced volleyball $teamA:$teamB",
            )
        }
        if (resolvedType.isNotBlank()) {
            val summary = scoresObj?.let { obj ->
                obj.keys().asSequence().take(4).joinToString(" · ") { k -> "$k:${obj.optInt(k)}" }
            }.orEmpty()
            return cur.copy(
                statusMessage = if (summary.isNotBlank()) "Synced $resolvedType ($summary)" else "Remote $resolvedType update received",
            )
        }
        return cur
    }

    fun botDiffLabel(diff: BotDifficulty): String = diff.name
}
