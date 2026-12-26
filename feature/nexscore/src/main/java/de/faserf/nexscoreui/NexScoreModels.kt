// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.util.Log
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.LeaderboardEntry
import de.faserf.nexscore.core.NexScoreBackup
import de.faserf.nexscore.core.NexScoreJsonCodec
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.decks.BuzzTapState
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.decks.FactQuestState
import de.faserf.nexscore.decks.SipDeckFilter
import de.faserf.nexscore.decks.SipDeckState
import de.faserf.nexscore.decks.WayQuestState
import de.faserf.nexscore.digital.ArschlochRole
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.gamification.AchievementDef
import de.faserf.nexscore.gamification.DailyQuestDef
import de.faserf.nexscore.gamification.LeaderboardMode
import de.faserf.nexscore.gamification.MatchXpBreakdown
import de.faserf.nexscore.gamification.PlayerGamificationProfile
import de.faserf.nexscore.scoreboards.Phase10Phase
import de.faserf.nexscore.scoreboards.SignaturePath
import de.faserf.nexscore.scoreboards.VolleyballGameState
import de.faserf.nexscore.sudoku.SudokuBoardState
import de.faserf.nexscore.sudoku.SudokuHintResult
import de.faserf.nexscore.sudoku.SudokuMultiplayerState
import de.faserf.nexscore.sudoku.SudokuStats
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

enum class NexScoreHubTab { HUB, PLAYERS, HISTORY, LEADERBOARD, CAREER, ROOM }

enum class RoomConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, HOSTING, ERROR }

/** All 6 runtime plugin options exposed by `plugins/nexscore/config.yaml`. */
data class NexScorePluginOptions(
    val adultModeEnabled: Boolean = false,
    val defaultLanguage: DeckLanguage = DeckLanguage.EN,
    val enableTts: Boolean = true,
    val enableMultiplayerSync: Boolean = true,
    val hubWsUrl: String = "",
    val gamificationEnabled: Boolean = true,
) {
    companion object {
        fun fromMap(opts: Map<String, Any?>, fallbackHubUrl: String = ""): NexScorePluginOptions {
            val langRaw = (opts["default_language"] as? String).orEmpty().trim().lowercase()
            val lang = if (langRaw == "de") DeckLanguage.DE else DeckLanguage.EN
            val wsRaw = (opts["hub_ws_url"] as? String).orEmpty().trim()
            return NexScorePluginOptions(
                adultModeEnabled = opts["adult_mode_enabled"] as? Boolean ?: false,
                defaultLanguage = lang,
                enableTts = opts["enable_tts"] as? Boolean ?: true,
                enableMultiplayerSync = opts["enable_multiplayer_sync"] as? Boolean ?: true,
                hubWsUrl = wsRaw.ifBlank { fallbackHubUrl.trim() },
                gamificationEnabled = opts["gamification_enabled"] as? Boolean ?: true,
            )
        }
    }
}

data class ActiveGameSave(
    val gameId: String,
    val title: String,
    val summary: String = "",
    val savedAtIso: String = "",
    val payloadJson: String = "{}",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("gameId", gameId)
        .put("title", title)
        .put("summary", summary)
        .put("savedAtIso", savedAtIso)
        .put("payloadJson", payloadJson)

    companion object {
        fun fromJson(obj: JSONObject): ActiveGameSave = ActiveGameSave(
            gameId = obj.optString("gameId"),
            title = obj.optString("title"),
            summary = obj.optString("summary"),
            savedAtIso = obj.optString("savedAtIso"),
            payloadJson = obj.optString("payloadJson", "{}"),
        )
    }
}

data class CampaignLevelProgress(
    val levelId: Int,
    val completed: Boolean = false,
    val bestTimeSeconds: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("levelId", levelId)
        .put("completed", completed)
        .put("bestTimeSeconds", bestTimeSeconds)

    companion object {
        fun fromJson(obj: JSONObject): CampaignLevelProgress = CampaignLevelProgress(
            levelId = obj.optInt("levelId"),
            completed = obj.optBoolean("completed", false),
            bestTimeSeconds = obj.optInt("bestTimeSeconds", 0),
        )
    }
}

data class VolleyballMatchMetadata(
    val competition: String = "",
    val venue: String = "",
    val referee: String = "",
    val syncPdfToHub: Boolean = false,
)

data class XpAwardBanner(
    val gameId: String,
    val playerName: String,
    val breakdown: MatchXpBreakdown,
    val newLevel: Int,
    val leveledUp: Boolean,
    val cappedByDailyLimit: Boolean,
    val unlockedAchievements: List<AchievementDef> = emptyList(),
    val completedQuests: List<DailyQuestDef> = emptyList(),
)

