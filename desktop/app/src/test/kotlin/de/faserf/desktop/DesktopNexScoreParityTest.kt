// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopNexScoreController
import de.faserf.desktop.state.NexScoreDesktopSupport
import de.faserf.nexscore.decks.DeckType
import de.faserf.nexscore.gamification.LeaderboardMode
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.DartsStartType
import de.faserf.nexscore.scoreboards.JesterTrumpRule
import de.faserf.nexscore.scoreboards.Phase10Phase
import de.faserf.nexscore.scoreboards.Phase10Variant
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.WizardScoringVariant
import de.faserf.nexscore.sudoku.SudokuBotDifficulty
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
import de.faserf.nexscore.sudoku.SudokuVariant
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopNexScoreParityTest {

    @Test
    fun catalogInjectsVolleyballBeachAndLowestWinsLeaderboardWorks() {
        val dir = Files.createTempDirectory("shl-ns-parity-cat")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                assertTrue(c.state.value.catalog.any { it.id == "volleyball_beach" })
                val alice = assertNotNull(c.addPlayer("Alice"))
                val bob = assertNotNull(c.addPlayer("Bob"))

                // Lowest wins: Darts & Romme
                c.recordCompletedSession("darts", mapOf(alice.id to 40, bob.id to 120))
                val dartsLb = c.state.value.leaderboards["darts"].orEmpty()
                assertEquals("Alice", dartsLb.first().playerName)
                assertEquals(1, dartsLb.first().wins)
                assertEquals(40, dartsLb.first().bestScore)

                c.recordCompletedSession("romme", mapOf(alice.id to 55, bob.id to 10))
                val rommeLb = c.state.value.leaderboards["romme"].orEmpty()
                assertEquals("Bob", rommeLb.first().playerName)
                assertEquals(1, rommeLb.first().wins)
                assertEquals(10, rommeLb.first().bestScore)

                // Highest wins still works
                c.recordCompletedSession("wizard", mapOf(alice.id to 150, bob.id to 90))
                assertEquals("Alice", c.state.value.leaderboards["wizard"]?.first()?.playerName)
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun wsStateUpdatedSudokuClaimAndGamificationAwardsApplyLive() {
        val dir = Files.createTempDirectory("shl-ns-parity-ws")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                c.selectScoreboard("volleyball")
                c.handleHubMessage("""{"type":"state_updated","game_id":"volleyball","sender_id":"peer1","state":{"teamA":"North","teamB":"South","scoreA":5,"scoreB":3}}""")
                assertEquals(5, c.state.value.volleyballState.currentSet.scoreA)
                assertEquals(3, c.state.value.volleyballState.currentSet.scoreB)
                assertEquals("North", c.effectiveTeamA())

                c.startSudokuMultiplayer(SudokuMultiplayerMode.COOP, vsBots = true, SudokuBotDifficulty.HARD)
                val mp = assertNotNull(c.state.value.sudokuMultiplayerState)
                val open = mp.board.grid.first { !it.isOriginal }
                val firstPid = mp.players.first().playerId
                c.handleHubMessage("""{"type":"sudoku_cell_claim","player_id":"$firstPid","row":${open.row},"col":${open.col},"value":${open.value}}""")
                assertEquals(open.value, c.state.value.sudokuMultiplayerState?.board?.grid?.get(open.row * mp.board.variant.size + open.col)?.currentValue)

                c.handleHubMessage("""{"type":"gamification_awards","session_id":"s-99","awards_by_player":{"$firstPid":{"xp_awarded":180,"leveled_up":true,"new_level":2}}}""")
                val popup = assertNotNull(c.state.value.activeAwardPopup)
                assertEquals(180, popup.xpEarned)
                assertTrue(popup.leveledUp)
                assertEquals(2, popup.newLevel)
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun hubOptionsAndLwwSyncWithTombstonesAndGamificationMergeWork() {
        val dir = Files.createTempDirectory("shl-ns-parity-sync")
        var deletedPath = ""
        val mockHttp = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val method = chain.request().method
            val bodyJson = when {
                path.endsWith("/status") -> """{"enabled":true,"options":{"adult_mode_enabled":true,"default_language":"de","enable_tts":false,"enable_multiplayer_sync":true,"hub_ws_url":"wss://ws.example.test","gamification_enabled":true}}"""
                path.endsWith("/sync") && method == "POST" -> """{"ok":true}"""
                path.endsWith("/sync") && method == "GET" -> """{"ok":true,"server_time_ms":5000,"players":[{"id":"p-rem","name":"Remote","updated_at_ms":4000},{"id":"p-del","deleted":true,"updated_at_ms":4500}],"groups":[],"sessions":[],"active_saves":[],"sudoku_stats":[{"gamesPlayed":7,"gamesWon":5,"bestTimeSeconds":90,"averageTimeSeconds":110,"currentStreak":3,"longestStreak":4}],"gamification":[{"id":"p-rem","player_id":"p-rem","display_name":"Remote","xp":950,"level":2,"games_played":4,"games_won":3,"unlocked_achievements":["games_1"]}]}"""
                method == "DELETE" -> { deletedPath = path; """{"ok":true}""" }
                else -> """{"ok":true}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(bodyJson.toResponseBody("application/json".toMediaType())).build()
        }.build()

        try {
            val c = DesktopNexScoreController(dataDir = dir, http = mockHttp, hubBaseUrlProvider = { "https://hub.example.test" })
            try {
                val opts = assertNotNull(c.refreshHubOptions())
                assertTrue(opts.adultModeEnabled)
                assertEquals("DE", opts.defaultLanguage.name)
                assertFalse(opts.enableTts)
                assertEquals("wss://ws.example.test", opts.hubWsUrl)

                val p = assertNotNull(c.addPlayer("Alice"))
                val sess = c.recordCompletedSession("wizard", mapOf(p.id to 100))
                assertTrue(c.deleteSession(sess.id, syncHub = true))
                assertTrue(deletedPath.endsWith("/api/v1/nexscore/sync/sessions/${sess.id}"))

                assertTrue(c.syncWithHub())
                assertTrue(c.state.value.players.any { it.id == "p-rem" })
                assertEquals(7, c.state.value.sudokuStats.gamesPlayed)
                assertEquals(950, c.state.value.gamificationProfiles["p-rem"]?.totalXp)
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun offlineVolleyballPdfFallbackProducesValidPdfBytesWhenHubUnreachable() {
        val dir = Files.createTempDirectory("shl-ns-parity-pdf")
        val failingHttp = OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build()
        try {
            val c = DesktopNexScoreController(dataDir = dir, http = failingHttp, hubBaseUrlProvider = { "https://hub.example.test" })
            try {
                c.setupVolleyball(VolleyballRuleSet.BEACH, "Sun", "Wave")
                c.addVolleyballPoint("A")
                val res = c.exportVolleyballPdfToHub()
                assertTrue(res.isSuccess)
                val bytes = Files.readAllBytes(res.getOrThrow())
                val text = String(bytes, StandardCharsets.US_ASCII)
                assertTrue(text.startsWith("%PDF-1.4"))
                assertTrue(text.contains("%%EOF"))
                assertTrue(text.contains("Sun vs Wave"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun variantsAutoSaveBackupPngPlayersDecksSudokuAndGamificationWork() {
        val dir = Files.createTempDirectory("shl-ns-parity-all")
        try {
            val c = DesktopNexScoreController(dataDir = dir)
            try {
                val p1 = assertNotNull(c.addPlayer("Alice"))
                val p2 = assertNotNull(c.addPlayer("Bob"))
                val p3 = assertNotNull(c.addPlayer("Cara"))
                val p4 = assertNotNull(c.addPlayer("Dan"))
                assertTrue(c.editPlayer(p1.id, "Alicia"))
                assertEquals("Alicia", c.playerName(p1.id))
                val g = assertNotNull(c.addGroup("Crew", listOf(p1.id, p2.id)))
                assertTrue(c.loadGroupIntoRoster(g.id))

                // Wizard Stichregel + forbidden bid
                c.selectScoreboard("wizard")
                c.setWizardVariant(WizardScoringVariant.STANDARD, cannotEqual = true, anniversary = true, ruleSticheDuertenNichtAufgehen = true, jesterTrumpRules = JesterTrumpRule.DEALER_CHOOSE)
                assertEquals(1, c.wizardForbiddenBid(mapOf(p1.id to 0)))

                // Schafkopf stock & Muss-Spiel
                c.selectScoreboard("schafkopf")
                c.updateSchafkopfStock(1.50)
                assertEquals(150, c.state.value.schafkopfStockCents)
                c.setSchafkopfMussSpiel(true)
                c.addSchafkopfRound(SchafkopfGameType.SAUSPIEL, p1.id, p2.id, 80, false, false, 0, 10, false, true)
                assertTrue(c.engines.schafkopfBoard.state.rounds.last().isMussSpiel)

                // Darts start type + Phase 10 custom phases
                c.selectScoreboard("darts")
                c.initDarts(301, DartsFinishType.DOUBLE, DartsStartType.DOUBLE)
                assertEquals(DartsStartType.DOUBLE, c.state.value.dartsStartType)

                c.selectScoreboard("phase10")
                val customP = listOf(Phase10Phase(1, "3 pairs"))
                c.initPhase10(Phase10Variant.CUSTOM, customP)
                assertEquals("3 pairs", c.engines.phase10Board.state.activePhases.first().description)

                // Favorites, search, auto-save, backup export/import, PNG export
                c.toggleFavorite("wizard")
                assertTrue("wizard" in c.state.value.favoriteGameIds)
                c.setCatalogSearch("beach")
                assertEquals("beach", c.state.value.catalogSearch)

                c.selectScoreboard("generic")
                c.quickAddGeneric(p1.id, 33)
                val save = c.autoSaveActiveGame("Test save")
                assertTrue(c.resumeActiveSave(save.id))

                val backupPath = c.exportBackupJson().getOrThrow()
                assertTrue(Files.isRegularFile(backupPath))
                assertTrue(c.importBackupJson(Files.readString(backupPath, StandardCharsets.UTF_8)))

                val pngPath = c.exportScorecardPng().getOrThrow()
                assertTrue(Files.isRegularFile(pngPath))
                assertTrue(Files.size(pngPath) > 0L)

                // Decks: +/- sips & WayQuest winner
                c.selectDeck(DeckType.SIPDECK)
                c.adjustDeckSips(p1.id, 3)
                c.adjustDeckSips(p1.id, -1)
                assertEquals(2, c.state.value.deckSips[p1.id])
                c.cureVirus("nonexistent")
                c.selectDeck(DeckType.WAYQUEST)
                c.recordWayQuestWinner(p1.id, 2)
                assertEquals(2, c.state.value.deckSips[p1.id])

                // Sudoku timer, TimeAttack expiry, Custom puzzle, Multiplayer vs Bots
                c.newSudoku(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY, SudokuMode.TIME_ATTACK)
                c.tickSudokuTimer()
                assertEquals(1, c.state.value.sudokuElapsedSeconds)
                assertTrue(c.createCustomSudoku(SudokuVariant.MINI_6X6, "0".repeat(36)))
                c.startSudokuMultiplayer(SudokuMultiplayerMode.COMPETITIVE, vsBots = true, SudokuBotDifficulty.MEDIUM)
                c.stepSudokuBotMove()
                assertNotNull(c.state.value.sudokuMultiplayerState)

                // Gamification XP, GDPR opt-out, 5 leaderboard modes, backfill
                c.recordCompletedSession("wizard", mapOf(p1.id to 120, p2.id to 80, p3.id to 40, p4.id to 10))
                assertTrue((c.state.value.gamificationProfiles[p1.id]?.totalXp ?: 0) > 0)
                c.refreshGamificationLeaderboard(LeaderboardMode.EFFICIENCY)
                assertTrue(c.state.value.gamificationLeaderboard?.visible == true)
                c.setPlayerGamificationPreferences(p1.id, gamificationOptIn = false, leaderboardOptIn = false)
                assertFalse(c.state.value.gamificationLeaderboard?.visible == true)
                c.retroactiveBackfillGamification()

                // Pure-Kotlin PDF helper check
                assertTrue(NexScoreDesktopSupport.buildLocalVolleyballPdfBytes(c.state.value.volleyballState, "A", "B", emptyList()).isNotEmpty())
                // Arschloch digital CARD_SWAP API wired
                c.selectDigitalGame("arschloch_digital")
                c.resetDigitalGame("arschloch_digital")
                assertEquals("PLAYING", c.state.value.digitalPhase)
                assertFalse(c.startArschlochSwapPhase()) // cannot enter swap mid-round
                assertFalse(c.autoCompleteArschlochSwaps())
                assertTrue(DesktopNexScoreController.SCOREBOARD_IDS.contains("volleyball_beach"))
            } finally {
                c.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
