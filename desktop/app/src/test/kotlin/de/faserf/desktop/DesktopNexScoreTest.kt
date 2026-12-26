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
import de.faserf.nexscore.decks.DrinkIntensity
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.KniffelCategory
import de.faserf.nexscore.scoreboards.QwixxColor
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuShareCodec
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
    fun playersGroupsHistoryAndRosterSyncPersistAcrossRestarts() {
        val dir = Files.createTempDirectory("shl-ns-persist-test")
        try {
            val c1 = DesktopNexScoreController(dataDir = dir)
            val alice = assertNotNull(c1.addPlayer("Alice", emoji = "🦊"))
            val bob = assertNotNull(c1.addPlayer("Bob", emoji = "🐻"))
            // Newly added players sync into active scoreboards automatically.
            c1.selectScoreboard("generic")
            assertTrue(alice.id in c1.state.value.activeScoreboardScores)
            assertTrue(bob.id in c1.state.value.activeScoreboardScores)

            val group = assertNotNull(c1.addGroup("Friday Crew", listOf(alice.id, bob.id)))
            c1.updateGroup(group.id, "Weekend Crew", listOf(alice.id))
            assertEquals("Weekend Crew", c1.state.value.groups.first().name)
            assertEquals(listOf(alice.id), c1.state.value.groups.first().playerIds)

            c1.recordCompletedSession("wizard", mapOf(alice.id to 120, bob.id to 80))
            c1.close()
            assertTrue(Files.isRegularFile(dir.resolve("nexscore.json")))

            val c2 = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(2, c2.state.value.players.size)
                assertEquals(1, c2.state.value.groups.size)
                assertEquals(1, c2.state.value.sessions.size)
                val board = c2.state.value.leaderboards["wizard"].orEmpty()
                assertEquals("Alice", board.first().playerName)
                assertEquals(1, board.first().wins)
                assertEquals(120, board.first().totalScore)
                c2.removeGroup(c2.state.value.groups.first().id)
                assertTrue(c2.state.value.groups.isEmpty())
            } finally {
                c2.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun allScoreboardsSupportRealInteractiveMutations() {
        val dir = Files.createTempDirectory("shl-ns-sb-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                val p1 = assertNotNull(c.addPlayer("Alice"))
                val p2 = assertNotNull(c.addPlayer("Bob"))
                val p3 = assertNotNull(c.addPlayer("Cara"))
                val p4 = assertNotNull(c.addPlayer("Dan"))
                val ids = listOf(p1.id, p2.id, p3.id, p4.id)

                c.selectScoreboard("wizard")
                c.addWizardRound(ids.associateWith { 1 }, ids.associateWith { 1 })
                assertEquals(30, c.state.value.activeScoreboardScores[p1.id])

                c.selectScoreboard("qwixx")
                assertTrue(c.crossQwixxNumber(p1.id, QwixxColor.RED, 2))
                assertTrue(c.addQwixxMisthrow(p1.id))
                assertEquals(-4, c.state.value.activeScoreboardScores[p1.id])

                c.selectScoreboard("schafkopf")
                c.addSchafkopfRound(SchafkopfGameType.SAUSPIEL, p1.id, p2.id, 95, schneider = true, schwarz = false, runners = 3, tariffCents = 10, bock = false)
                assertTrue((c.state.value.activeScoreboardScores[p1.id] ?: 0) > 0)

                c.selectScoreboard("kniffel")
                assertTrue(c.recordKniffelScore(p1.id, KniffelCategory.KNIFFEL, 50))
                assertTrue(c.addKniffelBonus(p1.id))
                assertEquals(100, c.state.value.activeScoreboardScores[p1.id])

                c.selectScoreboard("arschloch")
                c.recordArschlochRound(mapOf(p1.id to 1, p2.id to 2, p3.id to 3, p4.id to 4))
                assertTrue(c.arschlochExchangePrompts().isNotEmpty())

                c.selectScoreboard("darts")
                c.initDarts(301, DartsFinishType.DOUBLE)
                assertTrue(c.addDartsDirect(p1.id, 180))
                assertEquals(121, c.state.value.activeScoreboardScores[p1.id])
                assertFalse(c.addDartsDirect(p1.id, 120)) // leaves 1 with double out -> bust!
                assertEquals(121, c.state.value.activeScoreboardScores[p1.id])

                c.selectScoreboard("phase10")
                assertTrue(c.recordPhase10Round(p1.id, 0, true))
                assertEquals(2, c.state.value.activeScoreboardScores[p1.id])

                c.selectScoreboard("romme")
                c.addRommeRound(p1.id, ids.associateWith { 15 }, isHandRomme = true)
                assertEquals(0, c.state.value.activeScoreboardScores[p1.id])
                assertEquals(30, c.state.value.activeScoreboardScores[p2.id])

                c.selectScoreboard("generic")
                assertTrue(c.quickAddGeneric(p1.id, 42))
                assertEquals(42, c.state.value.activeScoreboardScores[p1.id])
                assertEquals("generic", c.saveCurrentScoreboardSession().gameType)
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun volleyballSupportsRenameRedoSignalsSignaturesAndHubPdfExport() {
        val dir = Files.createTempDirectory("shl-ns-vb-test")
        val fakePdf = "%PDF-1.4\n%test\n".toByteArray()
        val mockHttp = OkHttpClient.Builder().addInterceptor { chain ->
            assertTrue(chain.request().url.encodedPath.endsWith("/api/v1/nexscore/volleyball/pdf"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(fakePdf.toResponseBody("application/pdf".toMediaType())).build()
        }.build()
        try {
            val c = DesktopNexScoreController(dataDir = dir, http = mockHttp, hubBaseUrlProvider = { "https://hub.example.test" })
            try {
                assertEquals(14, VolleyballScoreEngine.HAND_SIGNALS.size)
                c.setupVolleyball(VolleyballRuleSet.BEACH, "Sun", "Wave")
                c.renameVolleyballTeams("Sol", "Surf")
                assertEquals("Sol", c.effectiveTeamA())
                assertTrue(c.addVolleyballPoint(VolleyballScoreEngine.TEAM_A))
                assertTrue(c.undoVolleyball())
                assertTrue(c.redoVolleyball())
                assertEquals(1, c.state.value.volleyballState.currentSet.scoreA)

                c.saveVolleyballSignature(SignaturePath("Captain A", "Alex", listOf(SignaturePoint(0f, 0f, true), SignaturePoint(1f, 1f, false))))
                val report = c.buildVolleyballReport()
                assertTrue(report.contains("Sol vs Surf (BEACH)"))
                assertTrue(report.contains("Captain A:Alex"))

                val pdfResult = c.exportVolleyballPdfToHub()
                assertTrue(pdfResult.isSuccess)
                assertTrue(Files.isRegularFile(pdfResult.getOrThrow()))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun sudokuVariantsModesThemesDailyUndoRedoNotesAndCellSyncWork() {
        val dir = Files.createTempDirectory("shl-ns-sudoku-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(20, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
                c.newSudoku(SudokuVariant.DIAGONAL_X, SudokuDifficulty.EASY, SudokuMode.TIME_ATTACK, SudokuTheme.CYBERPUNK, seed = "s1")
                assertEquals(SudokuMode.TIME_ATTACK, c.state.value.sudokuState.mode)
                assertEquals(SudokuTheme.CYBERPUNK, c.state.value.sudokuState.theme)
                c.selectSudokuCell(0, 0)
                assertEquals(0, c.state.value.sudokuState.selectedRow)
                assertEquals(0, c.state.value.sudokuState.selectedCol)

                val empty = c.state.value.sudokuState.grid.first { !it.isOriginal }
                c.toggleSudokuNotes()
                c.placeSudokuValue(empty.row, empty.col, 3)
                assertTrue(3 in c.state.value.sudokuState.grid[empty.row * 9 + empty.col].notes)
                assertTrue(c.undoSudoku())
                assertFalse(3 in c.state.value.sudokuState.grid[empty.row * 9 + empty.col].notes)
                assertTrue(c.redoSudoku())

                c.startDailySudoku("2026-12-26")
                assertTrue(c.state.value.sudokuState.isDailyChallenge)
                val code = SudokuShareCodec.encode(c.state.value.sudokuState)
                assertTrue(c.importSudokuShareCode(code))
                assertTrue(c.requestSudokuHint().isNotBlank())
                assertFalse(c.importSudokuShareCode("invalid!!!"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun partyDecksAdultGateDigitalActionsAndStrictFiveDigitHubSyncWork() {
        val dir = Files.createTempDirectory("shl-ns-decks-digital-test")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                assertEquals(11, DesktopNexScoreController.SCOREBOARD_IDS.size)
                assertEquals(7, DesktopNexScoreController.DIGITAL_IDS.size)
                assertFalse(c.state.value.adultModeEnabled)
                c.selectDeck(DeckType.SIPDECK)
                assertFalse(c.drawDeckCard()) // blocked by 18+ gate by default
                c.setAdultModeEnabled(true)
                c.updateSipDeckFilter(c.state.value.sipDeckFilter.copy(intensity = DrinkIntensity.EXTREME, twoPlayerSafeOnly = true))
                c.setDeckLanguage(DeckLanguage.DE)
                DeckType.entries.forEach { deck ->
                    c.selectDeck(deck)
                    assertTrue(c.drawDeckCard(), "Expected card from $deck")
                    assertTrue(c.state.value.deckCardSubtitle.isNotBlank())
                    c.completeDeckCard(skipped = false)
                }
                assertTrue(c.undoDeck())

                // Real players used instead of hardcoded bots when present.
                val alice = assertNotNull(c.addPlayer("Alice"))
                val bob = assertNotNull(c.addPlayer("Bob"))
                val cara = assertNotNull(c.addPlayer("Cara"))
                val dan = assertNotNull(c.addPlayer("Dan"))
                c.setBotDifficulty(BotDifficulty.HARD)
                DesktopNexScoreController.DIGITAL_IDS.forEach { id ->
                    c.selectDigitalGame(id)
                    c.resetDigitalGame(id)
                    assertTrue(c.state.value.digitalScores.keys.any { it in setOf(alice.id, bob.id, cara.id, dan.id) })
                    assertTrue(c.state.value.digitalSnapshot.actions.isNotEmpty())
                    repeat(2) { c.stepDigitalBotTurn() }
                    assertTrue(c.state.value.digitalPhase.isNotBlank())
                }

                // Strict 5-digit room codes.
                assertFalse(c.connectHubRoom("ab"))
                assertFalse(c.connectHubRoom("ROOM42"))
                assertFalse(c.connectHubRoom("1234"))
                assertFalse(c.connectHubRoom("123456"))
                c.handleHubMessage("""{"type":"room_snapshot","room":{"players":[{"name":"Alice"},{"name":"Bob"}],"state":{"scoreA":7}}}""")
                assertEquals(listOf("Alice", "Bob"), c.state.value.hubPeers)
                assertTrue(c.state.value.hubRemoteStateJson.contains("scoreA"))
                c.handleHubMessage("""{"type":"state_update","sender_id":"bob","state":{"scoreA":8}}""")
                assertTrue(c.state.value.hubRemoteStateJson.contains("8"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
