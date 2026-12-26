// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.scoreboards.DartRound
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.SignaturePoint
import de.faserf.nexscore.scoreboards.VolleyballRuleSet
import de.faserf.nexscore.scoreboards.VolleyballScoreEngine
import de.faserf.nexscore.sudoku.SudokuBotDifficulty
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuGeneratorAndCampaign
import de.faserf.nexscore.sudoku.SudokuMode
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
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
            File(tmp.parentFile, "${tmp.nameWithoutExtension}_extras.json").delete()
        }
    }

    @Test
    fun `lowest wins leaderboard ranks smallest score first for romme darts and generic`() {
        val controller = NexScoreController()
        controller.recordSession("romme", mapOf("p1" to 85, "p2" to 12, "p3" to 40))
        val rommeBoard = controller.state.value.leaderboards["romme"]!!
        assertEquals("p2", rommeBoard.first().playerId)
        assertEquals(1, rommeBoard.first().wins)
        assertEquals(12, rommeBoard.first().bestScore)
        assertEquals(0, rommeBoard.last().wins)

        controller.setGenericConfig(100, lowestWins = true)
        controller.recordSession("generic", mapOf("p1" to 50, "p2" to 5))
        assertEquals("p2", controller.state.value.leaderboards["generic"]!!.first().playerId)
    }

    @Test
    fun `sync merge honors tombstones and unions gamification monotonically`() {
        val controller = NexScoreController()
        controller.addPlayer("Zoe")
        val zoeId = controller.state.value.players.last().id
        val base = controller.state.value.copy(updatedAtMsById = mapOf("players:$zoeId" to 1000L))
        val remote = JSONObject().put(
            "players",
            org.json.JSONArray().put(JSONObject().put("id", zoeId).put("deleted", true).put("updated_at_ms", 2000L)),
        ).put(
            "gamification",
            org.json.JSONArray().put(
                JSONObject()
                    .put("id", "p1")
                    .put("displayName", "Alice")
                    .put("xp", 1200)
                    .put("level", 3)
                    .put("unlocked_achievements", org.json.JSONArray().put("first_win")),
            ),
        )
        val merged = NexScoreSyncClient.mergeRemoteSnapshot(base, remote)
        assertTrue(merged.players.none { it.id == zoeId })
        assertEquals(2000L, merged.syncTombstones["players:$zoeId"])
        assertEquals(1200, merged.gamificationProfiles["p1"]!!.totalXp)
        assertTrue("first_win" in merged.gamificationProfiles["p1"]!!.unlockedAchievements)
    }

    @Test
    fun `ws auth url framing and incoming events update state`() {
        val events = mutableListOf<String>()
        var awardsReceived = false
        var claimedRow = -1
        val client = NexScoreRoomClient(
            okHttpClient = okhttp3.OkHttpClient(),
            hubWsUrlProvider = { "https://hub.example.org" },
            authTokenProvider = { "tok_test_123" },
            onRoomState = { events.add(it.lastEvent) },
            onStatusMessage = {},
            onSudokuCellClaim = { r, _, _, _, _ -> claimedRow = r },
            onGamificationAwards = { awardsReceived = true },
        )
        val wsUrl = client.buildWsUrl("wss://hub.example.org", "12345", "Alice", "p1")
        assertTrue(wsUrl.contains("token=tok_test_123"))
        client.handleIncomingMessage(
            JSONObject().put("type", "sudoku_cell_claim").put("row", 2).put("col", 3).put("value", 5).put("player_id", "p2").toString(),
        )
        assertEquals(2, claimedRow)
        client.handleIncomingMessage(
            JSONObject().put("type", "gamification_awards").put("awards_by_player", JSONObject().put("p1", JSONObject().put("xp_gained", 120).put("total_xp", 120))).toString(),
        )
        assertTrue(awardsReceived)
    }

    @Test
    fun `plugin options gamification arschloch card swap and sudoku multiplayer work`() {
        val opts = NexScorePluginOptions.fromMap(
            mapOf(
                "adult_mode_enabled" to true,
                "default_language" to "de",
                "enable_tts" to false,
                "enable_multiplayer_sync" to false,
                "hub_ws_url" to "wss://hub.example.org",
                "gamification_enabled" to true,
            ),
        )
        val controller = NexScoreController(optionsProvider = { opts })
        assertTrue(controller.state.value.adultModeEnabled)
        assertEquals(DeckLanguage.DE, controller.state.value.deckLanguage)
        assertFalse(controller.state.value.enableTts)
        assertFalse(controller.state.value.pluginOptions.enableMultiplayerSync)

        controller.recordSession("wizard", mapOf("p1" to 120, "p2" to 60))
        assertNotNull(controller.state.value.pendingXpAward)
        assertTrue(controller.state.value.gamificationProfiles["p1"]!!.totalXp > 0)
        controller.setPureScoreboardMode(true)
        controller.dismissXpAward()
        controller.recordSession("wizard", mapOf("p1" to 150, "p2" to 80))
        assertNull(controller.state.value.pendingXpAward)

        controller.startDigitalGame("arschloch_digital")
        var st = controller.arschlochDigitalState!!
        var safety = 0
        while (st.phase == ArschlochPhase.PLAYING && safety < 250) {
            st = NexScoreDigitalActions.stepArschlochBot(controller, st, BotDifficulty.EASY)
            safety++
        }
        if (st.phase == ArschlochPhase.ROUND_END) {
            val swapState = controller.arschlochDigital.startNextRoundWithSwapPhase(st)
            assertEquals(ArschlochPhase.CARD_SWAP, swapState.phase)
            val after = controller.arschlochDigital.autoCompletePendingSwaps(swapState)
            assertEquals(ArschlochPhase.PLAYING, after.phase)
        }

        controller.startSudokuMultiplayer(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY, SudokuMultiplayerMode.COMPETITIVE, vsBots = true, botDiff = SudokuBotDifficulty.HARD)
        controller.sudokuMultiplayerStepBot()
        val mp = controller.state.value.sudokuMultiplayer!!
        assertEquals(1, mp.players.first { it.isBot }.cellsFilled)
    }

    @Test
    fun `group roster loader and active save resume work`() {
        val controller = NexScoreController()
        controller.addGroup("Duo", listOf("p1", "p2"))
        val gid = controller.state.value.groups.first().id
        controller.loadGroupIntoRoster(gid)
        assertTrue(controller.state.value.statusMessage.contains("Duo"))
        controller.openGame("kniffel")
        assertEquals("kniffel", controller.state.value.activeSave?.gameId)
        controller.openGame(null)
        controller.resumeActiveGame()
        assertEquals("kniffel", controller.state.value.activeGameId)
    }
}