data class NexScoreRoomState(
    val roomCode: String = "",
    val status: RoomConnectionStatus = RoomConnectionStatus.DISCONNECTED,
    val isHost: Boolean = false,
    val hubWsUrl: String = "",
    val peers: List<String> = emptyList(),
    val lastEvent: String = "",
    val remoteStateJson: String = "",
    val remoteGameId: String = "",
    val remoteVersion: Int = 0,
    val remoteCellClaims: Map<Int, String> = emptyMap(),
)

data class NexScoreExtraPrefs(
    val favorites: Set<String> = emptySet(),
    val campaignProgress: Map<Int, CampaignLevelProgress> = emptyMap(),
    val activeSave: ActiveGameSave? = null,
    val gamificationProfiles: Map<String, PlayerGamificationProfile> = emptyMap(),
    val syncTombstones: Map<String, Long> = emptyMap(),
    val updatedAtMsById: Map<String, Long> = emptyMap(),
    val lastSyncMs: Long = 0L,
    val sfxEnabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val pureScoreboardMode: Boolean = false,
)

data class NexScoreUiState(
    val pluginEnabled: Boolean = true,
    val pluginOptions: NexScorePluginOptions = NexScorePluginOptions(),
    val activeTab: NexScoreHubTab = NexScoreHubTab.HUB,
    val activeGameId: String? = null,
    val players: List<Player> = emptyList(),
    val groups: List<PlayerGroup> = emptyList(),
    val sessions: List<GameSession> = emptyList(),
    val leaderboards: Map<String, List<LeaderboardEntry>> = emptyMap(),
    val deckLanguage: DeckLanguage = DeckLanguage.EN,
    val adultModeEnabled: Boolean = false,
    val enableTts: Boolean = true,
    val statusMessage: String = "",
    val hubSyncStatus: String = "",
    val lastSyncMs: Long = 0L,
    val favorites: Set<String> = emptySet(),
    val searchQuery: String = "",
    val activeSave: ActiveGameSave? = null,
    val sfxEnabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val confettiTrigger: Int = 0,
    val room: NexScoreRoomState = NexScoreRoomState(),
    val volleyball: VolleyballGameState = VolleyballGameState(),
    val volleyballMetadata: VolleyballMatchMetadata = VolleyballMatchMetadata(),
    val volleyballSignatures: List<SignaturePath> = emptyList(),
    val sipDeck: SipDeckState = SipDeckState(filter = SipDeckFilter(adultModeEnabled = false)),
    val buzzTap: BuzzTapState = BuzzTapState(adultModeEnabled = false),
    val wayQuest: WayQuestState = WayQuestState(),
    val factQuest: FactQuestState = FactQuestState(),
    val sudoku: SudokuBoardState? = null,
    val sudokuMultiplayer: SudokuMultiplayerState? = null,
    val sudokuHint: SudokuHintResult? = null,
    val sudokuStats: SudokuStats = SudokuStats(),
    val campaignProgress: Map<Int, CampaignLevelProgress> = emptyMap(),
    val sudokuCanUndo: Boolean = false,
    val sudokuCanRedo: Boolean = false,
    val sudokuTimeRemainingSec: Int = 600,
    val sudokuVersion: Int = 0,
    val scoreboardVersion: Int = 0,
    val genericTargetScore: Int = 100,
    val genericLowestWins: Boolean = false,
    val dartsBustAlert: String? = null,
    val digitalVersion: Int = 0,
    val digitalBotCount: Int = 3,
    val botDifficulty: BotDifficulty = BotDifficulty.MEDIUM,
    val arschlochRankLabels: Map<ArschlochRole, String> = ArschlochRole.entries.associateWith { it.label },
    val phase10CustomPhases: List<Phase10Phase> = emptyList(),
    val pureScoreboardMode: Boolean = false,
    val gamificationProfiles: Map<String, PlayerGamificationProfile> = emptyMap(),
    val pendingXpAward: XpAwardBanner? = null,
    val leaderboardMode: String = LeaderboardMode.ALLTIME,
    val syncTombstones: Map<String, Long> = emptyMap(),
    val updatedAtMsById: Map<String, Long> = emptyMap(),
)

internal object NexScorePersistence {
    private const val TAG = "NexScorePersistence"

    fun save(file: File?, state: NexScoreUiState) {
        if (file == null) return
        runCatching {
            file.parentFile?.mkdirs()
            val backup = NexScoreBackup(
                exportedAtIso = Instant.now().toString(),
                players = state.players,
                groups = state.groups,
                sessions = state.sessions,
                leaderboards = state.leaderboards,
            )
            file.writeText(NexScoreJsonCodec.encodeBackup(backup), Charsets.UTF_8)
            statsFile(file)?.writeText(state.sudokuStats.toJson().toString(), Charsets.UTF_8)
            extrasFile(file)?.writeText(encodeExtras(state).toString(), Charsets.UTF_8)
        }.onFailure { err ->
            Log.w(TAG, "Failed saving NexScore state: ${err.message}")
        }
    }

