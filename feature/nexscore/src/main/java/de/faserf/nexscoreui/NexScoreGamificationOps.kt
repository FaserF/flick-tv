// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import de.faserf.nexscore.core.Player
import de.faserf.nexscore.gamification.MatchSummary
import de.faserf.nexscore.gamification.NexScoreGamificationCatalog
import de.faserf.nexscore.gamification.NexScoreGamificationEngine
import de.faserf.nexscore.gamification.PerGameStats
import de.faserf.nexscore.gamification.PlayerGamificationProfile
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Pure JVM bridge for [NexScoreGamificationEngine], lowest-wins scoring classification,
 * JSON codec for sync/persistence, and WS `gamification_awards` ingestion.
 */
object NexScoreGamificationOps {
    val engine = NexScoreGamificationEngine()

    private val LOWEST_WINS_GAMES: Set<String> = setOf(
        "romme",
        "romme_digital",
        "darts",
        "phase10",
        "phase10_digital",
    )

    fun isLowestWinsGame(gameId: String, genericLowestWins: Boolean = false): Boolean {
        val clean = gameId.trim().lowercase()
        return clean in LOWEST_WINS_GAMES || (clean == "generic" && genericLowestWins)
    }

    fun ensureProfile(
        profiles: Map<String, PlayerGamificationProfile>,
        playerId: String,
        displayName: String,
    ): PlayerGamificationProfile =
        profiles[playerId]?.copy(displayName = displayName) ?: PlayerGamificationProfile(
            playerId = playerId,
            displayName = displayName,
        )

    fun recordCompletedMatch(
        profiles: Map<String, PlayerGamificationProfile>,
        players: List<Player>,
        sessionId: String,
        gameId: String,
        scores: Map<String, Int>,
        lowestWins: Boolean,
        nowIso: String = Instant.now().toString(),
    ): Pair<Map<String, PlayerGamificationProfile>, XpAwardBanner?> {
        if (scores.isEmpty()) return profiles to null
        val ordered = if (lowestWins) {
            scores.entries.sortedBy { it.value }
        } else {
            scores.entries.sortedByDescending { it.value }
        }
        val winningScore = ordered.first().value
        val zdt = runCatching { ZonedDateTime.parse(nowIso) }.getOrElse { ZonedDateTime.now(ZoneOffset.UTC) }
        val dateKey = zdt.toLocalDate().toString()
        val hour = zdt.hour
        val dow = zdt.dayOfWeek.value

        val updatedMap = profiles.toMutableMap()
        var primaryBanner: XpAwardBanner? = null
        ordered.forEachIndexed { idx, (pid, sc) ->
            val pName = players.firstOrNull { it.id == pid }?.name ?: pid
            val baseProfile = ensureProfile(updatedMap, pid, pName)
            val rank = idx + 1
            val won = sc == winningScore
            val summary = MatchSummary(
                sessionId = sessionId,
                gameId = gameId,
                playedAtIso = nowIso,
                dateKey = dateKey,
                won = won,
                rank = rank,
                playerCount = scores.size,
                score = sc,
                hourOfDay = hour,
                dayOfWeek = dow,
            )
            val result = engine.recordMatch(baseProfile, summary)
            updatedMap[pid] = result.profile
            if (primaryBanner == null && result.profile.gamificationOptedIn && result.xpBreakdown.totalXp > 0) {
                primaryBanner = XpAwardBanner(
                    gameId = gameId,
                    playerName = pName,
                    breakdown = result.xpBreakdown,
                    newLevel = result.profile.level,
                    leveledUp = result.leveledUp,
                    cappedByDailyLimit = result.cappedByDailyLimit,
                    unlockedAchievements = result.newlyUnlockedAchievements,
                    completedQuests = result.completedQuests,
                )
            }
        }
        return updatedMap to primaryBanner
    }

