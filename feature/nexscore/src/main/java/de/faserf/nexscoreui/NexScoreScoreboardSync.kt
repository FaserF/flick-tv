// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.scoreboards.KniffelPlayerSheet
import de.faserf.nexscore.scoreboards.QwixxPlayerSheet
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import java.time.Instant

/**
 * Helper object keeping all 9 non-Volleyball scoreboard engines synchronized
 * with the live player roster and handling Undo/Redo dispatch cleanly.
 */
internal object NexScoreScoreboardSync {

    fun initAll(c: NexScoreController, rawIds: List<String>) {
        val ids = rawIds.ifEmpty { listOf("p1", "p2") }
        val four = (ids + listOf("p1", "p2", "p3", "p4")).distinct().take(4)
        c.wizardEngine.initGame(if (ids.size >= 2) ids else listOf("p1", "p2"))
        c.qwixxEngine.initPlayers(ids)
        c.schafkopfEngine.initPlayers(four)
        c.kniffelEngine.initPlayers(ids)
        c.arschlochEngine.initPlayers(if (ids.size >= 2) ids.take(8) else listOf("p1", "p2"))
        c.dartsEngine.initPlayers(ids, targetScore = 501)
        c.phase10Engine.initPlayers(ids)
        c.rommeEngine.initPlayers(if (ids.size >= 2) ids else listOf("p1", "p2"))
        c.genericEngine.initPlayers(ids)
        c.volleyballEngine.setupMatch(VolleyballRuleSet.DVV, "Team A", "Team B", startedAtIso = Instant.now().toString())
    }

    fun syncRoster(c: NexScoreController, rawIds: List<String>) {
        val ids = rawIds.ifEmpty { listOf("p1", "p2") }
        if (c.wizardEngine.state.playerIds != ids && ids.size >= 2) {
            c.wizardEngine.updateState(c.wizardEngine.state.copy(playerIds = ids))
        }
        ids.forEach { pid ->
            if (pid !in c.qwixxEngine.state.sheets) c.qwixxEngine.updateSheet(pid, QwixxPlayerSheet())
        }
        if (c.kniffelEngine.state.playerSheets.keys != ids.toSet()) {
            val merged = ids.associateWith { c.kniffelEngine.state.playerSheets[it] ?: KniffelPlayerSheet() }
            c.kniffelEngine.initPlayers(ids)
            merged.forEach { (pid, sheet) -> sheet.scores.forEach { (cat, sc) -> c.kniffelEngine.recordScore(pid, cat, sc) } }
        }
        if (c.arschlochEngine.state.playerStates.keys != ids.toSet() && ids.size in 2..8) {
            c.arschlochEngine.initPlayers(ids)
        }
        if (c.dartsEngine.state.playerStates.keys != ids.toSet()) {
            val st = c.dartsEngine.state
            val prev = st.playerStates
            c.dartsEngine.initPlayers(ids, st.targetScore, st.finishType, st.startType)
            ids.forEach { pid -> prev[pid]?.rounds?.forEach { c.dartsEngine.addRound(pid, it) } }
        }
        if (c.phase10Engine.state.playerStates.keys != ids.toSet()) {
            c.phase10Engine.initPlayers(ids, c.phase10Engine.state.variant)
        }
        if (c.rommeEngine.state.playerIds != ids && ids.size >= 2) {
            c.rommeEngine.initPlayers(ids, c.rommeEngine.state.firstMeldPoints, c.rommeEngine.state.doubleOnHandRomme)
        }
        if (c.genericEngine.state.playerIds != ids) {
            c.genericEngine.initPlayers(ids)
        }
        val four = (ids + listOf("p1", "p2", "p3", "p4")).distinct().take(4)
        if (c.schafkopfEngine.state.playerIds != four) {
            c.schafkopfEngine.initPlayers(four)
        }
    }

    fun undo(c: NexScoreController, gameId: String) {
        when (gameId) {
            "wizard" -> c.wizardEngine.undo()
            "qwixx" -> c.qwixxEngine.undo()
            "schafkopf" -> c.schafkopfEngine.undo()
            "kniffel" -> c.kniffelEngine.undo()
            "arschloch" -> c.arschlochEngine.undo()
            "darts" -> c.dartsEngine.undo()
            "phase10" -> c.phase10Engine.undo()
            "romme" -> c.rommeEngine.undo()
            else -> c.genericEngine.undo()
        }
    }

    fun redo(c: NexScoreController, gameId: String) {
        when (gameId) {
            "wizard" -> c.wizardEngine.redo()
            "qwixx" -> c.qwixxEngine.redo()
            "schafkopf" -> c.schafkopfEngine.redo()
            "kniffel" -> c.kniffelEngine.redo()
            "arschloch" -> c.arschlochEngine.redo()
            "darts" -> c.dartsEngine.redo()
            "phase10" -> c.phase10Engine.redo()
            "romme" -> c.rommeEngine.redo()
            else -> c.genericEngine.redo()
        }
    }
}
