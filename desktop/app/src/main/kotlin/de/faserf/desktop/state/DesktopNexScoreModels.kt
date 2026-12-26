// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.nexscore.core.*
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.decks.*
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.PendingCardSwap
import de.faserf.nexscore.gamification.*
import de.faserf.nexscore.scoreboards.*
import de.faserf.nexscore.sudoku.*
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

enum class NexScoreSection { CATALOG, PLAYERS, SCOREBOARDS, SUDOKU, PARTY_DECKS, DIGITAL, CAREER, HUB_SYNC }

/** Mirrors all 6 configurable options from `plugins/nexscore/config.yaml`. */
data class NexScoreHubOptions(
    val adultModeEnabled: Boolean = false,
    val defaultLanguage: DeckLanguage = DeckLanguage.EN,
    val enableTts: Boolean = true,
    val enableMultiplayerSync: Boolean = true,
    val hubWsUrl: String = "",
    val gamificationEnabled: Boolean = true,
)

/** Deletion tombstone persisted locally and pushed to Hub `/api/v1/nexscore/sync`. */
data class NexScoreTombstone(
    val collection: String,
    val id: String,
    val deletedAtMs: Long,
)

/** Mid-game auto-save slot allowing quick resume across sessions/restarts. */
data class NexScoreActiveSave(
    val id: String,
    val gameType: String,
    val label: String,
    val savedAtIso: String,
    val payloadJson: String,
    val updatedAtMs: Long,
)

/** Celebration popup data produced by local gamification evaluation or WS `gamification_awards`. */
data class NexScoreAwardPopup(
    val sessionId: String,
    val playerName: String,
    val xpEarned: Int,
    val leveledUp: Boolean = false,
    val newLevel: Int = 1,
    val cappedByDailyLimit: Boolean = false,
    val achievements: List<String> = emptyList(),
    val quests: List<String> = emptyList(),
)

/** Full immutable UI snapshot exposed by [DesktopNexScoreController]. */
data class DesktopNexScoreState(
    val activeSection: NexScoreSection = NexScoreSection.CATALOG,
    val selectedCategory: GameCategory? = null,
    val catalog: List<GameCatalogEntry> = NexScoreDesktopSupport.buildCatalog(),
    val catalogSearch: String = "",
    val favoriteGameIds: Set<String> = emptySet(),
    val players: List<Player> = emptyList(),
    val groups: List<PlayerGroup> = emptyList(),
    val sessions: List<GameSession> = emptyList(),
    val leaderboards: Map<String, List<LeaderboardEntry>> = emptyMap(),
    val tombstones: List<NexScoreTombstone> = emptyList(),
    val activeSaves: List<NexScoreActiveSave> = emptyList(),
    val selectedScoreboardId: String = "volleyball",
    val scoreboardVersion: Int = 0,
    val volleyballState: VolleyballGameState = VolleyballGameState(),
    val volleyballTeamAOverride: String? = null,
    val volleyballTeamBOverride: String? = null,
    val volleyballSignatures: List<SignaturePath> = emptyList(),
    val volleyballReportSummary: String = "",
    val volleyballPdfPath: String = "",
    val activeScoreboardScores: Map<String, Int> = emptyMap(),
    val activeScoreboardSummary: String = "",
    val wizardRuleSticheNichtAufgehen: Boolean = false,
    val wizardJesterTrumpRule: JesterTrumpRule = JesterTrumpRule.NO_TRUMP,
    val dartsStartType: DartsStartType = DartsStartType.STRAIGHT,
    val phase10CustomPhases: List<Phase10Phase> = Phase10PhaseSet.ORIGINAL,
    val schafkopfStockCents: Int = 0,
    val schafkopfIsMussSpiel: Boolean = false,
    val sudokuState: SudokuBoardState = SudokuGeneratorAndCampaign.generateCampaignLevel(1),
    val sudokuStats: SudokuStats = SudokuStats(),
    val sudokuElapsedSeconds: Int = 0,
    val sudokuTimeAttackLimitSeconds: Int = 300,
    val sudokuCompletedCampaignLevels: Set<Int> = emptySet(),
    val sudokuCanUndo: Boolean = false,
    val sudokuCanRedo: Boolean = false,
    val sudokuHintText: String = "",
    val sudokuShareCode: String = "",
    val selectedCampaignLevel: Int = 1,
    val sudokuMultiplayerState: SudokuMultiplayerState? = null,
    val sudokuMpMode: SudokuMultiplayerMode = SudokuMultiplayerMode.COOP,
    val sudokuMpVsBots: Boolean = true,
    val sudokuMpBotDifficulty: SudokuBotDifficulty = SudokuBotDifficulty.MEDIUM,
    val activeDeckType: DeckType = DeckType.SIPDECK,
    val deckLanguage: DeckLanguage = DeckLanguage.EN,
    val adultModeEnabled: Boolean = false,
    val sipDeckFilter: SipDeckFilter = SipDeckFilter(adultModeEnabled = false),
    val buzzTapCategories: Set<BuzzTapCategory> = BuzzTapCategory.entries.toSet(),
    val buzzTapIntensity: DrinkIntensity = DrinkIntensity.NORMAL,
    val buzzTapTwoPlayerOnly: Boolean = false,
    val wayQuestCategories: Set<WayQuestCategory> = WayQuestCategory.entries.toSet(),
    val factQuestCategories: Set<FactQuestCategory> = FactQuestCategory.entries.toSet(),
    val deckCardTitle: String = "",
    val deckCardSubtitle: String = "",
    val deckCardEmoji: String = "",
    val deckCardSips: Int = 0,
    val deckCardIsHydration: Boolean = false,
    val deckCardIsVirus: Boolean = false,
    val deckCardExplanation: String = "",
    val deckCardSourceUrl: String = "",
    val deckCardCount: Int = 0,
    val deckSips: Map<String, Int> = emptyMap(),
    val activeViruses: List<SipDeckCard> = emptyList(),
    val deckCanUndo: Boolean = false,
    val selectedDigitalId: String = "wizard_digital",
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
    val digitalRound: Int = 0,
    val digitalPhase: String = "READY",
    val digitalScores: Map<String, Int> = emptyMap(),
    val digitalSnapshot: DigitalSnapshot = DigitalSnapshot(),
    val pendingCardSwaps: List<PendingCardSwap> = emptyList(),
    val sfxEnabled: Boolean = false,
    val ttsEnabled: Boolean = true,
    val winnerConfettiName: String? = null,
    val exportedScorecardPngPath: String = "",
    val gamificationProfiles: Map<String, PlayerGamificationProfile> = emptyMap(),
    val gamificationSelectedPlayerId: String = "",
    val gamificationLeaderboardMode: String = LeaderboardMode.ALLTIME,
    val gamificationLeaderboard: LeaderboardResult? = null,
    val activeAwardPopup: NexScoreAwardPopup? = null,
    val hubOptions: NexScoreHubOptions = NexScoreHubOptions(),
    val hubRoomCode: String = "",
    val hubIsHost: Boolean = false,
    val hubConnected: Boolean = false,
    val hubStatus: String = "Disconnected",
    val hubSyncStatus: String = "Not synced",
    val hubLastSyncMs: Long = 0L,
    val hubPeers: List<String> = emptyList(),
    val hubLastEvent: String = "",
    val hubRemoteStateJson: String = "{}",
    val hubAvailableRooms: List<String> = emptyList(),
    val statusMessage: String = "",
)