    fun load(file: File?): NexScoreBackup? {
        if (file == null || !file.isFile) return null
        return runCatching { NexScoreJsonCodec.decodeBackup(file.readText(Charsets.UTF_8)) }
            .onFailure { err -> Log.w(TAG, "Failed loading NexScore backup: ${err.message}") }
            .getOrNull()
    }

    fun loadSudokuStats(file: File?): SudokuStats {
        val sf = statsFile(file) ?: return SudokuStats()
        if (!sf.isFile) return SudokuStats()
        return runCatching { SudokuStats.fromJson(JSONObject(sf.readText(Charsets.UTF_8))) }
            .onFailure { err -> Log.w(TAG, "Failed loading Sudoku stats: ${err.message}") }
            .getOrDefault(SudokuStats())
    }

    fun loadExtras(file: File?): NexScoreExtraPrefs {
        val ef = extrasFile(file) ?: return NexScoreExtraPrefs()
        if (!ef.isFile) return NexScoreExtraPrefs()
        return runCatching { decodeExtras(JSONObject(ef.readText(Charsets.UTF_8))) }
            .onFailure { err -> Log.w(TAG, "Failed loading NexScore extras: ${err.message}") }
            .getOrDefault(NexScoreExtraPrefs())
    }

    fun encodeFullBackupJson(state: NexScoreUiState): String {
        val backup = NexScoreBackup(
            exportedAtIso = Instant.now().toString(),
            players = state.players,
            groups = state.groups,
            sessions = state.sessions,
            leaderboards = state.leaderboards,
        )
        return JSONObject(NexScoreJsonCodec.encodeBackup(backup))
            .put("sudokuStats", state.sudokuStats.toJson())
            .put("extras", encodeExtras(state))
            .toString(2)
    }

    private fun encodeExtras(state: NexScoreUiState): JSONObject = JSONObject().apply {
        put("favorites", JSONArray(state.favorites.sorted()))
        put("lastSyncMs", state.lastSyncMs)
        put("sfxEnabled", state.sfxEnabled)
        put("hapticsEnabled", state.hapticsEnabled)
        put("pureScoreboardMode", state.pureScoreboardMode)
        state.activeSave?.let { put("activeSave", it.toJson()) }
        put("campaignProgress", JSONArray().apply { state.campaignProgress.values.forEach { put(it.toJson()) } })
        put("gamificationProfiles", JSONObject().apply {
            state.gamificationProfiles.forEach { (pid, prof) ->
                put(pid, NexScoreGamificationOps.profileToJson(prof))
            }
        })
        put("syncTombstones", JSONObject().apply { state.syncTombstones.forEach { (k, v) -> put(k, v) } })
        put("updatedAtMsById", JSONObject().apply { state.updatedAtMsById.forEach { (k, v) -> put(k, v) } })
    }

    private fun decodeExtras(obj: JSONObject): NexScoreExtraPrefs {
        val favArr = obj.optJSONArray("favorites") ?: JSONArray()
        val favs = buildSet { for (i in 0 until favArr.length()) add(favArr.getString(i)) }
        val campArr = obj.optJSONArray("campaignProgress") ?: JSONArray()
        val camp = buildMap {
            for (i in 0 until campArr.length()) {
                val p = CampaignLevelProgress.fromJson(campArr.getJSONObject(i))
                put(p.levelId, p)
            }
        }
        val profObj = obj.optJSONObject("gamificationProfiles") ?: JSONObject()
        val profs = buildMap {
            val keys = profObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, NexScoreGamificationOps.profileFromJson(profObj.getJSONObject(k)))
            }
        }
        val tombObj = obj.optJSONObject("syncTombstones") ?: JSONObject()
        val tombs = buildMap {
            val keys = tombObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, tombObj.optLong(k, 0L))
            }
        }
        val updObj = obj.optJSONObject("updatedAtMsById") ?: JSONObject()
        val upds = buildMap {
            val keys = updObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, updObj.optLong(k, 0L))
            }
        }
        return NexScoreExtraPrefs(
            favorites = favs,
            campaignProgress = camp,
            activeSave = obj.optJSONObject("activeSave")?.let { ActiveGameSave.fromJson(it) },
            gamificationProfiles = profs,
            syncTombstones = tombs,
            updatedAtMsById = upds,
            lastSyncMs = obj.optLong("lastSyncMs", 0L),
            sfxEnabled = obj.optBoolean("sfxEnabled", false),
            hapticsEnabled = obj.optBoolean("hapticsEnabled", true),
            pureScoreboardMode = obj.optBoolean("pureScoreboardMode", false),
        )
    }

    private fun statsFile(file: File?): File? = file?.parentFile?.let { File(it, "${file.nameWithoutExtension}_sudoku_stats.json") }
    private fun extrasFile(file: File?): File? = file?.parentFile?.let { File(it, "${file.nameWithoutExtension}_extras.json") }
}