    /** Apply server-pushed WS `gamification_awards` payload into local profiles monotonically. */
    fun applyServerAwards(
        profiles: Map<String, PlayerGamificationProfile>,
        awardsByPlayer: JSONObject,
        gameId: String = "multiplayer",
    ): Pair<Map<String, PlayerGamificationProfile>, XpAwardBanner?> {
        val next = profiles.toMutableMap()
        var banner: XpAwardBanner? = null
        val keys = awardsByPlayer.keys()
        while (keys.hasNext()) {
            val pid = keys.next()
            val entry = awardsByPlayer.optJSONObject(pid) ?: continue
            val current = ensureProfile(next, pid, entry.optString("display_name", pid))
            val gainedXp = entry.optInt("xp_gained", entry.optInt("total_xp_gained", 0))
            val serverXp = entry.optInt("total_xp", current.totalXp + gainedXp)
            val serverLvl = entry.optInt("level", engine.calculateLevel(maxOf(serverXp, current.totalXp)))
            val achArr = entry.optJSONArray("new_achievements") ?: JSONArray()
            val achIds = buildSet {
                for (i in 0 until achArr.length()) {
                    val item = achArr.opt(i)
                    when (item) {
                        is String -> add(item)
                        is JSONObject -> item.optString("id").takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val merged = current.copy(
                totalXp = maxOf(current.totalXp, serverXp),
                seasonXp = maxOf(current.seasonXp, current.seasonXp + gainedXp),
                recent30dXp = maxOf(current.recent30dXp, current.recent30dXp + gainedXp),
                level = maxOf(current.level, serverLvl),
                unlockedAchievements = current.unlockedAchievements + achIds,
            )
            next[pid] = merged
            if (banner == null && gainedXp > 0) {
                val achDefs = achIds.mapNotNull { NexScoreGamificationCatalog.ACHIEVEMENTS_BY_ID[it] }
                banner = XpAwardBanner(
                    gameId = gameId,
                    playerName = merged.displayName,
                    breakdown = de.faserf.nexscore.gamification.MatchXpBreakdown(
                        basePlayXp = gainedXp,
                        winBonusXp = 0,
                        podiumBonusXp = 0,
                        performanceBonusXp = 0,
                        streakMultiplier = 1.0,
                        rawSubtotal = gainedXp,
                        totalXp = gainedXp,
                    ),
                    newLevel = merged.level,
                    leveledUp = merged.level > current.level,
                    cappedByDailyLimit = entry.optBoolean("capped_by_daily_limit", false),
                    unlockedAchievements = achDefs,
                )
            }
        }
        return next to banner
    }

    fun profileToJson(p: PlayerGamificationProfile, updatedAtMs: Long = System.currentTimeMillis()): JSONObject =
        JSONObject().apply {
            put("id", p.playerId)
            put("playerId", p.playerId)
            put("displayName", p.displayName)
            put("xp", p.totalXp)
            put("totalXp", p.totalXp)
            put("seasonXp", p.seasonXp)
            put("recent30dXp", p.recent30dXp)
            put("level", p.level)
            put("gamesPlayed", p.gamesPlayed)
            put("gamesWon", p.gamesWon)
            put("play_streak", JSONObject().put("current", p.currentPlayStreak).put("best", p.bestPlayStreak).put("last_date", p.lastPlayDate ?: ""))
            put("win_streak", JSONObject().put("current", p.currentWinStreak).put("best", p.bestWinStreak))
            put("accountDaysActive", p.accountDaysActive)
            put("levelTrackingDate", p.levelTrackingDate)
            put("dayStartLevel", p.dayStartLevel)
            put("levelUpsToday", p.levelUpsToday)
            put("dailyQuestDate", p.dailyQuestDate)
            put("dailyQuestIds", JSONArray(p.dailyQuestIds))
            put("previousDailyQuestIds", JSONArray(p.previousDailyQuestIds))
            put("dailyStats", JSONObject().apply { p.dailyStats.forEach { (k, v) -> put(k, v) } })
            put("completedDailyQuestIds", JSONArray(p.completedDailyQuestIds.sorted()))
            put("stats", JSONObject().apply { p.stats.forEach { (k, v) -> put(k, v) } })
            put("perGameStats", JSONObject().apply {
                p.perGameStats.forEach { (gid, gs) ->
                    put(gid, JSONObject().put("gameId", gs.gameId).put("played", gs.played).put("wins", gs.wins).put("bestScore", gs.bestScore).put("totalXp", gs.totalXp))
                }
            })
            put("unlocked_achievements", JSONArray(p.unlockedAchievements.sorted()))
            put("processed_session_ids", JSONArray(p.processedSessionIds.sorted()))
            put("unlockedTitles", JSONArray(p.unlockedTitles.sorted()))
            put("unlockedFrames", JSONArray(p.unlockedFrames.sorted()))
            put("privacy", JSONObject().put("gamification_opted_in", p.gamificationOptedIn).put("leaderboard_opted_in", p.leaderboardOptedIn))
            put("cosmetics", JSONObject().put("selected_title", p.selectedTitleId).put("selected_frame", p.selectedFrameId))
            put("updated_at_ms", updatedAtMs)
        }

    fun profileFromJson(obj: JSONObject): PlayerGamificationProfile {
        val id = obj.optString("playerId").ifBlank { obj.optString("id") }
        val playStreak = obj.optJSONObject("play_streak")
        val winStreak = obj.optJSONObject("win_streak")
        val privacy = obj.optJSONObject("privacy")
        val cosmetics = obj.optJSONObject("cosmetics")
        val statsObj = obj.optJSONObject("stats") ?: JSONObject()
        val stats = buildMap {
            val k = statsObj.keys()
            while (k.hasNext()) {
                val key = k.next()
                put(key, statsObj.optInt(key, 0))
            }
        }
        val dStatsObj = obj.optJSONObject("dailyStats") ?: JSONObject()
        val dStats = buildMap {
            val k = dStatsObj.keys()
            while (k.hasNext()) {
                val key = k.next()
                put(key, dStatsObj.optInt(key, 0))
            }
        }
        val pgObj = obj.optJSONObject("perGameStats") ?: JSONObject()
        val pg = buildMap {
            val k = pgObj.keys()
            while (k.hasNext()) {
                val gid = k.next()
                val g = pgObj.optJSONObject(gid) ?: continue
                put(gid, PerGameStats(gid, g.optInt("played"), g.optInt("wins"), g.optInt("bestScore"), g.optInt("totalXp")))
            }
        }
        val achSet = readIdSet(obj.opt("unlocked_achievements"))
        val procSet = readStringSet(obj.optJSONArray("processed_session_ids"))
        val titles = readStringSet(obj.optJSONArray("unlockedTitles")).ifEmpty { setOf("rookie") }
        val frames = readStringSet(obj.optJSONArray("unlockedFrames")).ifEmpty { setOf("default") }
        return PlayerGamificationProfile(
            playerId = id,
            displayName = obj.optString("displayName", id).ifBlank { id },
            totalXp = maxOf(obj.optInt("totalXp", 0), obj.optInt("xp", 0)),
            seasonXp = obj.optInt("seasonXp", 0),
            recent30dXp = obj.optInt("recent30dXp", 0),
            level = maxOf(1, obj.optInt("level", 1)),
            gamesPlayed = obj.optInt("gamesPlayed", stats["matches_played"] ?: 0),
            gamesWon = obj.optInt("gamesWon", stats["matches_won"] ?: 0),
            currentPlayStreak = playStreak?.optInt("current", 0) ?: obj.optInt("currentPlayStreak", 0),
            bestPlayStreak = playStreak?.optInt("best", 0) ?: obj.optInt("bestPlayStreak", 0),
            lastPlayDate = playStreak?.optString("last_date")?.takeIf { it.isNotBlank() } ?: obj.optString("lastPlayDate").takeIf { it.isNotBlank() },
            currentWinStreak = winStreak?.optInt("current", 0) ?: obj.optInt("currentWinStreak", 0),
            bestWinStreak = winStreak?.optInt("best", 0) ?: obj.optInt("bestWinStreak", 0),
            accountDaysActive = maxOf(1, obj.optInt("accountDaysActive", 1)),
            levelTrackingDate = obj.optString("levelTrackingDate", ""),
            dayStartLevel = maxOf(1, obj.optInt("dayStartLevel", 1)),
            levelUpsToday = obj.optInt("levelUpsToday", 0),
            dailyQuestDate = obj.optString("dailyQuestDate", ""),
            dailyQuestIds = readStringList(obj.optJSONArray("dailyQuestIds")),
            previousDailyQuestIds = readStringList(obj.optJSONArray("previousDailyQuestIds")),
            dailyStats = dStats,
            completedDailyQuestIds = readStringSet(obj.optJSONArray("completedDailyQuestIds")),
            stats = stats,
            perGameStats = pg,
            unlockedAchievements = achSet,
            processedSessionIds = procSet,
            unlockedTitles = titles,
            unlockedFrames = frames,
            selectedTitleId = cosmetics?.optString("selected_title")?.ifBlank { "rookie" } ?: obj.optString("selectedTitleId", "rookie"),
            selectedFrameId = cosmetics?.optString("selected_frame")?.ifBlank { "default" } ?: obj.optString("selectedFrameId", "default"),
            gamificationOptedIn = privacy?.optBoolean("gamification_opted_in", true) ?: obj.optBoolean("gamificationOptedIn", true),
            leaderboardOptedIn = privacy?.optBoolean("leaderboard_opted_in", true) ?: obj.optBoolean("leaderboardOptedIn", true),
        )
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList { for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
    }

    private fun readStringSet(arr: JSONArray?): Set<String> = readStringList(arr).toSet()

    private fun readIdSet(raw: Any?): Set<String> = when (raw) {
        is JSONArray -> readStringSet(raw)
        is JSONObject -> buildSet {
            val k = raw.keys()
            while (k.hasNext()) add(k.next())
        }
        else -> emptySet()
    }
}