/** Shared pure-JVM helpers for catalog injection, scoring rules, and offline Volleyball PDF generation. */
object NexScoreDesktopSupport {
    /** Games where the lowest score wins (matches Android/Web parity). */
    val LOWEST_WINS_GAMES: Set<String> = setOf("darts", "romme", "golf", "skyjo")

    fun isLowestWins(gameType: String): Boolean = gameType.lowercase() in LOWEST_WINS_GAMES

    /** Injects `volleyball_beach` into the shared `nexscore-core` catalog for Desktop parity. */
    fun buildCatalog(): List<GameCatalogEntry> {
        val base = GameCatalog.ALL_GAMES
        if (base.any { it.id == "volleyball_beach" }) return base
        val beachEntry = GameCatalogEntry(
            id = "volleyball_beach",
            displayName = "Volleyball Beach",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 4,
            emoji = "🏖️",
            description = "Beach Bo3 volleyball scorer (21/21/15) with side-switch alerts and PDF match reports.",
        )
        val out = mutableListOf<GameCatalogEntry>()
        for (entry in base) {
            out.add(entry)
            if (entry.id == "volleyball") out.add(beachEntry)
        }
        if (out.none { it.id == "volleyball_beach" }) out.add(beachEntry)
        return out
    }

    /** Generates a valid minimal PDF 1.4 byte array locally when the Hub PDF endpoint is unreachable. */
    fun buildLocalVolleyballPdfBytes(
        vb: VolleyballGameState,
        teamA: String,
        teamB: String,
        signatures: List<SignaturePath>,
    ): ByteArray {
        val lines = buildList {
            add("NexScore Volleyball Match Report (Offline PDF)")
            add("Ruleset: ${vb.ruleSet.name} | Match: $teamA vs $teamB")
            add("Sets Won: ${vb.setsWonA} - ${vb.setsWonB} | Active Set: ${vb.currentSetIndex + 1}")
            vb.sets.forEachIndexed { i, s ->
                add("Set ${i + 1}: ${s.scoreA} - ${s.scoreB} (TO ${s.timeoutsTakenA}/${s.timeoutsTakenB})")
            }
            if (signatures.isNotEmpty()) {
                add("Signatures: " + signatures.joinToString(", ") { "${it.signerRole}:${it.signerName}" })
            } else {
                add("Signatures: none recorded")
            }
        }
        val streamContent = buildString {
            append("BT\n/F1 12 Tf\n50 760 Td\n18 TL\n")
            lines.forEachIndexed { idx, line ->
                val escaped = pdfEscape(line)
                if (idx == 0) append("($escaped) Tj\n") else append("T* ($escaped) Tj\n")
            }
            append("ET\n")
        }
        val streamBytes = streamContent.toByteArray(StandardCharsets.US_ASCII)
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
            "5 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n${streamContent}endstream\nendobj\n",
        )
        val out = ByteArrayOutputStream()
        fun writeAscii(s: String) = out.write(s.toByteArray(StandardCharsets.US_ASCII))
        writeAscii("%PDF-1.4\n")
        val offsets = mutableListOf(0)
        for (obj in objects) {
            offsets.add(out.size())
            writeAscii(obj)
        }
        val xrefPos = out.size()
        writeAscii("xref\n0 ${objects.size + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (i in 1..objects.size) {
            writeAscii(String.format("%010d 00000 n \n", offsets[i]))
        }
        writeAscii("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        return out.toByteArray()
    }

    private fun pdfEscape(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
            .map { if (it.code in 32..126) it else '?' }
            .joinToString("")
}
