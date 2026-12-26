// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.DartRound
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuVariant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NexScoreControllerTest {

    @Test
    fun `plugin gating blocks launching games when disabled`() {
        var enabled = false
        val controller = NexScoreController(isPluginEnabledProvider = { enabled })
        assertFalse(controller.state.value.pluginEnabled)
        controller.openGame("volleyball")
        assertNull(controller.state.value.activeGameId)

        enabled = true
        controller.openGame("volleyball")
        assertEquals("volleyball", controller.state.value.activeGameId)
    }

    @Test
    fun `catalog exposes 11 scoreboard entries including beach volleyball`() {
        val controller = NexScoreController()
        val scoreboards = controller.catalogEntries.filter { it.category.name == "SCOREBOARD" }
        assertEquals(11, scoreboards.size)
        assertTrue(scoreboards.any { it.id == "volleyball" })
        assertTrue(scoreboards.any { it.id == "volleyball_beach" })
    }

    @Test
    fun `player roster edits sync into active scoreboards and groups support delete`() {
        val controller = NexScoreController()
        val initialCount = controller.activePlayerIds().size
        controller.addPlayer("Eve", emoji = "⭐")
        val added = controller.state.value.players.last()
        assertEquals(initialCount + 1, controller.activePlayerIds().size)
        assertTrue(added.id in controller.wizardEngine.state.playerIds)
        assertTrue(added.id in controller.qwixxEngine.state.sheets)
        assertTrue(added.id in controller.kniffelEngine.state.playerSheets)
        assertTrue(added.id in controller.dartsEngine.state.playerStates)

        controller.updatePlayer(added.id, "Eva", emoji = "🔥")
        assertEquals("Eva", controller.playerName(added.id))

        controller.addGroup("Weekend", listOf("p1", added.id))
        assertEquals(1, controller.state.value.groups.size)
        controller.deleteGroup(controller.state.value.groups.first().id)
        assertTrue(controller.state.value.groups.isEmpty())
    }

    @Test
    fun `darts detects bust and generic supports target score and lowest wins`() {
        val controller = NexScoreController()
        controller.setupDarts(301, DartsFinishType.DOUBLE)
        controller.recordDartsRound("p1", DartRound(isDirect = true, directScore = 300))
        assertNotNull(controller.state.value.dartsBustAlert)
        assertEquals(301, controller.dartsEngine.remainingScores()["p1"])

        controller.setGenericConfig(50, lowestWins = true)
        assertEquals(50, controller.state.value.genericTargetScore)
        assertTrue(controller.state.value.genericLowestWins)

        controller.genericEngine.quickAdd("p1", 10)
        controller.undoScoreboard("generic")
        assertEquals(0, controller.genericEngine.state.playerTotals["p1"])
        controller.redoScoreboard("generic")
        assertEquals(10, controller.genericEngine.state.playerTotals["p1"])
    }

    @Test
    fun `volleyball beach supports rename minus one side switch and signature report`() {
        val controller = NexScoreController()
        controller.setupVolleyball(VolleyballRuleSet.BEACH, "Sun", "Sand")
        controller.renameVolleyballTeams("Solar", "Dunes")
        repeat(4) { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_A) }
        controller.volleyballRemovePoint(VolleyballScoreEngine.TEAM_A)
        assertEquals(3, controller.state.value.volleyball.currentSet.scoreA)
        controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_A)
        repeat(3) { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_B) }
        assertTrue(controller.state.value.volleyball.pendingSideSwitch)
        controller.volleyballConfirmSwitch()
        assertFalse(controller.state.value.volleyball.pendingSideSwitch)
        controller.saveVolleyballSignature(SignaturePath("Referee", "Ref", listOf(SignaturePoint(1f, 2f, true), SignaturePoint(5f, 6f))))
        val report = controller.buildVolleyballReport()
        assertTrue(report.summaryText.contains("Solar vs Dunes"))
        assertTrue(report.summaryText.contains("Referee:Ref"))
        assertEquals(14, VolleyballScoreEngine.HAND_SIGNALS.size)
    }

    @Test
    fun `sudoku supports daily undo redo time attack zen and share codec`() {
        val controller = NexScoreController()
        assertEquals(20, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
        controller.startDailySudoku(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY)
        assertTrue(controller.state.value.sudoku?.isDailyChallenge == true)

        controller.startSudoku(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY, SudokuMode.TIME_ATTACK)
        val initialRemaining = controller.state.value.sudokuTimeRemainingSec
        controller.tickSudokuTimer()
        assertEquals(initialRemaining - 1, controller.state.value.sudokuTimeRemainingSec)

        val board = controller.state.value.sudoku!!
        val editable = board.grid.first { !it.isOriginal }
        controller.selectSudokuCell(editable.row, editable.col)
        controller.inputSudokuDigit(editable.value)
        assertTrue(controller.state.value.sudokuCanUndo)
        controller.undoSudoku()
        assertEquals(0, controller.state.value.sudoku!!.grid[editable.row * 6 + editable.col].currentValue)
        controller.redoSudoku()
        assertEquals(editable.value, controller.state.value.sudoku!!.grid[editable.row * 6 + editable.col].currentValue)

        assertNotNull(controller.requestSudokuHint())
        val code = controller.encodeSudokuShare()
        assertNotNull(code)
        assertTrue(controller.importSudokuShare(code!!))
        assertEquals(SudokuVariant.MINI_6X6, controller.state.value.sudoku?.variant)
    }

    @Test
    fun `party decks default adult off support undo sips and bilingual draw`() {
        val controller = NexScoreController()
        assertFalse(controller.state.value.adultModeEnabled)
        assertNull(controller.drawSipCard())
        controller.setAdultMode(true)
        controller.setDeckLanguage(DeckLanguage.DE)
        assertNotNull(controller.drawSipCard())
        controller.adjustSip("p1", 3)
        assertEquals(3, controller.state.value.sipDeck.playerSips["p1"])
        assertTrue(controller.undoDeck("sipdeck"))
        assertEquals(0, controller.state.value.sipDeck.playerSips["p1"] ?: 0)
        assertNotNull(controller.drawBuzzTapCard())
        assertNotNull(controller.drawWayQuestCard())
        assertNotNull(controller.drawFactQuestCard())
        assertTrue(controller.undoDeck("factquest"))
    }

    @Test
    fun `all 7 digital engines initialize support human moves and safe bot steps`() {
        val controller = NexScoreController()
        controller.setBotDifficulty(BotDifficulty.MEDIUM)
        val digitalIds = listOf(
            "wizard_digital", "qwixx_digital", "kniffel_digital",
            "arschloch_digital", "phase10_digital", "romme_digital", "schafkopf_digital",
        )
        digitalIds.forEach { id ->
            controller.startDigitalGame(id)
            repeat(3) { controller.playBotTurn(id) }
        }
        assertTrue(controller.state.value.digitalVersion >= digitalIds.size * 4)

        controller.startDigitalGame("wizard_digital")
        controller.wizardHumanBid(0)
        assertEquals(1, controller.wizardDigitalState!!.bids.size)
    }

    @Test
    fun `room code url normalization remote state sync and backup persistence work`() {
        assertEquals("https://hub.example.org", NexScoreRoomClient.toHttpBase("wss://hub.example.org/api/v1/nexscore/rooms/12345/ws"))
        assertEquals("wss://hub.example.org", NexScoreRoomClient.toWsBase("https://hub.example.org/"))

        val tmp = File.createTempFile("nexscore_test_", ".json")
        try {
            val controller = NexScoreController(storageFile = tmp)
            val code = controller.generateRoomCode(seed = 42L)
            assertTrue(controller.isValidRoomCode(code))
            assertFalse(controller.isValidRoomCode("1234"))
            assertFalse(controller.isValidRoomCode("12ab5"))
            assertTrue(controller.joinRoom(code))
            controller.applyRemoteState(JSONObject().put("gameType", "volleyball").put("scores", JSONObject().put("teamA", 12).put("teamB", 9)))
            assertEquals(12, controller.state.value.volleyball.currentSet.scoreA)
            assertEquals(9, controller.state.value.volleyball.currentSet.scoreB)
            controller.recordSession("generic", mapOf("p1" to 42, "p2" to 19))
            assertTrue(tmp.isFile)
            val reloaded = NexScoreController(storageFile = tmp)
            assertEquals(1, reloaded.state.value.sessions.size)
            assertEquals(1, reloaded.state.value.leaderboards["generic"]?.first()?.wins)
        } finally {
            tmp.delete()
            File(tmp.parentFile, "${tmp.nameWithoutExtension}_sudoku_stats.json").delete()
        }
    }
}
