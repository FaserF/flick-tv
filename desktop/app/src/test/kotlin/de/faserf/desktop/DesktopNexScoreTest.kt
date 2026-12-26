// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginV2Support
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.DeckType
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuShareCodec
import de.faserf.nexscore.sudoku.SudokuVariant
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopNexScoreTest {

    @Test
    fun nexScoreRespectsOptInPluginGating() {
        val dir = Files.createTempDirectory("shl-ns-gate-test")
        try {
            val host = DesktopPluginHost(dataDir = dir, secretVault = DesktopPluginSecretVault(InMemorySecretStore()))
            host.initialize(DesktopPreferences())
            assertTrue("nexscore" in DesktopPluginV2Support.OFFICIAL_SLUGS)
            assertNotNull(host.registry.get("nexscore"))
            assertFalse(host.isPluginActive("nexscore"))
            host.setPluginEnabled("nexscore", true)
            assertTrue(host.isPluginActive("nexscore"))
            assertTrue(host.softUninstallPlugin("nexscore").isSuccess)
            assertFalse(host.isPluginActive("nexscore"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun playersSessionsAndLeaderboardsPersistAcrossRestarts() {
        val dir = Files.createTempDirectory("shl-ns-persist-test")
        try {
            val c1 = DesktopNexScoreController(dataDir = dir)
            val alice = assertNotNull(c1.addPlayer("Alice", emoji = "🦊"))
            val bob = assertNotNull(c1.addPlayer("Bob", emoji = "🐻"))
            c1.recordCompletedSession("wizard", mapOf(alice.id to 120, bob.id to 80))
            c1.close()

            assertTrue(Files.isRegularFile(dir.resolve("nexscore.json")))

            val c2 = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(2, c2.state.value.players.size)
                assertEquals(1, c2.state.value.sessions.size)
                val board = c2.state.value.leaderboards["wizard"].orEmpty()
                assertEquals("Alice", board.first().playerName)
                assertEquals(1, board.first().wins)
                assertEquals(120, board.first().totalScore)
            } finally {
                c2.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun volleyballSupportsDvvBvvBeachAndMatchReport() {
        val dir = Files.createTempDirectory("shl-ns-vb-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                c.setupVolleyball(VolleyballRuleSet.BEACH, "Sun", "Wave")
                assertTrue(c.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_A))
                assertFalse(c.takeVolleyballTimeout(VolleyballScoreEngine.TEAM_A))
                repeat(4) { c.addVolleyballPoint(VolleyballScoreEngine.TEAM_A) }
                repeat(3) { c.addVolleyballPoint(VolleyballScoreEngine.TEAM_B) }
                assertTrue(c.state.value.volleyballState.pendingSideSwitch)
                c.confirmVolleyballSideSwitch()
                assertFalse(c.state.value.volleyballState.pendingSideSwitch)
                val report = c.buildVolleyballReport()
                assertTrue(report.contains("Sun vs Wave (BEACH)"))
                assertTrue(c.undoVolleyball())

                c.setupVolleyball(VolleyballRuleSet.BVV, "Home", "Away")
                repeat(25) { c.addVolleyballPoint(VolleyballScoreEngine.TEAM_A) }
                assertEquals(1, c.state.value.volleyballState.setsWonA)
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun sudokuVariantsCampaignHintsAndShareCodecWork() {
        val dir = Files.createTempDirectory("shl-ns-sudoku-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(20, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
                SudokuVariant.entries.forEach { variant ->
                    c.newSudoku(variant, SudokuDifficulty.EASY, seed = "test-${variant.name}")
                    assertEquals(variant.totalCells, c.state.value.sudokuState.grid.size)
                    val code = SudokuShareCodec.encode(c.state.value.sudokuState)
                    assertTrue(c.importSudokuShareCode(code))
                    val hint = c.requestSudokuHint()
                    assertTrue(hint.isNotBlank())
                }
                c.loadCampaignLevel(5)
                assertEquals(5, c.state.value.sudokuState.campaignLevelId)
                assertFalse(c.importSudokuShareCode("invalid!!!"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun partyDecksAndAllSevenDigitalSimulatorsStepCleanly() {
        val dir = Files.createTempDirectory("shl-ns-decks-digital-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(11, DesktopNexScoreController.SCOREBOARD_IDS.size)
                assertEquals(7, DesktopNexScoreController.DIGITAL_IDS.size)
                c.setDeckLanguage(DeckLanguage.DE)
                DeckType.entries.forEach { deck ->
                    c.selectDeck(deck)
                    assertTrue(c.drawDeckCard(), "Expected card from $deck")
                    assertTrue(c.state.value.deckCardSubtitle.isNotBlank())
                    c.completeDeckCard(skipped = false)
                }

                c.setBotDifficulty(BotDifficulty.HARD)
                DesktopNexScoreController.DIGITAL_IDS.forEach { id ->
                    c.selectDigitalGame(id)
                    c.resetDigitalGame(id)
                    repeat(3) { c.stepDigitalBotTurn() }
                    assertTrue(c.state.value.digitalPhase.isNotBlank())
                    assertTrue(c.state.value.digitalScores.isNotEmpty())
                }

                assertFalse(c.connectHubRoom("ab"))
                assertFalse(c.connectHubRoom("ROOM42"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
