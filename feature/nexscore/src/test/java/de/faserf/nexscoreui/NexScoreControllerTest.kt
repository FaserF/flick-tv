// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuVariant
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
    fun `volleyball beach triggers side switch every 7 points and builds report with signature`() {
        val controller = NexScoreController()
        controller.setupVolleyball(VolleyballRuleSet.BEACH, "Sun", "Sand")
        repeat(4) { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_A) }
        repeat(3) { controller.volleyballAddPoint(VolleyballScoreEngine.TEAM_B) }
        assertTrue(controller.state.value.volleyball.pendingSideSwitch)
        controller.volleyballConfirmSwitch()
        assertFalse(controller.state.value.volleyball.pendingSideSwitch)
        controller.saveVolleyballSignature(SignaturePath("Referee", "Ref", listOf(SignaturePoint(1f, 2f, true), SignaturePoint(5f, 6f))))
        val report = controller.buildVolleyballReport()
        assertTrue(report.summaryText.contains("Sun vs Sand"))
        assertTrue(report.summaryText.contains("Referee:Ref"))
        assertEquals(14, VolleyballScoreEngine.HAND_SIGNALS.size)
    }

    @Test
    fun `sudoku supports 20 campaign levels hints and share codec roundtrip`() {
        val controller = NexScoreController()
        assertEquals(20, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
        controller.startSudoku(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY)
        val hint = controller.requestSudokuHint()
        assertNotNull(hint)
        val code = controller.encodeSudokuShare()
        assertNotNull(code)
        assertTrue(controller.importSudokuShare(code!!))
        assertEquals(SudokuVariant.MINI_6X6, controller.state.value.sudoku?.variant)
    }

    @Test
    fun `party decks respect adult gate and draw bilingual cards`() {
        val controller = NexScoreController()
        controller.setAdultMode(false)
        assertNull(controller.drawSipCard())
        controller.setAdultMode(true)
        controller.setDeckLanguage(DeckLanguage.DE)
        assertNotNull(controller.drawSipCard())
        assertNotNull(controller.drawBuzzTapCard())
        assertNotNull(controller.drawWayQuestCard())
        assertNotNull(controller.drawFactQuestCard())
    }

    @Test
    fun `all 7 digital engines initialize and advance bot turn`() {
        val controller = NexScoreController()
        controller.setBotDifficulty(BotDifficulty.MEDIUM)
        val digitalIds = listOf(
            "wizard_digital", "qwixx_digital", "kniffel_digital",
            "arschloch_digital", "phase10_digital", "romme_digital", "schafkopf_digital",
        )
        digitalIds.forEach { id ->
            controller.startDigitalGame(id)
            controller.playBotTurn(id)
        }
        assertTrue(controller.state.value.digitalVersion >= digitalIds.size * 2)
    }

    @Test
    fun `room code formatting validates strictly 5 digits and persists backup`() {
        val tmp = File.createTempFile("nexscore_test_", ".json")
        try {
            val controller = NexScoreController(storageFile = tmp)
            val code = controller.generateRoomCode(seed = 42L)
            assertTrue(controller.isValidRoomCode(code))
            assertFalse(controller.isValidRoomCode("1234"))
            assertFalse(controller.isValidRoomCode("12ab5"))
            assertTrue(controller.joinRoom(code))
            controller.recordSession("generic", mapOf("p1" to 42, "p2" to 19))
            assertTrue(tmp.isFile)
            val reloaded = NexScoreController(storageFile = tmp)
            assertEquals(1, reloaded.state.value.sessions.size)
            assertEquals(1, reloaded.state.value.leaderboards["generic"]?.first()?.wins)
        } finally {
            tmp.delete()
        }
    }
}
